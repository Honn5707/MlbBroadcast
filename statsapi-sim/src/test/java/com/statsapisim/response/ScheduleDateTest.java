package com.statsapisim.response;

import com.statsapisim.game.ForceResult;
import com.statsapisim.game.Scenario;
import com.statsapisim.game.SimConfig;
import com.statsapisim.game.SimGame;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

//일정: date가 경기 시작 시각의 UTC 날짜와 같으면 가상 경기 1개, 다르면 빈 dates(totalGames 0)
class ScheduleDateTest {

    @Test
    void 시작_시각의_UTC_날짜면_경기_1개() {
        Fixtures.TestClock clock = new Fixtures.TestClock(Fixtures.CREATED);
        GameResponses responses = Fixtures.responses(clock, Fixtures.homeRunGame());
        JsonNode schedule = responses.schedule(responses.view(), LocalDate.parse("2026-12-01"));

        assertThat(schedule.get("totalGames").asInt()).isEqualTo(1);
        assertThat(schedule.get("dates")).hasSize(1);
        assertThat(schedule.at("/dates/0/date").asString()).isEqualTo("2026-12-01");
        JsonNode game = schedule.at("/dates/0/games/0");
        assertThat(schedule.at("/dates/0/games")).hasSize(1);
        assertThat(game.get("gamePk").asInt()).isEqualTo(990001);
        assertThat(game.get("gameDate").asString()).isEqualTo("2026-12-01T00:05:00Z");
        assertThat(game.get("officialDate").asString()).isEqualTo("2026-12-01");
        assertThat(game.get("season").asString()).isEqualTo("2026");
        assertThat(game.at("/teams/away/team/id").asInt()).isEqualTo(143);
        assertThat(game.at("/teams/home/team/id").asInt()).isEqualTo(121);
    }

    @Test
    void 다른_날짜면_빈_dates() {
        Fixtures.TestClock clock = new Fixtures.TestClock(Fixtures.CREATED);
        GameResponses responses = Fixtures.responses(clock, Fixtures.homeRunGame());
        for(String date : new String[]{"2026-11-30", "2026-12-02"}){
            JsonNode schedule = responses.schedule(responses.view(), LocalDate.parse(date));
            assertThat(schedule.get("dates")).as(date).isEmpty();
            assertThat(schedule.get("totalGames").asInt()).as(date).isZero();
            assertThat(schedule.get("totalItems").asInt()).as(date).isZero();
        }
    }

    @Test
    void 서버_시작과_경기_시작의_날짜가_다르면_경기_시작_날짜를_따른다() {
        //23:58 생성 + 5분 = 다음날 00:03 시작
        Instant created = Instant.parse("2026-12-01T23:58:00Z");
        SimConfig config = new SimConfig(Duration.ofMinutes(5), Duration.ofSeconds(2), 4, 0.80, 0.18, 0.02, 9, 13,
                42, Scenario.NORMAL, ForceResult.RANDOM);
        Fixtures.TestClock clock = new Fixtures.TestClock(created);
        GameResponses responses = new GameResponses(new SimGame(config, clock), Fixtures.TEMPLATES, Fixtures.MAPPER);

        assertThat(responses.schedule(responses.view(), LocalDate.parse("2026-12-01")).get("dates")).isEmpty();
        JsonNode next = responses.schedule(responses.view(), LocalDate.parse("2026-12-02"));
        assertThat(next.get("dates")).hasSize(1);
        assertThat(next.at("/dates/0/games/0/gameDate").asString()).isEqualTo("2026-12-02T00:03:00Z");
    }
}
