package com.statsapisim.web;

import com.statsapisim.game.ScenarioPlan;
import com.statsapisim.game.ScenarioPlan.FaultTarget;
import com.statsapisim.game.SimGame;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;

//SIM_SCENARIO=FAULT: 고장 구간에 경기 API 응답을 망가뜨림. 정상 응답 생성 코드는 그대로 두고 응답 단계에서만 처리
@Component
public class FaultFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(FaultFilter.class);

    //TIMEOUT: 연결을 잡아 두는 시간. 앱의 응답 제한보다 충분히 길게 (구간이 끝나도 이미 잡힌 요청에는 응답하지 않음)
    private final Duration hang;
    private final SimGame game;
    private final ScenarioPlan plan;
    private final JsonMapper mapper = JsonMapper.builder().build();

    @org.springframework.beans.factory.annotation.Autowired
    public FaultFilter(SimGame game, ScenarioPlan plan){
        this(game, plan, Duration.ofMinutes(30));
    }

    FaultFilter(SimGame game, ScenarioPlan plan, Duration hang){
        this.game = game;
        this.plan = plan;
        this.hang = hang;
    }

    private static FaultTarget targetOf(String uri){
        if(uri.endsWith("/feed/live")) return FaultTarget.LIVE;
        if(uri.endsWith("/playByPlay")) return FaultTarget.PLAY_BY_PLAY;
        return null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        FaultTarget target = targetOf(request.getRequestURI());
        Duration sinceStart = Duration.between(game.startTime(), game.clock().instant());
        if(target == null || !plan.isFaulty(target, sinceStart)){
            chain.doFilter(request, response);
            return;
        }
        log.info("오류 주입: type={}, target={}, 경기 시작 후 {}초", plan.faultType(), target, sinceStart.toSeconds());
        switch (plan.faultType()){
            case HTTP_5XX -> {
                response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
                response.setContentType("application/json");
                response.getOutputStream().write("{\"message\":\"simulated outage\"}".getBytes(StandardCharsets.UTF_8));
            }
            case TIMEOUT -> hang(response);
            case BROKEN_JSON -> {
                byte[] body = normalBody(request, response, chain);
                write(response, Arrays.copyOf(body, body.length / 2));
            }
            case MISSING_SCORE, MISSING_STATUS, MISSING_PLAYS -> {
                JsonNode root = mapper.readTree(normalBody(request, response, chain));
                remove(root);
                write(response, mapper.writeValueAsBytes(root));
            }
        }
    }

    private void remove(JsonNode root){
        switch (plan.faultType()){
            case MISSING_SCORE -> {
                for(String side : new String[]{"home", "away"}) ((ObjectNode) root.at("/liveData/linescore/teams/" + side)).remove("runs");
            }
            case MISSING_STATUS -> ((ObjectNode) root.get("gameData")).remove("status");
            case MISSING_PLAYS -> ((ObjectNode) root).remove("allPlays");
            default -> throw new IllegalStateException(plan.faultType().name());
        }
    }

    private void hang(HttpServletResponse response){
        try {
            Thread.sleep(hang);
        } catch (InterruptedException e){
            Thread.currentThread().interrupt();
        }
        response.setStatus(HttpServletResponse.SC_GATEWAY_TIMEOUT);
    }

    private static byte[] normalBody(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        ContentCachingResponseWrapper wrapper = new ContentCachingResponseWrapper(response);
        chain.doFilter(request, wrapper);
        return wrapper.getContentAsByteArray();
    }

    //길이는 실제로 보내는 본문 기준 (깨진 JSON은 전송 오류가 아니라 해석 오류로 도달해야 함)
    private static void write(HttpServletResponse response, byte[] body) throws IOException {
        response.setContentType("application/json");
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }
}
