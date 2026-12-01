package com.statsapisim.game;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static com.statsapisim.game.ScriptedRandomness.HR;
import static com.statsapisim.game.ScriptedRandomness.OUT;
import static com.statsapisim.game.ScriptedRandomness.SINGLE;
import static com.statsapisim.game.Scripts.concat;
import static com.statsapisim.game.Scripts.of;
import static com.statsapisim.game.Scripts.onePitch;
import static com.statsapisim.game.Scripts.outs;
import static org.assertj.core.api.Assertions.assertThat;

//기대값은 모두 설계 4장 규칙으로 직접 계산한 값 (주석에 계산 근거)
//타석당 1구 설정이면 타석마다 결과 난수 1개만 소비하므로, 스크립트 한 칸 = 타석 하나
class GameSimulatorTest {

    private static SimulatedGame play(List<Double> script){
        return GameSimulator.play(onePitch(), SimConfig.DEFAULT_SEED, ScriptedRandomness.thenOuts(script));
    }

    @Nested
    class 재현성 {

        @Test
        void 같은_시드면_같은_경기() {
            SimConfig config = SimConfig.defaults();
            SimulatedGame first = GameSimulator.simulate(config);
            SimulatedGame second = GameSimulator.simulate(config);

            assertThat(second.atBats()).isEqualTo(first.atBats());
            assertThat(second.finalScore()).isEqualTo(first.finalScore());
            assertThat(second.result()).isEqualTo(first.result());
        }

        @Test
        void 다른_시드면_다른_경기() {
            SimulatedGame seed42 = GameSimulator.simulate(SimConfig.defaults());
            SimulatedGame seed43 = GameSimulator.simulate(SimConfig.fromEnv(java.util.Map.of("SIM_SEED", "43")));

            assertThat(seed43.atBats()).isNotEqualTo(seed42.atBats());
        }
    }

    @Test
    void 쓰리아웃이면_공수_교대하고_타순은_이어진다() {
        //1회 초: 원정 1~3번 아웃 / 1회 말: 홈 1번 단타, 2~4번 아웃 / 2회 초: 원정 4번부터
        SimulatedGame game = play(concat(outs(3), of(SINGLE)));

        AtBat thirdOut = game.atBats().get(2);
        assertThat(thirdOut.outsAfter()).isEqualTo(3);

        AtBat bottomFirst = game.atBats().get(3);
        assertThat(bottomFirst.inning()).isEqualTo(1);
        assertThat(bottomFirst.isTopInning()).isFalse();
        assertThat(bottomFirst.battingTeam()).isEqualTo(TeamSide.HOME);
        assertThat(bottomFirst.batterSlot()).isEqualTo(0);
        assertThat(bottomFirst.outsBefore()).isZero();
        assertThat(bottomFirst.basesBefore()).isEqualTo(Bases.EMPTY);

        //단타 주자는 다음 타석에 1루
        assertThat(game.atBats().get(4).basesBefore()).isEqualTo(new Bases(0, null, null));

        //1회 말은 단타 1 + 아웃 3 = 타석 4개 (index 3~6), 2회 초 첫 타석은 index 7
        AtBat topSecond = game.atBats().get(7);
        assertThat(topSecond.inning()).isEqualTo(2);
        assertThat(topSecond.isTopInning()).isTrue();
        assertThat(topSecond.battingTeam()).isEqualTo(TeamSide.AWAY);
        assertThat(topSecond.batterSlot()).isEqualTo(3);
        assertThat(topSecond.outsBefore()).isZero();
        assertThat(topSecond.basesBefore()).isEqualTo(Bases.EMPTY);
    }

    @Test
    void 단타는_한_루씩_진루하고_3루_주자만_득점_홈런은_전원_득점() {
        //1회 초 원정: 1~4번 단타, 5번 홈런, 이후 전부 아웃
        SimulatedGame game = play(of(SINGLE, SINGLE, SINGLE, SINGLE, HR));
        List<AtBat> ab = game.atBats();

        assertThat(ab.get(0).basesAfter()).isEqualTo(new Bases(0, null, null));
        assertThat(ab.get(1).basesAfter()).isEqualTo(new Bases(1, 0, null));
        assertThat(ab.get(2).basesAfter()).isEqualTo(new Bases(2, 1, 0));
        assertThat(ab.get(2).runs()).isZero();

        //만루 단타: 3루 주자(1번) 득점, 주자 한 루씩, 타자(4번 = 슬롯 3) 1루
        assertThat(ab.get(3).scoredRunners()).containsExactly(0);
        assertThat(ab.get(3).basesAfter()).isEqualTo(new Bases(3, 2, 1));
        assertThat(ab.get(3).scoreAfter()).isEqualTo(new Score(0, 1));

        //만루 홈런: 3루(2번) -> 2루(3번) -> 1루(4번) -> 타자(5번) 4득점, 누상 비움
        assertThat(ab.get(4).scoredRunners()).containsExactly(1, 2, 3, 4);
        assertThat(ab.get(4).basesAfter()).isEqualTo(Bases.EMPTY);
        assertThat(ab.get(4).scoreAfter()).isEqualTo(new Score(0, 5));

        //원정 리드라 9회 말까지 진행: 1회 초 5+3, 1회 말 3, 2~8회 6*7, 9회 초 3, 9회 말 3 = 59타석
        assertThat(ab).hasSize(59);
        assertThat(game.lastAtBat().inning()).isEqualTo(9);
        assertThat(game.lastAtBat().isTopInning()).isFalse();
        assertThat(game.finalScore()).isEqualTo(new Score(0, 5));
        assertThat(game.result()).isEqualTo(GameResult.VISIT);
    }

