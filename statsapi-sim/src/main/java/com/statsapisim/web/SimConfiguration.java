package com.statsapisim.web;

import com.statsapisim.game.GameSimulator;
import com.statsapisim.game.ScenarioPlan;
import com.statsapisim.game.SimConfig;
import com.statsapisim.game.SimGame;
import com.statsapisim.game.SimulatedGame;
import com.statsapisim.response.GameResponses;
import com.statsapisim.response.Templates;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

//설계 5장 설정 변수(SIM_*)를 환경변수로 읽어 서버 시작 시 경기 1개를 생성
//잘못된 값이면 SimConfig 생성에서 예외 -> 빈 생성 실패 -> 서버 시작 거부
@Configuration
public class SimConfiguration {

    private static final Logger log = LoggerFactory.getLogger(SimConfiguration.class);

    static final List<String> KEYS = List.of(
            "SIM_START_DELAY_MIN", "SIM_PITCH_INTERVAL_SEC", "SIM_PITCHES_PER_AT_BAT",
            "SIM_OUT_RATE", "SIM_HIT_RATE", "SIM_HR_RATE",
            "SIM_MIN_INNINGS", "SIM_MAX_INNINGS", "SIM_SEED", "SIM_SCENARIO", "SIM_FORCE_RESULT");

    @Bean
    @ConditionalOnMissingBean
    Clock clock(){
        return Clock.systemUTC();
    }

    @Bean
    SimConfig simConfig(Environment environment){
        Map<String, String> values = new HashMap<>();
        for(String key : KEYS){
            String value = environment.getProperty(key);
            if(value != null) values.put(key, value);
        }
        try {
            return SimConfig.fromEnv(values);
        } catch (IllegalArgumentException e){
            throw new IllegalStateException("잘못된 SIM_* 설정으로 서버를 시작하지 않습니다: " + e.getMessage(), e);
        }
    }

    @Bean
    ScenarioPlan scenarioPlan(SimConfig config, Environment environment){
        Map<String, String> values = new HashMap<>();
        for(String key : ScenarioPlan.KEYS){
            String value = environment.getProperty(key);
            if(value != null) values.put(key, value);
        }
        try {
            ScenarioPlan plan = ScenarioPlan.fromEnv(config.scenario(), values);
            log.info("시나리오: {}", plan);
            return plan;
        } catch (IllegalArgumentException e){
            throw new IllegalStateException("잘못된 SIM_* 설정으로 서버를 시작하지 않습니다: " + e.getMessage(), e);
        }
    }

    @Bean
    SimGame simGame(SimConfig config, Clock clock, ScenarioPlan plan){
        SimGame game = new SimGame(config, clock, GameSimulator.simulate(config), plan);
        SimulatedGame simulated = game.game();
        log.info("가상 경기 생성: gamePk={}, 시작={}, 종료 예정={}, SIM_SEED={}, 사용 시드={}, SIM_FORCE_RESULT={}, 결과={}, 점수(홈:원정)={}:{}, 타석={}",
                GameResponses.GAME_PK, game.startTime(), game.endTime(), config.seed(), simulated.seed(), config.forceResult(),
                simulated.result(), simulated.finalScore().home(), simulated.finalScore().away(), simulated.atBats().size());
        return game;
    }

    @Bean
    GameResponses gameResponses(SimGame game){
        JsonMapper mapper = JsonMapper.builder().build();
        return new GameResponses(game, new Templates(mapper), mapper);
    }
}
