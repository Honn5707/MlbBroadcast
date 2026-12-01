package com.statsapisim.response;

import com.statsapisim.roster.HomePlayer;
import com.statsapisim.roster.AwayPlayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;

import static com.statsapisim.response.Fixtures.START;
import static com.statsapisim.response.Fixtures.pitch;
import static org.assertj.core.api.Assertions.assertThat;

//시각별 응답 경계 (스크립트 경기: 52타석, 208구, 1회 말 선두 홈런, 9회 초 종료 1:0 홈 승)
//상태 규칙: now < 시작 -> SCHEDULED, 시작 <= now < 마지막 투구(시작+208*2초) -> LIVE, 이후 FINAL
//n번째 투구는 시작 + n*2초에 공개
class ResponseTimelineTest {

    static final LocalDate GAME_DATE = LocalDate.parse("2026-12-01");

    Fixtures.TestClock clock;
    GameResponses responses;

    @BeforeEach
    void setUp(){
        clock = new Fixtures.TestClock(Fixtures.CREATED);
        responses = Fixtures.responses(clock, Fixtures.homeRunGame());
    }

    private JsonNode playByPlay(){ return Fixtures.MAPPER.valueToTree(responses.playByPlay(responses.view())); }
    private JsonNode linescore(){ return Fixtures.MAPPER.valueToTree(responses.linescore(responses.view())); }
    private JsonNode live(){ return Fixtures.MAPPER.valueToTree(responses.live(responses.view())); }
    private JsonNode schedule(){ return Fixtures.MAPPER.valueToTree(responses.schedule(responses.view(), GAME_DATE)); }

    @Test
    void 시작_전에는_Preview이고_타석이_없다() {
        clock.now = START.minusSeconds(1);

        assertThat(live().at("/gameData/status/abstractGameState").asString()).isEqualTo("Preview");
        assertThat(live().at("/gameData/status/detailedState").asString()).isEqualTo("Scheduled");
        assertThat(schedule().at("/dates/0/games/0/status/abstractGameState").asString()).isEqualTo("Preview");
        assertThat(playByPlay().get("allPlays")).isEmpty();
        assertThat(playByPlay().has("currentPlay")).isFalse();
        assertThat(linescore().get("innings")).isEmpty();
        assertThat(linescore().get("outs").asInt()).isZero();
        assertThat(live().at("/liveData/linescore/teams/home/runs").asInt()).isZero();
    }

    @Test
    void 시작_정각에는_Live이고_첫_타석에_투구가_없다() {
        clock.now = START;

        JsonNode pbp = playByPlay();
        assertThat(live().at("/gameData/status/abstractGameState").asString()).isEqualTo("Live");
        assertThat(pbp.get("allPlays")).hasSize(1);
        assertThat(pbp.at("/currentPlay/atBatIndex").asInt()).isZero();
        assertThat(pbp.at("/currentPlay/about/isComplete").asBoolean()).isFalse();
        assertThat(pbp.at("/currentPlay/playEvents")).isEmpty();
        assertThat(pbp.at("/currentPlay/result").has("event")).isFalse();
        //1회 초 원정 1번 타자, 홈 투수
        assertThat(pbp.at("/currentPlay/matchup/batter/id").asInt()).isEqualTo(AwayPlayer.AWAY_1.id());
        assertThat(pbp.at("/currentPlay/matchup/pitcher/id").asInt()).isEqualTo(HomePlayer.HOME_P.id());
    }

    @Test
    void 진행_중에는_공개된_투구까지만_보인다() {
        //13구: 1회 초 3타석(12구) 완료, 1회 말 첫 타석 1구(볼) 진행 중
        clock.now = pitch(13);
        JsonNode pbp = playByPlay();
        assertThat(pbp.get("allPlays")).hasSize(4);
        assertThat(pbp.at("/currentPlay/atBatIndex").asInt()).isEqualTo(3);
        assertThat(pbp.at("/currentPlay/playEvents")).hasSize(1);
        assertThat(pbp.at("/currentPlay/playEvents/0/details/code").asString()).isEqualTo("B");
        assertThat(pbp.at("/currentPlay/count/balls").asInt()).isEqualTo(1);
        JsonNode ls = linescore();
        assertThat(ls.get("currentInning").asInt()).isEqualTo(1);
        assertThat(ls.get("inningState").asString()).isEqualTo("Bottom");
        assertThat(ls.get("outs").asInt()).isZero();
        assertThat(ls.at("/teams/home/runs").asInt()).isZero();

        //16구: 1회 말 첫 타석 홈런 완료(1:0), 다음 타석 0구
        clock.now = pitch(16);
        pbp = playByPlay();
        assertThat(pbp.get("allPlays")).hasSize(5);
        JsonNode homeRun = pbp.at("/allPlays/3");
        assertThat(homeRun.at("/result/event").asString()).isEqualTo("Home Run");
        assertThat(homeRun.at("/result/eventType").asString()).isEqualTo("home_run");
        assertThat(homeRun.at("/result/rbi").asInt()).isEqualTo(1);
        assertThat(homeRun.at("/result/homeScore").asInt()).isEqualTo(1);
        assertThat(homeRun.at("/playEvents/3/details/code").asString()).isEqualTo("E");
        assertThat(homeRun.at("/runners/0/movement/end").asString()).isEqualTo("score");
        assertThat(pbp.get("scoringPlays")).hasSize(1);
        assertThat(pbp.at("/scoringPlays/0").asInt()).isEqualTo(3);
        assertThat(linescore().at("/teams/home/runs").asInt()).isEqualTo(1);
    }