    @Test
    void 아웃은_주자를_움직이지_않는다() {
        SimulatedGame game = play(of(SINGLE, OUT));

        assertThat(game.atBats().get(1).basesBefore()).isEqualTo(new Bases(0, null, null));
        assertThat(game.atBats().get(1).basesAfter()).isEqualTo(new Bases(0, null, null));
        assertThat(game.atBats().get(1).outsAfter()).isEqualTo(1);
    }

    @Test
    void 구회_초_종료시_홈팀이_앞서면_말_공격을_하지_않는다() {
        //1회 초 아웃 3 / 1회 말 홈런(홈 1:0) 후 아웃 3 / 이후 전부 아웃
        //1회 말 리드는 정규 이닝 전이라 계속 진행. 9회 초 종료 시 홈 리드 -> FINAL
        SimulatedGame game = play(concat(outs(3), of(HR)));

        //1회 초 3, 1회 말 4, 2~8회 42, 9회 초 3 = 52타석
        assertThat(game.atBats()).hasSize(52);
        assertThat(game.lastAtBat().inning()).isEqualTo(9);
        assertThat(game.lastAtBat().isTopInning()).isTrue();
        assertThat(game.lastAtBat().outsAfter()).isEqualTo(3);
        assertThat(game.atBats()).noneMatch(atBat -> atBat.inning() == 9 && !atBat.isTopInning());
        assertThat(game.finalScore()).isEqualTo(new Score(1, 0));
        assertThat(game.result()).isEqualTo(GameResult.HOME);
    }

    @Test
    void 구회_말_홈팀이_앞서는_순간_끝내기() {
        //1~8회 전부 아웃(48) / 9회 초 원정 홈런(0:1) 후 아웃 3 / 9회 말 단타, 홈런 -> 2:1 끝내기
        SimulatedGame game = play(concat(outs(48), of(HR), outs(3), of(SINGLE, HR)));

        //48 + 4 + 2 = 54타석, 아웃 없이 종료
        assertThat(game.atBats()).hasSize(54);
        AtBat last = game.lastAtBat();
        assertThat(last.inning()).isEqualTo(9);
        assertThat(last.isTopInning()).isFalse();
        assertThat(last.result()).isEqualTo(AtBatResult.HOME_RUN);
        assertThat(last.outsAfter()).isZero();
        assertThat(last.scoreAfter()).isEqualTo(new Score(2, 1));
        assertThat(game.result()).isEqualTo(GameResult.HOME);
    }

    @Test
    void 정규_이닝_전에는_말_공격_리드로_끝나지_않는다() {
        //1회 말 홈런으로 홈 리드여도 1회 말은 아웃 3개까지 진행
        SimulatedGame game = play(concat(outs(3), of(HR)));

        assertThat(game.atBats().get(4).inning()).isEqualTo(1);
        assertThat(game.atBats().get(4).isTopInning()).isFalse();
        assertThat(game.atBats().get(6).outsAfter()).isEqualTo(3);
    }

    @Nested
    class 연장 {

        @Test
        void 구회_종료시_동점이면_연장하고_13회_종료시_동점이면_무승부() {
            //전부 아웃 -> 0:0, 13회 말 아웃 3에서 종료: 13 * 6 = 78타석
            SimulatedGame game = play(List.of());

            assertThat(game.atBats()).hasSize(78);
            assertThat(game.atBats()).anyMatch(atBat -> atBat.inning() == 10);
            AtBat last = game.lastAtBat();
            assertThat(last.inning()).isEqualTo(13);
            assertThat(last.isTopInning()).isFalse();
            assertThat(last.outsAfter()).isEqualTo(3);
            assertThat(game.finalScore()).isEqualTo(new Score(0, 0));
            assertThat(game.result()).isEqualTo(GameResult.NONE);
        }

