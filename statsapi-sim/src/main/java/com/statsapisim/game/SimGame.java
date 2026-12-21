package com.statsapisim.game;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

//서버 시작 시 생성되는 경기 1개. 경기 시작 전에 전체를 미리 계산하고, Clock 기준으로 진행시켜 보여줌
//시작 시각 = 생성 시각 + startDelay, n번째 투구(1부터) = 시작 시각 + n * pitchInterval, 마지막 투구 시각에 FINAL
public final class SimGame {

    private final Clock clock;
    private final SimConfig config;
    private final SimulatedGame game;
    private final Instant createdAt;
    private final Instant startTime;
    private final Instant cancelTime;   //취소 시나리오가 아니면 null

    public SimGame(SimConfig config, Clock clock){
        this(config, clock, GameSimulator.simulate(config));
    }

    //미리 계산한 경기를 직접 주입 (테스트/샘플 출력용)
    public SimGame(SimConfig config, Clock clock, SimulatedGame game){
        this(config, clock, game, ScenarioPlan.normal());
    }

    public SimGame(SimConfig config, Clock clock, SimulatedGame game, ScenarioPlan plan){
        this.clock = clock;
        this.config = config;
        this.game = game;
        this.createdAt = clock.instant();
        //소수 초를 없앰(초 단위 올림). gameDate는 초 단위라, 소수 초가 있으면 앱의 첫 상태 조회가 실제 시작보다 먼저 도착함
        this.startTime = ceilToSecond(createdAt.plus(config.startDelay()));
        this.cancelTime = plan.scenario() == Scenario.CANCELED ? startTime.plus(plan.cancelAfter()) : null;
        if(cancelTime != null && !cancelTime.isBefore(endTime()))
            throw new IllegalArgumentException("SIM_CANCEL_AFTER_SEC는 경기 종료 전이어야 합니다: 취소=" + cancelTime + ", 종료=" + endTime());
    }

    static Instant ceilToSecond(Instant instant){
        Instant floor = instant.truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        return floor.equals(instant) ? instant : floor.plusSeconds(1);
    }

    //취소 시각 (취소 시나리오가 아니면 null)
    public Instant cancelTime(){
        return cancelTime;
    }

    public Instant createdAt(){
        return createdAt;
    }

    public Instant startTime(){
        return startTime;
    }

    public Instant endTime(){
        return startTime.plus(config.pitchInterval().multipliedBy(game.totalPitches()));
    }

    public SimulatedGame game(){
        return game;
    }

    public SimConfig config(){
        return config;
    }

    //경기 전체 n번째 투구(1부터)가 공개되는 시각
    public Instant pitchTime(long globalPitchNumber){
        return startTime.plus(config.pitchInterval().multipliedBy(globalPitchNumber));
    }

    public Clock clock(){
        return clock;
    }

    public GameSnapshot snapshot(){
        return snapshotAt(clock.instant());
    }

    //주어진 시각의 상태 (한 요청 안에서 시각을 한 번만 읽기 위해 사용)
    public GameSnapshot snapshotAt(Instant now){
        if(now.isBefore(startTime)) return new GameSnapshot(GameStatus.SCHEDULED, List.of(), null, 0, Score.ZERO, null);

        long thrown = Math.min(game.totalPitches(), Duration.between(startTime, now).dividedBy(config.pitchInterval()));
        if(thrown == game.totalPitches()){
            AtBat last = game.lastAtBat();
            return new GameSnapshot(GameStatus.FINAL, game.atBats(), last, last.pitches().size(), game.finalScore(), game.result());
        }

        //아직 던지지 않은 투구가 있는 첫 타석이 현재 타석
        long remaining = thrown;
        int index = 0;
        while(remaining >= game.atBats().get(index).pitches().size()){
            remaining -= game.atBats().get(index).pitches().size();
            index++;
        }
        List<AtBat> completed = game.atBats().subList(0, index);
        Score score = completed.isEmpty() ? Score.ZERO : completed.getLast().scoreAfter();
        return new GameSnapshot(GameStatus.LIVE, completed, game.atBats().get(index), (int) remaining, score, null);
    }
}
