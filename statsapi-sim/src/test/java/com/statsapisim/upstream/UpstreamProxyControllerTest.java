package com.statsapisim.upstream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;

import java.time.Duration;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UpstreamProxyControllerTest {

    static final String UPSTREAM = "https://upstream.test/api";

    MockRestServiceServer server;
    MockMvc mockMvc;

    @BeforeEach
    void setUp(){
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        UpstreamProperties properties = new UpstreamProperties(UPSTREAM, Duration.ofSeconds(1), Duration.ofSeconds(1));
        mockMvc = MockMvcBuilders.standaloneSetup(new UpstreamProxyController(builder.build(), properties)).build();
    }

    @Test
    void 팀_조회는_쿼리를_그대로_붙여_업스트림_응답을_그대로_돌려준다() throws Exception {
        String body = "{\"teams\":[{\"id\":147,\"name\":\"New York Yankees\"}]}";
        server.expect(requestTo(UPSTREAM + "/v1/teams?sportId=1&fields=teams,id,name"))
                .andExpect(method(org.springframework.http.HttpMethod.GET))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        mockMvc.perform(get("/api/v1/teams?sportId=1&fields=teams,id,name"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string(body));
        server.verify();
    }

    @Test
    void 로스터_조회는_팀ID_경로로_중계한다() throws Exception {
        server.expect(requestTo(UPSTREAM + "/v1/teams/147/roster?rosterType=40Man"))
                .andRespond(withSuccess("{\"roster\":[]}", MediaType.APPLICATION_JSON));

        mockMvc.perform(get("/api/v1/teams/147/roster?rosterType=40Man"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"roster\":[]}"));
        server.verify();
    }

    @Test
    void 시즌_스탯_조회를_중계한다() throws Exception {
        server.expect(requestTo(UPSTREAM + "/v1/stats?stats=season&group=hitting&season=2026"))
                .andRespond(withSuccess("{\"stats\":[]}", MediaType.APPLICATION_JSON));

        mockMvc.perform(get("/api/v1/stats?stats=season&group=hitting&season=2026"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"stats\":[]}"));
        server.verify();
    }

    @Test
    void 업스트림의_오류_상태코드를_그대로_전달한다() throws Exception {
        server.expect(requestTo(UPSTREAM + "/v1/teams/999/roster"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        mockMvc.perform(get("/api/v1/teams/999/roster"))
                .andExpect(status().isNotFound());
    }

    @Test
    void 업스트림_연결_실패는_502로_응답한다() throws Exception {
        server.expect(requestTo(UPSTREAM + "/v1/teams"))
                .andRespond(request -> { throw new java.net.ConnectException("refused"); });

        mockMvc.perform(get("/api/v1/teams"))
                .andExpect(status().isBadGateway());
    }

    //중계는 앱이 실제로 호출하는 고정 데이터 경로(teams, teams/{id}/roster, stats)만. 그 외는 업스트림 호출 없이 404
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "/api/v1/people/656941",
            "/api/v1/teams/143",
            "/api/v1/teams/143/coaches",
            "/api/v1/standings?leagueId=103",
            "/api/v1/stats/leaders",
            "/api/v1/venues/3289"
    })
    void 앱이_사용하지_않는_경로는_중계하지_않고_404(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isNotFound());
        //업스트림 기대 호출을 등록하지 않았으므로, 호출이 있었다면 MockRestServiceServer가 실패시킴
        server.verify();
    }
}
