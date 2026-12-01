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

    public SimGame(SimConfig config, Clock clock){
        this(config, clock, GameSimulator.simulate(config));
    }

    //미리 계산한 경기를 직접 주입 (테스트/샘플 출력용)
    public SimGame(SimConfig config, Clock clock, SimulatedGame game){
        this.clock = clock;
        this.config = config;
        this.game = game;
        this.createdAt = clock.instant();
        this.startTime = createdAt.plus(config.startDelay());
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
