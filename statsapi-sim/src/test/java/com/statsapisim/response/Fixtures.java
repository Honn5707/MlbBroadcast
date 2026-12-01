package com.statsapisim.response;

import com.statsapisim.game.ForceResult;
import com.statsapisim.game.GameSimulatorAccess;
import com.statsapisim.game.Scenario;
import com.statsapisim.game.SimConfig;
import com.statsapisim.game.SimGame;
import com.statsapisim.game.SimulatedGame;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class Fixtures {

    static final JsonMapper MAPPER = JsonMapper.builder().build();
    static final Templates TEMPLATES = new Templates(MAPPER);
    static final Instant CREATED = Instant.parse("2026-12-01T00:00:00Z");
    static final Instant START = CREATED.plus(Duration.ofMinutes(5));

    static final class TestClock extends Clock {
        Instant now;
        TestClock(Instant now){ this.now = now; }
        @Override public ZoneId getZone(){ return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone){ return this; }
        @Override public Instant instant(){ return now; }
    }

    static SimConfig config(){
        return new SimConfig(Duration.ofMinutes(5), Duration.ofSeconds(2), 4, 0.80, 0.18, 0.02, 9, 13,
                SimConfig.DEFAULT_SEED, Scenario.NORMAL, ForceResult.RANDOM);
    }

    //스크립트 경기 (타석당 4구, 난수: 앞 3구 판정 -> 결과)
    //1회 초 3타석 아웃(난수 12개 모두 0.0 = 볼 3개 + 아웃) / 1회 말 선두 홈런(볼 3개 + 0.99) / 이후 전부 아웃
    //-> 9회 초 종료 시 홈 1:0 리드로 FINAL. 타석 3+4+42+3 = 52, 투구 52*4 = 208, 모든 투구 앞 3구는 볼
    static SimulatedGame homeRunGame(){
        List<Double> script = new ArrayList<>(Collections.nCopies(12, 0.0));
        script.addAll(List.of(0.0, 0.0, 0.0, 0.99));
        return GameSimulatorAccess.play(config(), script);
    }

    static GameResponses responses(TestClock clock, SimulatedGame game){
        Instant now = clock.now;
        clock.now = CREATED;
        SimGame simGame = new SimGame(config(), clock, game);
        clock.now = now;
        return new GameResponses(simGame, TEMPLATES, MAPPER);
    }

    static JsonNode tree(GameResponses responses, String json){
        return MAPPER.readTree(json);
    }

    static Instant pitch(long n){
        return START.plusSeconds(2 * n);
    }
}