        @Test
        void 연장_말_종료시_원정이_앞서면_종료() {
            //1~9회 아웃(54) / 10회 초 홈런(0:1) 후 아웃 3 / 10회 말 아웃 3 -> 54 + 4 + 3 = 61타석
            SimulatedGame game = play(concat(outs(54), of(HR)));

            assertThat(game.atBats()).hasSize(61);
            assertThat(game.lastAtBat().inning()).isEqualTo(10);
            assertThat(game.lastAtBat().isTopInning()).isFalse();
            assertThat(game.result()).isEqualTo(GameResult.VISIT);
        }

        @Test
        void 최대_이닝_말에도_끝내기가_적용된다() {
            //연장 초 종료 시 홈 리드는 발생할 수 없음(직전 말이 동점으로 끝나야 연장이 이어지므로)
            //1~12회 아웃(72) / 13회 초 아웃 3(75)에서 0:0 -> 13회 말 홈런이면 1:0 끝내기 (76타석)
            SimulatedGame game = play(concat(outs(75), of(HR)));

            assertThat(game.atBats()).hasSize(76);
            assertThat(game.lastAtBat().inning()).isEqualTo(13);
            assertThat(game.lastAtBat().isTopInning()).isFalse();
            assertThat(game.result()).isEqualTo(GameResult.HOME);
        }
    }

    @Nested
    class 결과_강제 {

        //시드별 경기 지정: 42 = 홈 1:0 승(52타석), 43 = 원정 0:5 승(59타석), 44 = 0:0 무승부(78타석), 그 외 = 홈 승
        private static Randomness scriptedBySeed(long seed){
            if(seed == 43) return ScriptedRandomness.thenOuts(of(SINGLE, SINGLE, SINGLE, SINGLE, HR));
            if(seed == 44) return ScriptedRandomness.thenOuts(List.of());
            return ScriptedRandomness.thenOuts(concat(outs(3), of(HR)));
        }

        private static SimulatedGame simulate(ForceResult force){
            return GameSimulator.simulate(Scripts.config(1, force), GameSimulatorTest.결과_강제::scriptedBySeed);
        }

        @Test
        void RANDOM은_SIM_SEED로_한_번만_진행한다() {
            SimulatedGame game = simulate(ForceResult.RANDOM);

            assertThat(game.seed()).isEqualTo(42L);
            assertThat(game.finalScore()).isEqualTo(new Score(1, 0));
        }

        @Test
        void 첫_시드의_결과가_지정_결과와_같으면_그대로_사용한다() {
            SimulatedGame game = simulate(ForceResult.HOME);

            assertThat(game.seed()).isEqualTo(42L);
            assertThat(game.result()).isEqualTo(GameResult.HOME);
        }

        @Test
        void VISIT_지정이면_원정이_이기는_첫_시드를_찾는다() {
            //42(홈 승) 불일치 -> 43(원정 0:5 승) 선택
            SimulatedGame game = simulate(ForceResult.VISIT);

            assertThat(game.seed()).isEqualTo(43L);
            assertThat(game.atBats()).hasSize(59);
            assertThat(game.finalScore()).isEqualTo(new Score(0, 5));
            assertThat(game.result()).isEqualTo(GameResult.VISIT);
        }

        @Test
        void NONE_지정이면_무승부가_나오는_첫_시드를_찾는다() {
            //42(홈 승), 43(원정 승) 불일치 -> 44(0:0 무승부) 선택
            SimulatedGame game = simulate(ForceResult.NONE);

            assertThat(game.seed()).isEqualTo(44L);
            assertThat(game.atBats()).hasSize(78);
            assertThat(game.finalScore()).isEqualTo(new Score(0, 0));
            assertThat(game.result()).isEqualTo(GameResult.NONE);
        }

        @Test
        void 점수를_조정하지_않으므로_최종_점수는_마지막_타석_점수와_같다() {
            for(ForceResult force : ForceResult.values()){
                SimulatedGame game = simulate(force);
                assertThat(game.finalScore()).as(force.name()).isEqualTo(game.lastAtBat().scoreAfter());
            }
        }

        @Test
        void 지정_결과를_찾지_못하면_예외() {
            //모든 시드가 홈 승인데 VISIT 지정
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> GameSimulator.simulate(Scripts.config(1, ForceResult.VISIT),
                            seed -> ScriptedRandomness.thenOuts(concat(outs(3), of(HR)))))
                    .isInstanceOf(IllegalStateException.class);
        }