    @Test
    void 마지막_투구_직전에는_Live이고_마지막_타석이_진행_중() {
        //207구 공개: 52번째 타석(index 51) 3구 진행 중, 9회 초 2아웃
        clock.now = pitch(208).minusMillis(1);

        JsonNode pbp = playByPlay();
        assertThat(live().at("/gameData/status/abstractGameState").asString()).isEqualTo("Live");
        assertThat(pbp.get("allPlays")).hasSize(52);
        assertThat(pbp.at("/currentPlay/atBatIndex").asInt()).isEqualTo(51);
        assertThat(pbp.at("/currentPlay/about/isComplete").asBoolean()).isFalse();
        assertThat(pbp.at("/currentPlay/playEvents")).hasSize(3);
        JsonNode ls = linescore();
        assertThat(ls.get("currentInning").asInt()).isEqualTo(9);
        assertThat(ls.get("isTopInning").asBoolean()).isTrue();
        assertThat(ls.get("outs").asInt()).isEqualTo(2);
        assertThat(live().has("liveData") && live().get("liveData").has("decisions")).isFalse();
    }

    @Test
    void 마지막_투구_정각부터_Final() {
        clock.now = pitch(208);

        JsonNode pbp = playByPlay();
        JsonNode lv = live();
        assertThat(lv.at("/gameData/status/abstractGameState").asString()).isEqualTo("Final");
        assertThat(lv.at("/gameData/status/codedGameState").asString()).isEqualTo("F");
        assertThat(pbp.get("allPlays")).hasSize(52);
        for(JsonNode play : pbp.get("allPlays")) assertThat(play.at("/about/isComplete").asBoolean()).isTrue();
        assertThat(pbp.at("/currentPlay/atBatIndex").asInt()).isEqualTo(51);
        JsonNode ls = linescore();
        assertThat(ls.get("outs").asInt()).isEqualTo(3);
        assertThat(ls.at("/teams/home/isWinner").asBoolean()).isTrue();
        assertThat(ls.at("/teams/away/isWinner").asBoolean()).isFalse();
        assertThat(lv.at("/liveData/decisions/winner/id").asInt()).isEqualTo(HomePlayer.HOME_P.id());
        assertThat(lv.at("/liveData/decisions/loser/id").asInt()).isEqualTo(AwayPlayer.AWAY_P.id());
        assertThat(schedule().at("/dates/0/games/0/teams/home/isWinner").asBoolean()).isTrue();
        //9회 말 없음
        assertThat(pbp.get("allPlays")).noneMatch(p -> p.at("/about/inning").asInt() == 9 && !p.at("/about/isTopInning").asBoolean());
    }

    @Test
    void 최종_점수는_마지막_타석_직후_누적_점수() {
        clock.now = pitch(208).plusSeconds(3600);

        JsonNode last = playByPlay().at("/allPlays/51/result");
        //규칙상 1:0 홈 승
        assertThat(last.get("homeScore").asInt()).isEqualTo(1);
        assertThat(last.get("awayScore").asInt()).isZero();
        assertThat(linescore().at("/teams/home/runs").asInt()).isEqualTo(1);
        assertThat(linescore().at("/teams/away/runs").asInt()).isZero();
        assertThat(live().at("/liveData/linescore/teams/home/runs").asInt()).isEqualTo(1);
        assertThat(schedule().at("/dates/0/games/0/teams/home/score").asInt()).isEqualTo(1);
        assertThat(schedule().at("/dates/0/games/0/teams/away/score").asInt()).isZero();
    }

    @Test
    void 결과별_문자열은_승인된_표와_같다() {
        clock.now = pitch(208);
        JsonNode pbp = playByPlay();

        JsonNode out = pbp.at("/allPlays/0");
        assertThat(out.at("/result/event").asString()).isEqualTo("Groundout");
        assertThat(out.at("/result/eventType").asString()).isEqualTo("field_out");
        assertThat(out.at("/result/isOut").asBoolean()).isTrue();
        assertThat(out.at("/playEvents/3/details/code").asString()).isEqualTo("X");
        assertThat(out.at("/playEvents/3/details/description").asString()).isEqualTo("In play, out(s)");
        assertThat(out.at("/runners/0/movement/outBase").asString()).isEqualTo("1B");
        assertThat(out.at("/runners/0/movement/outNumber").asInt()).isEqualTo(1);
        //앞 3구는 볼(B), 구종 FF, 4구째 인플레이
        for(int i = 0; i < 3; i++){
            assertThat(out.at("/playEvents/" + i + "/details/code").asString()).isEqualTo("B");
            assertThat(out.at("/playEvents/" + i + "/details/type/code").asString()).isEqualTo("FF");
            assertThat(out.at("/playEvents/" + i + "/pitchNumber").asInt()).isEqualTo(i + 1);
        }
        assertThat(out.at("/playEvents/3/details/type/description").asString()).isEqualTo("Four-Seam Fastball");
        assertThat(out.at("/playEvents/0/pitchData/startSpeed").asDouble()).isEqualTo(94.8);
        //이름은 숫자: 원정 1번 = "1", 홈 1루수(HOME_4) = "14"
        assertThat(out.at("/result/description").asString()).isEqualTo("1 grounds out to first baseman 14.");
    }
}
