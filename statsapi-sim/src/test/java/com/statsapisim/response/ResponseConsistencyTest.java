package com.statsapisim.response;

import com.statsapisim.game.GameSimulator;
import com.statsapisim.game.SimulatedGame;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

//같은 시각의 5개 응답에서 점수, 이닝, 아웃 카운트, 공개 타석 수, 상태가 서로 일치
class ResponseConsistencyTest {

    @ParameterizedTest
    @ValueSource(longs = {42, 7, 2026})
    void 같은_시각의_5개_응답은_서로_일치한다(long seed) {
        SimulatedGame game = GameSimulator.simulate(Fixtures.config().withSeed(seed));
        Fixtures.TestClock clock = new Fixtures.TestClock(Fixtures.CREATED);
        GameResponses responses = Fixtures.responses(clock, game);

        //시작 전부터 종료 후까지 투구 단위로 훑기 (경계 포함)
        List<java.time.Instant> instants = new ArrayList<>();
        instants.add(Fixtures.START.minusSeconds(1));
        for(long n = 0; n <= game.totalPitches(); n++){
            instants.add(Fixtures.pitch(n));
            instants.add(Fixtures.pitch(n).plusMillis(1999));
        }
        instants.add(Fixtures.pitch(game.totalPitches()).plusSeconds(3600));

        for(java.time.Instant instant : instants){
            clock.now = instant;
            GameView view = responses.view();
            LocalDate date = LocalDate.ofInstant(Fixtures.START, ZoneOffset.UTC);
            JsonNode schedule = Fixtures.MAPPER.valueToTree(responses.schedule(view, date));
            JsonNode pbp = Fixtures.MAPPER.valueToTree(responses.playByPlay(view));
            JsonNode box = Fixtures.MAPPER.valueToTree(responses.boxscore(view));
            JsonNode ls = Fixtures.MAPPER.valueToTree(responses.linescore(view));
            JsonNode live = Fixtures.MAPPER.valueToTree(responses.live(view));
            String at = "seed " + seed + " @ " + instant;

            //점수: 완료된 마지막 타석의 result 점수 (없으면 0:0)
            int home = 0, away = 0;
            for(JsonNode play : pbp.get("allPlays")){
                if(play.at("/about/isComplete").asBoolean()){
                    home = play.at("/result/homeScore").asInt();
                    away = play.at("/result/awayScore").asInt();
                }
            }
            assertThat(ls.at("/teams/home/runs").asInt()).as(at).isEqualTo(home);
            assertThat(ls.at("/teams/away/runs").asInt()).as(at).isEqualTo(away);
            assertThat(live.at("/liveData/linescore/teams/home/runs").asInt()).as(at).isEqualTo(home);
            assertThat(live.at("/liveData/linescore/teams/away/runs").asInt()).as(at).isEqualTo(away);
            assertThat(schedule.at("/dates/0/games/0/teams/home/score").asInt()).as(at).isEqualTo(home);
            assertThat(schedule.at("/dates/0/games/0/teams/away/score").asInt()).as(at).isEqualTo(away);
            int inningRunsHome = 0, inningRunsAway = 0;
            for(JsonNode inning : ls.get("innings")){
                inningRunsHome += inning.at("/home/runs").asInt();
                inningRunsAway += inning.at("/away/runs").asInt();
            }
            assertThat(inningRunsHome).as(at).isEqualTo(home);
            assertThat(inningRunsAway).as(at).isEqualTo(away);

            //이닝, 아웃
            assertThat(live.at("/liveData/linescore/currentInning").asInt()).as(at).isEqualTo(ls.get("currentInning").asInt());
            assertThat(live.at("/liveData/linescore/outs").asInt()).as(at).isEqualTo(ls.get("outs").asInt());
            if(pbp.has("currentPlay")){
                assertThat(pbp.at("/currentPlay/about/inning").asInt()).as(at).isEqualTo(ls.get("currentInning").asInt());
                assertThat(pbp.at("/currentPlay/about/isTopInning").asBoolean()).as(at).isEqualTo(ls.get("isTopInning").asBoolean());
                assertThat(pbp.at("/currentPlay/count/outs").asInt()).as(at).isEqualTo(ls.get("outs").asInt());
                assertThat(pbp.at("/currentPlay/count/balls").asInt()).as(at).isEqualTo(ls.get("balls").asInt());
                assertThat(pbp.at("/currentPlay/count/strikes").asInt()).as(at).isEqualTo(ls.get("strikes").asInt());
            }

            //공개 타석 수
            int plays = pbp.get("allPlays").size();
            assertThat(live.at("/liveData/plays/allPlays").size()).as(at).isEqualTo(plays);
            int byInning = 0;
            for(JsonNode inning : pbp.get("playsByInning")) byInning += inning.get("top").size() + inning.get("bottom").size();
            assertThat(byInning).as(at).isEqualTo(plays);
            assertThat(live.at("/liveData/plays")).as(at).isEqualTo(withoutCopyright(pbp));

            //상태
            String state = live.at("/gameData/status/abstractGameState").asString();
            assertThat(schedule.at("/dates/0/games/0/status/abstractGameState").asString()).as(at).isEqualTo(state);

            //boxscore 타순 = 수비/공격 선수 집합과 일치
            assertThat(box.at("/teams/home/battingOrder")).as(at).hasSize(9);
            assertThat(live.at("/liveData/boxscore/teams/home/battingOrder")).as(at).isEqualTo(box.at("/teams/home/battingOrder"));
        }
    }

    private static JsonNode withoutCopyright(JsonNode node){
        tools.jackson.databind.node.ObjectNode copy = (tools.jackson.databind.node.ObjectNode) node.deepCopy();
        copy.remove("copyright");
        return copy;
    }
}
