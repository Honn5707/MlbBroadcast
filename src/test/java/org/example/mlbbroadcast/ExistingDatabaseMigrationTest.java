package org.example.mlbbroadcast;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

//Flyway 도입 전에 만들어진 운영 DB(V2까지 적용, 이력 테이블 없음)가 application-main.yml 설정으로 최신 스키마가 되는지
@Tag("db")
class ExistingDatabaseMigrationTest {
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    static {
        MYSQL.start();
    }

    final DriverManagerDataSource dataSource = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
    final JdbcTemplate jdbc = new JdbcTemplate(dataSource);

    @BeforeEach
    void existingDatabase() {
        Flyway.configure().dataSource(dataSource).cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(dataSource).target("2").load().migrate();
        jdbc.execute("DROP TABLE flyway_schema_history");
        //예전 ddl-auto=update가 만든 제약 (2026-12-30 main DB에서 확인). 테스트용 V1에는 없음
        jdbc.execute("ALTER TABLE coin_transaction ADD CONSTRAINT coin_transaction_chk_1 CHECK (point_reason IN ('SIGNUP_BONUS','CHARGE','BET_PLACED','BET_REWARD','BET_REFUND'))");
        jdbc.update("INSERT INTO coin_transaction (member_id, point_reason, amount, created_at, bet_id) VALUES (1, 'BET_PLACED', -100, '2026-09-20 17:00:00', 5)");
        jdbc.update("INSERT INTO matches (home_team_id, visit_team_id, match_status, scheduled_started_time, season_year, game_pk) VALUES (1, 2, 'FINAL', '2026-09-20 17:10:00', '2026', 777)");
        jdbc.update("INSERT INTO match_play_log (match_id, at_bat_index, inning, is_top_inning, batter_external_id, pitcher_external_id, result_description) VALUES (1, 0, 1, 1, 10, 20, '기존 설명')");
    }

    private Flyway mainProfileFlyway() throws IOException {
        PropertySource<?> main = new YamlPropertySourceLoader().load("main", new ClassPathResource("application-main.yml")).getFirst();
        return Flyway.configure().dataSource(dataSource)
                .baselineOnMigrate((Boolean) main.getProperty("spring.flyway.baseline-on-migrate"))
                .baselineVersion(String.valueOf(main.getProperty("spring.flyway.baseline-version")))
                .load();
    }

    private void assertLatestSchema() {
        assertThat(jdbc.queryForList("SELECT data_type FROM information_schema.columns WHERE table_schema = DATABASE() AND (table_name, column_name) IN (('match_play_log', 'result_description'), ('play_event', 'description'))", String.class))
                .containsExactly("text", "text");
        assertThat(jdbc.queryForList("SELECT CONCAT(index_name, ':', column_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'matches' AND index_name <> 'PRIMARY' ORDER BY index_name, seq_in_index", String.class))
                .containsExactly("uk_matches_game_pk_start:game_pk", "uk_matches_game_pk_start:scheduled_started_time");
        assertThat(jdbc.queryForObject("SELECT result_description FROM match_play_log", String.class)).isEqualTo("기존 설명");
        assertThat(jdbc.queryForObject("SELECT game_pk FROM matches", Integer.class)).isEqualTo(777);
        assertThat(jdbc.queryForObject("SELECT coin_reason FROM coin_transaction WHERE bet_id = 5", String.class)).isEqualTo("BET_PLACED");
        assertThat(jdbc.update("INSERT INTO coin_transaction (member_id, coin_reason, amount, created_at, mission_log_id) VALUES (1, 'MISSION_REWARD', 200, '2026-12-31 00:00:00', 1)")).isEqualTo(1);
    }

    @Test
    @DisplayName("기존 DB: V2를 시작점으로 기록하고 V3부터 적용한다. 데이터는 유지되고, 다시 실행하면 아무것도 하지 않는다")
    void upgradesExistingDatabase() throws IOException {
        mainProfileFlyway().migrate();

        List<String> versions = Arrays.stream(mainProfileFlyway().info().applied()).map(MigrationInfo::getVersion).map(Object::toString).toList();
        assertThat(versions).startsWith("2", "3", "4", "5", "6");
        assertLatestSchema();
        assertThat(mainProfileFlyway().migrate().migrationsExecuted).isZero();
    }

    @Test
    @DisplayName("이전 앱(ddl-auto=update)이 새 UNIQUE를 이미 만들어 둔 DB도 실패하지 않는다")
    void upgradesDatabaseTouchedByHibernate() throws IOException {
        jdbc.execute("ALTER TABLE matches ADD CONSTRAINT uk_matches_game_pk_start UNIQUE (game_pk, scheduled_started_time)");

        mainProfileFlyway().migrate();

        assertLatestSchema();
    }

    @Test
    @DisplayName("빈 DB: 시작점 설정이 있어도 V1부터 모두 적용한다")
    void emptyDatabase() throws IOException {
        Flyway.configure().dataSource(dataSource).cleanDisabled(false).load().clean();

        mainProfileFlyway().migrate();

        assertThat(Arrays.stream(mainProfileFlyway().info().applied()).map(info -> info.getVersion().toString())).startsWith("1", "2", "3", "4", "5", "6");
    }
}
