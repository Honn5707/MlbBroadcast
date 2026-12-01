package com.statsapisim.response;

import com.statsapisim.game.GameSimulator;
import com.statsapisim.game.GameSimulatorAccess;
import com.statsapisim.game.SimulatedGame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

//matchup의 상황/선수 필드는 틀 타석 값이 아니라 해당 타석 상태로 계산되어야 함 (녹화본 79/79로 검증한 규칙)
//- splits.menOnBase: 타석 종료 후 주자(postOn*) 기준. 없음 Empty / 1루만 Men_On / 2·3루 주자 RISP / 만루 Loaded
//- batSide: 타자의 타석 방향, 스위치(S)는 투수 반대편 / pitchHand: 투수의 투구 손
//- splits.batter = "vs_" + 투구 손 + "HP", splits.pitcher = "vs_" + 타석 방향 + "HB"
class MatchupConsistencyTest {

    static final double OUT = 0.0, SINGLE = 0.90, HR = 0.99;

    //타석당 4구: 앞 3구 판정 난수(0.0 = 볼) + 결과 난수
    static List<Double> atBats(double... outcomes){
        List<Double> script = new ArrayList<>();
        for(double outcome : outcomes){
            script.addAll(List.of(0.0, 0.0, 0.0));
            script.add(outcome);
        }
        return script;
    }

    //1회 초: 1번 단타, 2번 단타, 3번 단타(만루), 4번 만루 홈런, 5~7번 아웃
    //1회 말: 1번 아웃, 2번 단타, 3번 아웃 (이후 전부 아웃)
    static final List<Double> SCRIPT = atBats(SINGLE, SINGLE, SINGLE, HR, OUT, OUT, OUT, OUT, SINGLE, OUT);

    //녹화본 틀 선수의 타석 방향/투구 손 (recorded/live.json gameData.players)
    //원정 1번(Schwarber) L, 2번(Turner) R, 3번(Hill) R, 4번(틀 Arraez) L / 원정 투수(Sánchez) L
    //홈 1번(Lindor) S(스위치), 2번(Soto) L, 3번(Bichette) R / 홈 투수(Tong) R

    @Test
    void 손계산한_타석별_matchup_값과_같다() {
        Fixtures.TestClock clock = new Fixtures.TestClock(Fixtures.CREATED);
        GameResponses responses = Fixtures.responses(clock, GameSimulatorAccess.play(Fixtures.config(), SCRIPT));
        clock.now = Fixtures.pitch(10_000);
        JsonNode plays = responses.playByPlay(responses.view()).get("allPlays");

        //index, menOnBase, batSide, pitchHand, splits.batter, splits.pitcher
        Object[][] expected = {
                {0, "Men_On", "L", "R", "vs_RHP", "vs_LHB"},  //주자 없음에서 단타 -> 1루 (버그 재현 지점: 기존 RISP)
                {1, "RISP",   "R", "R", "vs_RHP", "vs_RHB"},  //1·2루
                {2, "Loaded", "R", "R", "vs_RHP", "vs_RHB"},  //만루
                {3, "Empty",  "L", "R", "vs_RHP", "vs_LHB"},  //만루 홈런 -> 주자 없음
                {7, "Empty",  "R", "L", "vs_LHP", "vs_RHB"},  //1회 말 1번 스위치 타자 vs 좌투 -> 우타석
                {8, "Men_On", "L", "L", "vs_LHP", "vs_LHB"},  //단타 -> 1루
                {9, "Men_On", "R", "L", "vs_LHP", "vs_RHB"},  //1루 주자 둔 채 아웃 (기존 Empty)
        };
        for(Object[] row : expected){
            JsonNode m = plays.get((int) row[0]).get("matchup");
            String at = "atBatIndex " + row[0];
            assertThat(m.at("/splits/menOnBase").asString()).as(at).isEqualTo(row[1]);
            assertThat(m.at("/batSide/code").asString()).as(at).isEqualTo(row[2]);
            assertThat(m.at("/pitchHand/code").asString()).as(at).isEqualTo(row[3]);
            assertThat(m.at("/splits/batter").asString()).as(at).isEqualTo(row[4]);
            assertThat(m.at("/splits/pitcher").asString()).as(at).isEqualTo(row[5]);
        }
        assertThat(plays.get(7).at("/matchup/batSide/description").asString()).isEqualTo("Right");
        assertThat(plays.get(7).at("/matchup/pitchHand/description").asString()).isEqualTo("Left");
    }

    @Test
    void 진행_중_타석은_현재_주자_기준() {
        Fixtures.TestClock clock = new Fixtures.TestClock(Fixtures.CREATED);
        GameResponses responses = Fixtures.responses(clock, GameSimulatorAccess.play(Fixtures.config(), SCRIPT));
        //5구: 첫 타석(4구) 완료 후 두 번째 타석 1구 진행 중 -> 현재 주자 1루
        clock.now = Fixtures.pitch(5);
        JsonNode current = responses.playByPlay(responses.view()).get("currentPlay");

        assertThat(current.get("atBatIndex").asInt()).isEqualTo(1);
        assertThat(current.at("/about/isComplete").asBoolean()).isFalse();
        assertThat(current.at("/matchup/splits/menOnBase").asString()).isEqualTo("Men_On");
        assertThat(current.at("/matchup").has("postOnFirst")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(longs = {42, 7, 2026, 78})
    void 모든_타석의_matchup이_주자_상태와_선수_정보로_설명된다(long seed) {
        SimulatedGame game = GameSimulator.simulate(Fixtures.config().withSeed(seed));
        Fixtures.TestClock clock = new Fixtures.TestClock(Fixtures.CREATED);
        GameResponses responses = Fixtures.responses(clock, game);
        clock.now = Fixtures.pitch(game.totalPitches());
        JsonNode live = responses.live(responses.view());
        JsonNode players = live.at("/gameData/players");

        for(JsonNode play : live.at("/liveData/plays/allPlays")){
            JsonNode m = play.get("matchup");
            String at = "seed " + seed + " atBatIndex " + play.get("atBatIndex").asInt();
            boolean first = m.has("postOnFirst"), second = m.has("postOnSecond"), third = m.has("postOnThird");
            String men = first && second && third ? "Loaded" : second || third ? "RISP" : first ? "Men_On" : "Empty";
            assertThat(m.at("/splits/menOnBase").asString()).as(at).isEqualTo(men);

            String hand = players.at("/ID" + m.at("/pitcher/id").asInt() + "/pitchHand/code").asString();
            String side = players.at("/ID" + m.at("/batter/id").asInt() + "/batSide/code").asString();
            if("S".equals(side)) side = "R".equals(hand) ? "L" : "R";
            assertThat(m.at("/pitchHand/code").asString()).as(at).isEqualTo(hand);
            assertThat(m.at("/batSide/code").asString()).as(at).isEqualTo(side);
            assertThat(m.at("/splits/batter").asString()).as(at).isEqualTo("vs_" + hand + "HP");
            assertThat(m.at("/splits/pitcher").asString()).as(at).isEqualTo("vs_" + side + "HB");
        }
    }
}
