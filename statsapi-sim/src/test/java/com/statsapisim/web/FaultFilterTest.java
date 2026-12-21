package com.statsapisim.web;

import com.statsapisim.game.Scenario;
import com.statsapisim.game.ScenarioPlan;
import com.statsapisim.game.SimConfig;
import com.statsapisim.game.SimGame;
import com.statsapisim.game.GameSimulator;
import com.statsapisim.response.GameResponses;
import com.statsapisim.response.Templates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

//오류 주입: 지정한 API가 지정한 구간에서만 고장 나고, 그 외에는 정상 응답
class FaultFilterTest {

    static final JsonMapper MAPPER = JsonMapper.builder().build();
    static final Templates TEMPLATES = new Templates(MAPPER);
    static final String LIVE = "/api/v1.1/game/990001/feed/live", PBP = "/api/v1/game/990001/playByPlay";
    static final Instant CREATED = Instant.parse("2026-12-01T00:00:00Z"), START = CREATED.plusSeconds(300);

    Instant now = CREATED;
    final Clock clock = new Clock() {
        @Override public ZoneId getZone(){ return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone){ return this; }
        @Override public Instant instant(){ return now; }
    };

    private MockMvc server(String type, String target, String start, String duration, Duration hang){
        ScenarioPlan plan = ScenarioPlan.fromEnv(Scenario.FAULT, Map.of("SIM_FAULT_TYPE", type, "SIM_FAULT_TARGET", target,
                "SIM_FAULT_START_SEC", start, "SIM_FAULT_DURATION_SEC", duration));
        SimConfig config = SimConfig.defaults();
        SimGame game = new SimGame(config, clock, GameSimulator.simulate(config), plan);
        return MockMvcBuilders.standaloneSetup(new GameController(new GameResponses(game, TEMPLATES, MAPPER)))
                .addFilters(new FaultFilter(game, plan, hang)).build();
    }

    private MockHttpServletResponse at(MockMvc mvc, long second, String path) throws Exception {
        now = START.plusSeconds(second);
        return mvc.perform(get(path)).andReturn().getResponse();
    }

    @Test
    void 구간_경계와_대상만_고장난다() throws Exception {
        MockMvc mvc = server("HTTP_5XX", "PLAY_BY_PLAY,LIVE", "100,200", "50,0", Duration.ZERO);
        assertThat(at(mvc, 99, PBP).getStatus()).isEqualTo(200);
        assertThat(at(mvc, 100, PBP).getStatus()).isEqualTo(503);
        assertThat(at(mvc, 100, LIVE).getStatus()).isEqualTo(200);
        assertThat(at(mvc, 149, PBP).getStatus()).isEqualTo(503);
        assertThat(at(mvc, 150, PBP).getStatus()).isEqualTo(200);
        assertThat(at(mvc, 200, LIVE).getStatus()).isEqualTo(503);
        //지속 시간 0 = 끝나지 않음
        assertThat(at(mvc, 100_000, LIVE).getStatus()).isEqualTo(503);
        assertThat(at(mvc, 100_000, "/api/v1/game/990001/linescore").getStatus()).isEqualTo(200);
    }

    @Test
    void 깨진_JSON은_200이지만_해석할_수_없다() throws Exception {
        MockHttpServletResponse response = at(server("BROKEN_JSON", "LIVE", "0", "10", Duration.ZERO), 5, LIVE);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThatThrownBy(() -> MAPPER.readTree(response.getContentAsString())).isInstanceOf(JacksonException.class);
    }

    @ParameterizedTest
    @CsvSource({
            "MISSING_SCORE, LIVE, /liveData/linescore/teams/home/runs, /gameData/status/abstractGameState",
            "MISSING_STATUS, LIVE, /gameData/status, /liveData/linescore/teams/home/runs",
            "MISSING_PLAYS, PLAY_BY_PLAY, /allPlays, /currentPlay"
    })
    void 부분_누락은_해당_필드만_없앤다(String type, String target, String missing, String kept) throws Exception {
        String path = target.equals("LIVE") ? LIVE : PBP;
        JsonNode body = MAPPER.readTree(at(server(type, target, "0", "10", Duration.ZERO), 5, path).getContentAsString());
        assertThat(body.at(missing).isMissingNode()).isTrue();
        assertThat(body.at(kept).isMissingNode()).isFalse();
    }

    @Test
    void 타임아웃은_응답을_붙잡아_둔다() throws Exception {
        MockMvc mvc = server("TIMEOUT", "LIVE", "0", "10", Duration.ofMillis(300));
        long begin = System.nanoTime();
        at(mvc, 5, LIVE);
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isGreaterThanOrEqualTo(Duration.ofMillis(300));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "HTTP_9XX|LIVE|0|10", "HTTP_5XX|SCHEDULE|0|10", "MISSING_SCORE|PLAY_BY_PLAY|0|10",
            "MISSING_PLAYS|LIVE|0|10", "HTTP_5XX|LIVE|-1|10", "HTTP_5XX|LIVE,LIVE|0|10", "HTTP_5XX|LIVE|0|"
    })
    void 잘못된_설정은_거부한다(String type, String target, String start, String duration){
        Map<String, String> env = new HashMap<>(Map.of("SIM_FAULT_TYPE", type, "SIM_FAULT_TARGET", target, "SIM_FAULT_START_SEC", start));
        if(duration != null) env.put("SIM_FAULT_DURATION_SEC", duration);
        assertThatThrownBy(() -> ScenarioPlan.fromEnv(Scenario.FAULT, env)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ScenarioPlan.fromEnv(Scenario.NORMAL, Map.of("SIM_FAULT_TYPE", "HTTP_5XX"))).isInstanceOf(IllegalArgumentException.class);
    }
}
