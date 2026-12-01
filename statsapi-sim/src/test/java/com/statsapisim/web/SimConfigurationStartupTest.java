package com.statsapisim.web;

import com.statsapisim.game.ForceResult;
import com.statsapisim.game.SimConfig;
import com.statsapisim.game.SimGame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

//SIM_* 환경변수 -> SimConfig. 잘못된 값이면 컨텍스트(서버) 시작 실패
class SimConfigurationStartupTest {

    final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(SimConfiguration.class);

    @Test
    void 값이_없으면_설계_5장_기본값으로_시작한다() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            SimConfig config = context.getBean(SimConfig.class);
            assertThat(config.startDelay()).isEqualTo(Duration.ofMinutes(5));
            assertThat(config.pitchesPerAtBat()).isEqualTo(4);
            assertThat(config.seed()).isEqualTo(42L);
            assertThat(context).hasSingleBean(SimGame.class);
        });
    }

    @Test
    void 설정값을_읽는다() {
        runner.withPropertyValues("SIM_START_DELAY_MIN=0", "SIM_PITCHES_PER_AT_BAT=3", "SIM_SEED=7", "SIM_FORCE_RESULT=NONE")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    SimConfig config = context.getBean(SimConfig.class);
                    assertThat(config.startDelay()).isZero();
                    assertThat(config.pitchesPerAtBat()).isEqualTo(3);
                    assertThat(config.seed()).isEqualTo(7L);
                    assertThat(config.forceResult()).isEqualTo(ForceResult.NONE);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SIM_OUT_RATE=0.5",              //확률 합 != 1
            "SIM_PITCHES_PER_AT_BAT=7",      //투구 수 범위 밖(1~6)
            "SIM_PITCHES_PER_AT_BAT=0",
            "SIM_PITCH_INTERVAL_SEC=0",      //투구 간격 0
            "SIM_START_DELAY_MIN=-1",        //음수 지연
            "SIM_MAX_INNINGS=8",             //최대 이닝 < 정규 이닝
            "SIM_SEED=abc",                  //정수가 아님
            "SIM_SCENARIO=UNKNOWN",          //허용되지 않은 값
            "SIM_FORCE_RESULT=AWAY"
    })
    void 잘못된_값이면_서버_시작을_거부한다(String property) {
        runner.withPropertyValues(property).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class);
        });
    }
}
