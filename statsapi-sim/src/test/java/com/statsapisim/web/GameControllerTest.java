package com.statsapisim.web;

import com.statsapisim.game.ForceResult;
import com.statsapisim.game.Scenario;
import com.statsapisim.game.SimConfig;
import com.statsapisim.game.SimGame;
import com.statsapisim.response.GameResponses;
import com.statsapisim.response.Templates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GameControllerTest {

    MockMvc mockMvc;

    @BeforeEach
    void setUp(){
        //시각 고정: 2026-12-01T00:00Z 생성, 00:05Z 시작. 요청 시각 = 생성 시각(시작 전)
        Clock clock = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);
        SimConfig config = new SimConfig(Duration.ofMinutes(5), Duration.ofSeconds(2), 4, 0.80, 0.18, 0.02, 9, 13,
                42, Scenario.NORMAL, ForceResult.RANDOM);
        JsonMapper mapper = JsonMapper.builder().build();
        GameResponses responses = new GameResponses(new SimGame(config, clock), new Templates(mapper), mapper);
        mockMvc = MockMvcBuilders.standaloneSetup(new GameController(responses)).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/game/990001/playByPlay", "/api/v1/game/990001/boxscore",
            "/api/v1/game/990001/linescore", "/api/v1.1/game/990001/feed/live"})
    void 가상_경기_gamePk는_200(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/game/823570/playByPlay", "/api/v1/game/1/boxscore",
            "/api/v1/game/823570/linescore", "/api/v1.1/game/823570/feed/live"})
    void 알_수_없는_gamePk는_404(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isNotFound());
    }

    @Test
    void fields_파라미터는_무시한다() throws Exception {
        String without = mockMvc.perform(get("/api/v1/game/990001/linescore")).andReturn().getResponse().getContentAsString();
        String with = mockMvc.perform(get("/api/v1/game/990001/linescore?fields=defense,catcher,id")).andReturn().getResponse().getContentAsString();
        assertThat(with).isEqualTo(without);
    }

    @Test
    void 일정_조회는_date_기준() throws Exception {
        mockMvc.perform(get("/api/v1/schedule?sportId=1&date=2026-12-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalGames").value(1))
                .andExpect(jsonPath("$.dates[0].games[0].gamePk").value(990001));
        mockMvc.perform(get("/api/v1/schedule?sportId=1&date=2026-12-02"))
                .andExpect(jsonPath("$.totalGames").value(0))
                .andExpect(jsonPath("$.dates").isEmpty());
        mockMvc.perform(get("/api/v1/schedule?sportId=1&date=20261201"))
                .andExpect(status().isBadRequest());
    }
}