        @ParameterizedTest
        @org.junit.jupiter.params.provider.EnumSource(value = ForceResult.class, names = {"HOME", "VISIT", "NONE"})
        void 실제_시드에서도_지정_결과가_나오는_첫_시드를_고른다(ForceResult force) {
            SimConfig config = Scripts.config(4, force);
            SimulatedGame game = GameSimulator.simulate(config);
            GameResult target = GameResult.valueOf(force.name());

            assertThat(game.result()).isEqualTo(target);
            assertThat(game.finalScore()).isEqualTo(game.lastAtBat().scoreAfter());
            assertThat(game.seed()).isGreaterThanOrEqualTo(42L);
            //선택된 시드 앞의 후보(42 ~ seed-1)는 모두 지정 결과가 아니어야 함
            for(long seed = 42; seed < game.seed(); seed++){
                SimulatedGame skipped = GameSimulator.play(config, seed, new SeededRandomness(seed));
                assertThat(skipped.result()).as("seed " + seed).isNotEqualTo(target);
            }
            //같은 설정이면 같은 경기
            assertThat(GameSimulator.simulate(config)).isEqualTo(game);
        }
    }

    @Nested
    class 투구와_볼카운트 {

        @Test
        void 스트라이크_한도에_걸리면_볼로_바뀌고_마지막_공은_인플레이() {
            //4구 타석, 앞 3구 모두 스트라이크 난수 -> S(0-1), S(0-2), 3구째는 스트라이크 한도라 볼(1-2), 4구 인플레이(1-2)
            SimulatedGame game = GameSimulator.play(Scripts.config(4, ForceResult.RANDOM), SimConfig.DEFAULT_SEED,
                    ScriptedRandomness.thenOuts(of(ScriptedRandomness.STRIKE, ScriptedRandomness.STRIKE, ScriptedRandomness.STRIKE, OUT)));

            assertThat(game.atBats().getFirst().pitches()).containsExactly(
                    new Pitch(1, PitchCall.STRIKE, 0, 1),
                    new Pitch(2, PitchCall.STRIKE, 0, 2),
                    new Pitch(3, PitchCall.BALL, 1, 2),
                    new Pitch(4, PitchCall.IN_PLAY, 1, 2));
        }

        @Test
        void 볼_한도에_걸리면_스트라이크로_바뀐다() {
            //6구 타석, 앞 5구 모두 볼 난수 -> B B B (3-0), 4구째 볼 한도라 S(3-1), 5구째 S(3-2), 6구 인플레이(3-2)
            SimulatedGame game = GameSimulator.play(Scripts.config(6, ForceResult.RANDOM), SimConfig.DEFAULT_SEED,
                    ScriptedRandomness.thenOuts(of(ScriptedRandomness.BALL, ScriptedRandomness.BALL, ScriptedRandomness.BALL,
                            ScriptedRandomness.BALL, ScriptedRandomness.BALL, OUT)));

            assertThat(game.atBats().getFirst().pitches()).containsExactly(
                    new Pitch(1, PitchCall.BALL, 1, 0),
                    new Pitch(2, PitchCall.BALL, 2, 0),
                    new Pitch(3, PitchCall.BALL, 3, 0),
                    new Pitch(4, PitchCall.STRIKE, 3, 1),
                    new Pitch(5, PitchCall.STRIKE, 3, 2),
                    new Pitch(6, PitchCall.IN_PLAY, 3, 2));
        }

        @ParameterizedTest
        @ValueSource(longs = {42, 1, 7, 2026, 823570})
        void 모든_타석은_정해진_투구_수이고_마지막_공만_결과를_정하며_볼카운트_한도를_지킨다(long seed) {
            SimulatedGame game = GameSimulator.simulate(SimConfig.fromEnv(java.util.Map.of("SIM_SEED", String.valueOf(seed))));

            for(AtBat atBat : game.atBats()){
                List<Pitch> pitches = atBat.pitches();
                assertThat(pitches).hasSize(4);
                int balls = 0, strikes = 0;
                for(int i = 0; i < pitches.size(); i++){
                    Pitch pitch = pitches.get(i);
                    assertThat(pitch.number()).isEqualTo(i + 1);
                    boolean last = i == pitches.size() - 1;
                    if(last){
                        assertThat(pitch.call()).isEqualTo(PitchCall.IN_PLAY);
                    } else {
                        assertThat(pitch.call()).isNotEqualTo(PitchCall.IN_PLAY);
                        if(pitch.call() == PitchCall.BALL) balls++; else strikes++;
                    }
                    assertThat(pitch.balls()).isEqualTo(balls).isLessThanOrEqualTo(3);
                    assertThat(pitch.strikes()).isEqualTo(strikes).isLessThanOrEqualTo(2);
                }
            }
        }

        @Test
        void 볼카운트_한도로_불가능한_타석당_투구_수는_거부한다() {
            //앞선 투구는 최대 볼 3 + 스트라이크 2 = 5구, 마지막 1구 포함 최대 6구
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> Scripts.config(7, ForceResult.RANDOM))
                    .isInstanceOf(IllegalArgumentException.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> Scripts.config(0, ForceResult.RANDOM))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
