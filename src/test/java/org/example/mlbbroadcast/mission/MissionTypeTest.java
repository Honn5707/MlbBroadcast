package org.example.mlbbroadcast.mission;

import com.mlbbroadcast.mission.MissionType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class MissionTypeTest {

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @DisplayName("타입별 period_key (주간은 ISO 주 기준 연도)")
    @CsvSource({
            "DAILY, 2026-12-31, 2026-12-31",
            "ACHIEVEMENT, 2026-12-31, ONCE",
            "WEEKLY, 2026-12-31, 2026-W53",
            "WEEKLY, 2027-01-01, 2026-W53",
            "WEEKLY, 2027-01-04, 2027-W01",
            "MONTHLY, 2026-12-31, 2026-12"
    })
    void periodKey(MissionType type, LocalDate date, String expected) {
        assertThat(type.periodKey(date)).isEqualTo(expected);
    }
}
