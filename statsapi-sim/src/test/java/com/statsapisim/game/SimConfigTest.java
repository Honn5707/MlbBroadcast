package com.statsapisim.game;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SimConfigTest {

    @Test
    void 환경변수가_없으면_설계_5장_기본값() {
        SimConfig config = SimConfig.defaults();

        assertThat(config.startDelay()).isEqualTo(Duration.ofMinutes(5));
        assertThat(config.pitchInterval()).isEqualTo(Duration.ofSeconds(2));
        assertThat(config.pitchesPerAtBat()).isEqualTo(4);
        assertThat(config.outRate()).isEqualTo(0.80);
        assertThat(config.hitRate()).isEqualTo(0.18);
        assertThat(config.hrRate()).isEqualTo(0.02);
        assertThat(config.minInnings()).isEqualTo(9);
        assertThat(config.maxInnings()).isEqualTo(13);
        assertThat(config.seed()).isEqualTo(42L);
        assertThat(config.scenario()).isEqualTo(Scenario.NORMAL);
        assertThat(config.forceResult()).isEqualTo(ForceResult.RANDOM);
    }

    @Test
    void 환경변수로_덮어쓴다() {
        SimConfig config = SimConfig.fromEnv(Map.of(
                "SIM_START_DELAY_MIN", "0",
                "SIM_PITCH_INTERVAL_SEC", "1",
                "SIM_PITCHES_PER_AT_BAT", "3",
                "SIM_OUT_RATE", "0.7", "SIM_HIT_RATE", "0.2", "SIM_HR_RATE", "0.1",
                "SIM_SEED", "7",
                "SIM_FORCE_RESULT", "NONE"));

        assertThat(config.startDelay()).isZero();
        assertThat(config.pitchInterval()).isEqualTo(Duration.ofSeconds(1));
        assertThat(config.pitchesPerAtBat()).isEqualTo(3);
        assertThat(config.seed()).isEqualTo(7L);
        assertThat(config.forceResult()).isEqualTo(ForceResult.NONE);
    }

    @Test
    void 확률_합이_1이_아니면_거부() {
        assertThatThrownBy(() -> SimConfig.fromEnv(Map.of("SIM_OUT_RATE", "0.5")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 아웃_확률이_0이면_경기가_끝나지_않으므로_거부() {
        assertThatThrownBy(() -> SimConfig.fromEnv(Map.of("SIM_OUT_RATE", "0", "SIM_HIT_RATE", "0.98")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
