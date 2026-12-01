package com.statsapisim.game;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongFunction;

//설계 4장 경기 모델로 경기 전체를 계산 (시간과 무관. 시간 진행은 SimGame이 담당)
//난수 소비 순서(재현성 기준): 타석마다 [앞선 투구 판정 (pitchesPerAtBat - 1)회] -> [타석 결과 1회]
//SIM_FORCE_RESULT: 점수를 조정하지 않고, 지정 결과가 나올 때까지 시드를 바꿔 경기 전체를 다시 시뮬레이션
//후보 시드는 SIM_SEED, SIM_SEED+1, SIM_SEED+2 ... 순서 (같은 설정이면 항상 같은 경기가 선택됨)
public final class GameSimulator {

    //지정 결과를 찾을 때까지 시도할 최대 시드 수 (무승부처럼 드문 결과도 충분히 찾을 수 있는 값)
    static final int MAX_FORCE_ATTEMPTS = 10_000;

    static final int LINEUP_SIZE = 9;
    static final int OUTS_PER_HALF = 3;
    static final int MAX_BALLS = 3;
    static final int MAX_STRIKES = 2;

    private GameSimulator() {
    }

    public static SimulatedGame simulate(SimConfig config){
        return simulate(config, SeededRandomness::new);
    }

    //randomnessForSeed: 시드 -> 난수 공급원 (테스트에서 시드별 경기를 지정하기 위해 분리)
    static SimulatedGame simulate(SimConfig config, LongFunction<Randomness> randomnessForSeed){
        if(config.forceResult() == ForceResult.RANDOM) return play(config, config.seed(), randomnessForSeed.apply(config.seed()));

        GameResult target = GameResult.valueOf(config.forceResult().name());
        for(int attempt = 0; attempt < MAX_FORCE_ATTEMPTS; attempt++){
            long seed = config.seed() + attempt;
            SimulatedGame game = play(config, seed, randomnessForSeed.apply(seed));
            if(game.result() == target) return game;
        }
        throw new IllegalStateException("SIM_FORCE_RESULT=" + config.forceResult() + " 결과를 시드 "
                + config.seed() + "부터 " + MAX_FORCE_ATTEMPTS + "개 안에서 찾지 못했습니다");
    }

    //주어진 난수로 경기 한 번 진행 (결과 강제 없음)
    static SimulatedGame play(SimConfig config, long seed, Randomness randomness){
        List<AtBat> atBats = new ArrayList<>();
        int[] nextSlot = new int[TeamSide.values().length];

        int inning = 1;
        boolean top = true;
        int outs = 0;
        Bases bases = Bases.EMPTY;
        Score score = Score.ZERO;

        while(true){
            TeamSide batting = top ? TeamSide.AWAY : TeamSide.HOME;
            int batter = nextSlot[batting.ordinal()];
            nextSlot[batting.ordinal()] = (batter + 1) % LINEUP_SIZE;

            List<Pitch> pitches = pitches(config.pitchesPerAtBat(), randomness);
            AtBatResult result = result(config, randomness.nextDouble());

            int outsBefore = outs;
            Bases basesBefore = bases;
            List<Integer> scored = new ArrayList<>();
            switch (result){
                case OUT -> outs++;
                //주자 한 루씩 진루, 3루 주자 득점, 타자 1루
                case SINGLE -> {
                    if(bases.third() != null) scored.add(bases.third());
                    bases = new Bases(batter, bases.first(), bases.second());
                }
                //주자와 타자 전원 득점
                case HOME_RUN -> {
                    scored.addAll(bases.runnersFromThird());
                    scored.add(batter);
                    bases = Bases.EMPTY;
                }
            }
            score = score.plus(batting, scored.size());
            atBats.add(new AtBat(atBats.size(), inning, top, batting, batter, outsBefore, basesBefore,
                    pitches, result, scored, outs, bases, score));

            boolean regulationOrLater = inning >= config.minInnings();

            //끝내기: 정규 이닝 이후 말 공격 중 홈팀이 앞서는 순간
            if(!top && regulationOrLater && score.home() > score.away()) break;

            if(outs < OUTS_PER_HALF) continue;

            if(top){
                //정규 이닝 이후 초 종료 시 홈팀이 앞서면 말 공격 생략
                if(regulationOrLater && score.home() > score.away()) break;
                top = false;
            } else {
                //말 종료: 정규 이닝 이후 승부가 났거나, 최대 이닝이면 종료(동점이면 무승부)
                if(regulationOrLater && score.away() > score.home()) break;
                if(inning >= config.maxInnings()) break;
                inning++;
                top = true;
            }
            outs = 0;
            bases = Bases.EMPTY;
        }

        return new SimulatedGame(seed, atBats, score, score.result());
    }

    //마지막 투구 전까지는 볼/스트라이크 50:50. 한도(볼 3, 스트라이크 2)에 걸리면 반대 판정으로 바꿔 타석을 끝내지 않음
    //마지막 투구는 항상 IN_PLAY (볼카운트 변화 없음)
    private static List<Pitch> pitches(int pitchesPerAtBat, Randomness randomness){
        List<Pitch> pitches = new ArrayList<>(pitchesPerAtBat);
        int balls = 0;
        int strikes = 0;
        for(int number = 1; number < pitchesPerAtBat; number++){
            boolean ball = randomness.nextDouble() < 0.5;
            if(ball && balls == MAX_BALLS) ball = false;
            if(!ball && strikes == MAX_STRIKES) ball = true;
            if(ball) balls++; else strikes++;
            pitches.add(new Pitch(number, ball ? PitchCall.BALL : PitchCall.STRIKE, balls, strikes));
        }
        pitches.add(new Pitch(pitchesPerAtBat, PitchCall.IN_PLAY, balls, strikes));
        return pitches;
    }

    //[0, out) 아웃, [out, out + hit) 단타, 나머지 홈런
    private static AtBatResult result(SimConfig config, double draw){
        if(draw < config.outRate()) return AtBatResult.OUT;
        if(draw < config.outRate() + config.hitRate()) return AtBatResult.SINGLE;
        return AtBatResult.HOME_RUN;
    }
}
