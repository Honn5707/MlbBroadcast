package com.statsapisim.response;

import com.statsapisim.game.Scenario;
import com.statsapisim.game.ScenarioPlan;
import com.statsapisim.game.SimGame;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CanceledScenarioTest {

    private final Fixtures.TestClock clock = new Fixtures.TestClock(Fixtures.CREATED);

    private GameResponses canceledAfter(String seconds){
        ScenarioPlan plan = ScenarioPlan.fromEnv(Scenario.CANCELED, Map.of("SIM_CANCEL_AFTER_SEC", seconds));
        return new GameResponses(new SimGame(Fixtures.config(), clock, Fixtures.homeRunGame(), plan), Fixtures.TEMPLATES, Fixtures.MAPPER);
    }

    @Test
    void 시작_시각에_취소되면_그때부터_Postponed이고_타석이_없다() {
        GameResponses responses = canceledAfter("0");
        clock.now = Fixtures.START.minusMillis(1);
        assertThat(state(responses)).isEqualTo("Preview/Scheduled");
        clock.now = Fixtures.START;
        assertThat(state(responses)).isEqualTo("Final/Postponed");
        assertThat(responses.playByPlay(responses.view()).get("allPlays")).isEmpty();
        JsonNode schedule = responses.schedule(responses.view(), LocalDate.parse("2026-12-01"));
        assertThat(schedule.at("/dates/0/games/0/status/statusCode").asString()).isEqualTo("DO");
        assertThat(schedule.get("totalGamesInProgress").asInt()).isZero();
    }

    @Test
    void 경기_중_취소되면_그_시점에서_멈춘다() {
        //40초 = 20구: 타석 5개 완료(1회 말 선두 홈런 포함, 홈 1:0), 6번째 타석 0구
        GameResponses responses = canceledAfter("40");
        clock.now = Fixtures.START.plusSeconds(39);
        assertThat(state(responses)).isEqualTo("Live/In Progress");
        for(long later : new long[]{40, 10_000}){
            clock.now = Fixtures.START.plusSeconds(later);
            assertThat(state(responses)).isEqualTo("Final/Postponed");
            JsonNode plays = responses.playByPlay(responses.view()).get("allPlays");
            assertThat(plays).hasSize(6);
            assertThat(plays.get(5).at("/about/isComplete").asBoolean()).isFalse();
            JsonNode live = responses.live(responses.view());
            assertThat(live.get("liveData").has("decisions")).isFalse();
            assertThat(live.at("/liveData/linescore/teams/home/runs").asInt()).isEqualTo(1);
        }
    }

    @Test
    void 경기_종료_이후의_취소는_거부한다() {
        //208구 * 2초 = 416초에 종료
        assertThatThrownBy(() -> canceledAfter("416")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 시작_시각은_초_단위로_올린다() {
        assertThat(start("2026-12-01T07:02:03.596Z")).isEqualTo(Instant.parse("2026-12-01T07:07:04Z"));
        assertThat(start("2026-12-01T07:02:03Z")).isEqualTo(Instant.parse("2026-12-01T07:07:03Z"));
    }

    private Instant start(String created){
        return new SimGame(Fixtures.config(), new Fixtures.TestClock(Instant.parse(created)), Fixtures.homeRunGame()).startTime();
    }

    private String state(GameResponses responses){
        JsonNode status = responses.live(responses.view()).at("/gameData/status");
        return status.get("abstractGameState").asString() + "/" + status.get("detailedState").asString();
    }
}
