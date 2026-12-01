package com.statsapisim.game;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static com.statsapisim.game.ScriptedRandomness.HR;
import static com.statsapisim.game.Scripts.concat;
import static com.statsapisim.game.Scripts.of;
import static com.statsapisim.game.Scripts.outs;
import static org.assertj.core.api.Assertions.assertThat;

//시간 진행: 시작 = 생성 + 5분, n번째 투구 = 시작 + n * 2초, 마지막 투구 시각에 FINAL
class SimGameTest {

    static final Instant CREATED = Instant.parse("2026-11-30T03:00:00Z");
    static final Instant START = CREATED.plus(Duration.ofMinutes(5));

    static final class MutableClock extends Clock {
        Instant now;
        MutableClock(Instant now){ this.now = now; }
        @Override public ZoneId getZone(){ return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone){ return this; }
        @Override public Instant instant(){ return now; }
    }

    //타석당 1구, 홈 1:0 경기(52타석 = 52구)
    private SimGame game(MutableClock clock){
        SimConfig config = Scripts.config(1, ForceResult.RANDOM);
        SimulatedGame simulated = GameSimulator.play(config, SimConfig.DEFAULT_SEED, ScriptedRandomness.thenOuts(concat(outs(3), of(HR))));
        return new SimGame(config, clock, simulated);
    }

    @Test
    void 시작_시각은_생성_시각_더하기_시작_지연() {
        SimGame game = game(new MutableClock(CREATED));

        assertThat(game.startTime()).isEqualTo(START);
        //52구 * 2초
        assertThat(game.endTime()).isEqualTo(START.plusSeconds(104));
    }

    @Test
    void 시작_전에는_SCHEDULED() {
        MutableClock clock = new MutableClock(CREATED);
        SimGame game = game(clock);
        clock.now = START.minusSeconds(1);

        GameSnapshot snapshot = game.snapshot();
        assertThat(snapshot.status()).isEqualTo(GameStatus.SCHEDULED);
        assertThat(snapshot.currentAtBat()).isNull();
        assertThat(snapshot.score()).isEqualTo(Score.ZERO);
    }

    @Test
    void 시작_시각에는_LIVE이고_아직_투구가_없다() {
        MutableClock clock = new MutableClock(CREATED);
        SimGame game = game(clock);
        clock.now = START;

        GameSnapshot snapshot = game.snapshot();
        assertThat(snapshot.status()).isEqualTo(GameStatus.LIVE);
        assertThat(snapshot.completedAtBats()).isEmpty();
        assertThat(snapshot.currentAtBat().index()).isZero();
        assertThat(snapshot.currentPitchesThrown()).isZero();
    }

    @Test
    void 투구_간격마다_한_구씩_진행되고_점수는_완료된_타석_기준() {
        MutableClock clock = new MutableClock(CREATED);
        SimGame game = game(clock);

        //3구(6초) 후: 1회 초 3타석 완료, 현재 타석은 1회 말 첫 타석(index 3), 0:0
        clock.now = START.plusSeconds(7);
        GameSnapshot afterThree = game.snapshot();
        assertThat(afterThree.completedAtBats()).hasSize(3);
        assertThat(afterThree.currentAtBat().index()).isEqualTo(3);
        assertThat(afterThree.score()).isEqualTo(new Score(0, 0));

        //4구(8초) 후: 1회 말 홈런 완료 -> 1:0
        clock.now = START.plusSeconds(8);
        assertThat(game.snapshot().score()).isEqualTo(new Score(1, 0));
    }

    @Test
    void 타석_중간에는_던진_투구만_보인다() {
        MutableClock clock = new MutableClock(CREATED);
        SimConfig config = Scripts.config(4, ForceResult.RANDOM);
        SimGame game = new SimGame(config, clock, GameSimulator.play(config, SimConfig.DEFAULT_SEED, ScriptedRandomness.thenOuts(java.util.List.of())));

        //2구(4초) 후: 첫 타석 4구 중 2구
        clock.now = START.plusSeconds(4);
        GameSnapshot snapshot = game.snapshot();
        assertThat(snapshot.currentAtBat().index()).isZero();
        assertThat(snapshot.currentPitches()).hasSize(2);

        //4구(8초) 후: 첫 타석 완료, 두 번째 타석 0구
        clock.now = START.plusSeconds(8);
        snapshot = game.snapshot();
        assertThat(snapshot.completedAtBats()).hasSize(1);
        assertThat(snapshot.currentAtBat().index()).isEqualTo(1);
        assertThat(snapshot.currentPitches()).isEmpty();
    }

    @Test
    void 마지막_투구_시각에_FINAL이고_최종_점수와_결과를_보인다() {
        MutableClock clock = new MutableClock(CREATED);
        SimGame game = game(clock);

        //마지막 투구 직전: LIVE, 진행 점수 1:0
        clock.now = START.plusSeconds(103);
        GameSnapshot live = game.snapshot();
        assertThat(live.status()).isEqualTo(GameStatus.LIVE);
        assertThat(live.score()).isEqualTo(new Score(1, 0));
        assertThat(live.result()).isNull();

        //마지막 투구(52구 = 104초): FINAL, 1:0 홈 승
        clock.now = START.plusSeconds(104);
        GameSnapshot fin = game.snapshot();
        assertThat(fin.status()).isEqualTo(GameStatus.FINAL);
        assertThat(fin.completedAtBats()).hasSize(52);
        assertThat(fin.score()).isEqualTo(new Score(1, 0));
        assertThat(fin.result()).isEqualTo(GameResult.HOME);

        //이후에도 FINAL 유지
        clock.now = START.plus(Duration.ofHours(1));
        assertThat(game.snapshot().status()).isEqualTo(GameStatus.FINAL);
    }
}
