package org.example.mlbbroadcast.match;

import com.mlbbroadcast.configuration.DefaultProperties;
import com.mlbbroadcast.external.mlbStatus.MlbApiClient;
import com.mlbbroadcast.match.enums.MatchStatus;
import com.mlbbroadcast.match.service.MatchStatusService;
import com.mlbbroadcast.match.service.PlayerIdRemapService;
import com.mlbbroadcast.match.service.SaveMatchService;
import com.mlbbroadcast.player.PlayerService;
import com.mlbbroadcast.player.SeasonStatService;
import com.mlbbroadcast.team.TeamService;
import com.mlbbroadcast.util.RedisUtilities;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 매치 시스템 DB 통합 테스트: 실제 MLB 응답(JSON) -> MlbApiClient -> 서비스 -> MySQL에 정말 저장되는지
 *
 * - DB: Testcontainers MySQL 8.4 + Flyway 스키마 (ddl-auto=validate). 베팅 DB 테스트와 같은 방식
 * - 입력: statsapi-sim의 녹화본(2026-09-20 PHI 7:2 NYM)과 실제 API 응답
 * - 검증: 서비스가 커밋한 뒤 JdbcTemplate(별도 커넥션, SQL)로 조회. JPA 1차 캐시 값이 아니라 저장된 값을 확인
 * - 기대값: 입력 JSON에서 직접 셈 (타석 79, 이벤트 379 = 투구 326 + action 51 + pickoff 2)
 */
@Tag("db")
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "default-properties.mlb-api-url=http://mlb.test/api"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = MatchDatabaseIntegrationTest.Config.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MatchDatabaseIntegrationTest {

    static final Path RECORDED = Path.of("statsapi-sim/src/main/resources/recorded"), EVIDENCE = Path.of("statsapi-sim/docs/evidence");
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final int GAME_PK = 823570;
    static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 20, 20, 30);

    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    static {
        MYSQL.start();
    }

    //경로별 응답을 지정하는 가짜 MLB 서버. HTTP 전송만 대신하고 JSON 해석은 실제 RestClient 변환기가 수행
    static final Map<String, String> RESPONSES = new ConcurrentHashMap<>();

    @Configuration
    @AutoConfigurationPackage(basePackages = "com.mlbbroadcast")
    @EnableTransactionManagement
    @EnableConfigurationProperties
    @Import({DefaultProperties.class, SaveMatchService.class, MatchStatusService.class, PlayerIdRemapService.class,
            TeamService.class, PlayerService.class, SeasonStatService.class})
    static class Config {
        @Bean MutableClock clock() { return new MutableClock(Instant.parse("2026-09-20T20:30:00Z")); }
        @Bean RedisUtilities redisUtilities() { return mock(RedisUtilities.class); }
        @Bean TransactionTemplate transactionTemplate(PlatformTransactionManager tm) { return new TransactionTemplate(tm); }
        @Bean MlbApiClient mlbApiClient(DefaultProperties properties) {
            return new MlbApiClient(RestClient.builder().requestInterceptor((request, body, execution) -> respond(request.getURI().toString())), properties);
        }
        private static ClientHttpResponse respond(String uri) {
            String body = RESPONSES.entrySet().stream().filter(e -> uri.contains(e.getKey())).map(Map.Entry::getValue).findFirst()
                    .orElseThrow(() -> new IllegalStateException("준비되지 않은 응답: " + uri));
            MockClientHttpResponse response = new MockClientHttpResponse(body.getBytes(StandardCharsets.UTF_8), 200);
            response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
            return response;
        }
    }

    @Autowired SaveMatchService saveMatchService;
    @Autowired MatchStatusService matchStatusService;
    @Autowired PlayerIdRemapService remapService;
    @Autowired TeamService teamService;
    @Autowired PlayerService playerService;
    @Autowired SeasonStatService seasonStatService;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        for (String table : List.of("play_event", "match_play_log", "line_up", "matches", "player_hitter_record", "player_pitcher_record", "player_master", "team_master"))
            jdbc.update("DELETE FROM " + table);
        RESPONSES.clear();
    }

    // ---------- 일정 ----------

    @Test
    @DisplayName("일정: 15경기가 상대 팀, 시작 시각(UTC), 시즌, 상태와 함께 저장되고, 다시 동기화해도 늘지 않는다")
    void schedule() throws IOException {
        syncTeams();
        RESPONSES.put("/v1/schedule", read(RECORDED, "schedule.json"));

        saveMatchService.saveScheduledMatches(LocalDate.of(2026, 9, 20));
        saveMatchService.saveScheduledMatches(LocalDate.of(2026, 9, 20));

        assertThat(count("matches")).isEqualTo(15);
        JsonNode games = JSON.readTree(read(RECORDED, "schedule.json")).at("/dates/0/games");
        for (JsonNode game : games) {
            Map<String, Object> row = jdbc.queryForMap("""
                    SELECT h.external_id home, v.external_id visit, m.match_status, m.season_year,
                           DATE_FORMAT(m.scheduled_started_time, '%Y-%m-%dT%H:%i:%sZ') start_at, m.home_team_score, m.ended_time
                    FROM matches m JOIN team_master h ON h.id = m.home_team_id JOIN team_master v ON v.id = m.visit_team_id
                    WHERE m.game_pk = ?""", game.get("gamePk").asInt());
            assertThat(row).as("gamePk " + game.get("gamePk"))
                    .containsEntry("home", game.at("/teams/home/team/id").asInt())
                    .containsEntry("visit", game.at("/teams/away/team/id").asInt())
                    .containsEntry("start_at", game.get("gameDate").asString())
                    .containsEntry("match_status", "SCHEDULED")
                    .containsEntry("season_year", "2026")
                    .containsEntry("home_team_score", null)
                    .containsEntry("ended_time", null);
        }
    }

    // ---------- 타석 / 투구 ----------

    @Test
    @DisplayName("타석: 79타석과 이벤트 379개의 모든 저장 컬럼이 원본 JSON과 같다")
    void atBatsMatchSource() throws IOException {
        long matchId = match();
        int batter = 656941; //Schwarber만 마스터에 등록 -> 나머지 선수는 내부 id가 null이어야 함
        long batterId = player(batter);
        RESPONSES.put("/playByPlay", read(RECORDED, "playByPlay.json"));

        saveMatchService.saveAtBat(matchId, GAME_PK);

        JsonNode plays = JSON.readTree(read(RECORDED, "playByPlay.json")).get("allPlays");
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT *, is_top_inning + 0 top FROM match_play_log WHERE match_id = ? ORDER BY at_bat_index", matchId);
        assertThat(rows).hasSize(79);
        assertThat(count("play_event")).isEqualTo(379);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM play_event WHERE pitch_index IS NOT NULL", Integer.class)).isEqualTo(326);

        for (int i = 0; i < 79; i++) {
            JsonNode play = plays.get(i);
            Map<String, Object> row = rows.get(i);
            String at = "atBatIndex " + i;
            int batterExternal = play.at("/matchup/batter/id").asInt();
            assertThat(row).as(at).containsEntry("at_bat_index", i)
                    .containsEntry("inning", play.at("/about/inning").asInt())
                    .containsEntry("batter_external_id", batterExternal)
                    .containsEntry("pitcher_external_id", play.at("/matchup/pitcher/id").asInt())
                    .containsEntry("batter_id", batterExternal == batter ? batterId : null)
                    .containsEntry("pitcher_id", null)
                    .containsEntry("result_description", play.at("/result/description").asString());
            assertThat(((Number) row.get("top")).intValue() == 1).as(at).isEqualTo(play.at("/about/isTopInning").asBoolean());

            List<Map<String, Object>> events = jdbc.queryForList("SELECT * FROM play_event WHERE match_play_log_id = ? ORDER BY id", row.get("id"));
            assertThat(events).as(at).hasSize(play.get("playEvents").size());
            for (int e = 0; e < events.size(); e++) {
                JsonNode source = play.get("playEvents").get(e);
                boolean pitch = "pitch".equals(source.get("type").asString());
                assertThat(events.get(e)).as(at + " event " + e)
                        .containsEntry("description", text(source.at("/details/description")))
                        .containsEntry("event", text(source.at("/details/event")))
                        .containsEntry("pitch_index", pitch ? source.get("pitchNumber").asInt() : null)
                        .containsEntry("start_speed", pitch ? source.at("/pitchData/startSpeed").asDouble() : null)
                        .containsEntry("end_speed", pitch ? source.at("/pitchData/endSpeed").asDouble() : null)
                        .containsEntry("pitch_type_descriptio", pitch ? text(source.at("/details/type/description")) : null);
            }
        }
    }

    @Test
    @DisplayName("타석: 진행 중 타석은 저장하지 않고, 폴링을 반복하면 늘어난 만큼만 저장된다 (중복 없음)")
    void incrementalSave() throws IOException {
        long matchId = match();
        ObjectNode source = (ObjectNode) JSON.readTree(read(RECORDED, "playByPlay.json"));

        //30타석까지 공개, 30번째(index 29)는 진행 중
        ObjectNode partial = firstPlays(source, 30);
        ((ObjectNode) partial.at("/allPlays/29/about")).put("isComplete", false);
        RESPONSES.put("/playByPlay", partial.toString());
        saveMatchService.saveAtBat(matchId, GAME_PK);
        assertThat(indexes(matchId)).hasSize(29).endsWith(28);

        RESPONSES.put("/playByPlay", firstPlays(source, 30).toString());
        saveMatchService.saveAtBat(matchId, GAME_PK);
        saveMatchService.saveAtBat(matchId, GAME_PK);
        assertThat(indexes(matchId)).hasSize(30).endsWith(29);

        RESPONSES.put("/playByPlay", source.toString());
        saveMatchService.saveAtBat(matchId, GAME_PK);
        assertThat(indexes(matchId)).hasSize(79).doesNotHaveDuplicates();
        assertThat(count("play_event")).isEqualTo(379);
    }

    @Test
    @DisplayName("완전성 검사 쿼리: 전부 저장되면 문제 없음, 한 타석이라도 지워지면 잡아내고, 다시 저장하면 채워진다")
    void completenessQueryAgainstRealRows() throws IOException {
        long matchId = match();
        RESPONSES.put("/playByPlay", read(RECORDED, "playByPlay.json"));
        assertThat(saveMatchService.findAtBatProblems(matchId, GAME_PK, 2, 7)).isNotEmpty(); //0행

        saveMatchService.saveAtBat(matchId, GAME_PK);
        assertThat(saveMatchService.findAtBatProblems(matchId, GAME_PK, 2, 7)).isEmpty();

        jdbc.update("DELETE FROM match_play_log WHERE match_id = ? AND at_bat_index = 40", matchId);
        assertThat(saveMatchService.findAtBatProblems(matchId, GAME_PK, 2, 7)).hasSize(1);

        saveMatchService.saveAtBat(matchId, GAME_PK);
        assertThat(saveMatchService.findAtBatProblems(matchId, GAME_PK, 2, 7)).isEmpty();
    }

    @Test
    @DisplayName("원자성: 투구 저장이 실패하면 함께 저장하던 타석도 남지 않는다 (투구 없는 타석 방지)")
    void rollbackTogether() throws IOException {
        long matchId = match();
        RESPONSES.put("/playByPlay", read(RECORDED, "playByPlay.json"));
        jdbc.execute("ALTER TABLE play_event ADD CONSTRAINT ck_test_fail CHECK (start_speed IS NULL OR start_speed < 0)");
        try {
            assertThatThrownBy(() -> saveMatchService.saveAtBat(matchId, GAME_PK)).isInstanceOf(RuntimeException.class);
        } finally {
            jdbc.execute("ALTER TABLE play_event DROP CHECK ck_test_fail");
        }
        assertThat(count("match_play_log")).isZero();
        assertThat(count("play_event")).isZero();

        assertThat(saveMatchService.countSavedAtBats(matchId)).isZero();

        saveMatchService.saveAtBat(matchId, GAME_PK); //원인이 사라지면 다음 시도에서 모두 저장
        assertThat(saveMatchService.countSavedAtBats(matchId)).isEqualTo(79);
        assertThat(count("match_play_log")).isEqualTo(79);
    }

    @Test
    @DisplayName("실제 경기(gamePk 824769)의 406자 타석 설명도 잘리지 않고 저장된다")
    void longDescription() throws IOException {
        String description = "Astros challenged (home-plate collision), call on the field was upheld: Astros challenged (tag play), "
                + "call on the field was upheld: Cam Smith singles on a sharp line drive to left fielder Jarren Duran. Braden Shewmake scores. "
                + "Jose Altuve scores. Brice Matthews out at home on the throw, left fielder Jarren Duran to second baseman Marcelo Mayer "
                + "to first baseman Willson Contreras to catcher Carlos Narváez.";
        long matchId = match();
        ObjectNode source = (ObjectNode) JSON.readTree(read(RECORDED, "playByPlay.json"));
        ((ObjectNode) source.at("/allPlays/40/result")).put("description", description);
        RESPONSES.put("/playByPlay", source.toString());

        saveMatchService.saveAtBat(matchId, GAME_PK);

        assertThat(jdbc.queryForObject("SELECT result_description FROM match_play_log WHERE match_id = ? AND at_bat_index = 40", String.class, matchId)).isEqualTo(description);
        assertThat(count("match_play_log")).isEqualTo(79);
    }

    // ---------- 라인업 / 선수 재매핑 ----------

    @Test
    @DisplayName("라인업: 양 팀 9명이 타순대로 저장되고, 모르는 선수는 나중에 등록되면 내부 id가 채워진다")
    void lineUpAndRemap() throws IOException {
        long matchId = match();
        long lindor = player(596019);
        RESPONSES.put("/boxscore", read(RECORDED, "boxscore.json"));
        RESPONSES.put("/playByPlay", read(RECORDED, "playByPlay.json"));

        saveMatchService.saveBattingOrderLineUp(matchId);
        saveMatchService.saveAtBat(matchId, GAME_PK);

        String order = "SELECT external_id FROM line_up l JOIN matches m ON m.id = l.match_id WHERE l.match_id = ? AND l.team_id = %s ORDER BY batting_order";
        assertThat(jdbc.queryForList(order.formatted("m.home_team_id"), Integer.class, matchId))
                .containsExactly(596019, 665742, 666182, 668901, 701807, 543760, 682626, 805999, 666624);
        assertThat(jdbc.queryForList(order.formatted("m.visit_team_id"), Integer.class, matchId))
                .containsExactly(656941, 607208, 656537, 650333, 664761, 681082, 669016, 592663, 702222);
        assertThat(jdbc.queryForList("SELECT external_id FROM line_up WHERE player_id = ?", Integer.class, lindor)).containsExactly(596019);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM line_up WHERE player_id IS NULL", Integer.class)).isEqualTo(17);

        long soto = player(665742);   //타자
        long sanchez = player(650911); //원정 선발 투수
        remapService.remapNullPlayerIds();

        assertThat(jdbc.queryForList("SELECT external_id FROM line_up WHERE player_id = ?", Integer.class, soto)).containsExactly(665742);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM match_play_log WHERE batter_external_id = 665742 AND NOT (batter_id <=> ?)", Integer.class, soto)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM match_play_log WHERE pitcher_external_id = 650911 AND NOT (pitcher_id <=> ?)", Integer.class, sanchez)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM match_play_log WHERE pitcher_id = ?", Integer.class, sanchez)).isPositive();
    }

    // ---------- 경기 상태 ----------

    @Test
    @DisplayName("경기 종료: 점수, 승리 팀, 시작/종료 시각이 저장되고, 이후 요청은 값을 바꾸지 못한다")
    void finalResult() {
        long matchId = match();
        matchStatusService.changeStatus(matchId, MatchStatus.LIVE, NOW.minusHours(3));
        matchStatusService.finalizeMatch(matchId, 2, 7, NOW);

        Map<String, Object> saved = matchRow(matchId);
        assertThat(saved).containsEntry("match_status", "FINAL").containsEntry("home_team_score", 2).containsEntry("visit_team_score", 7)
                .containsEntry("win_side", "VISIT").containsEntry("real_start", "2026-09-20 17:30:00").containsEntry("ended", "2026-09-20 20:30:00");

        matchStatusService.finalizeMatch(matchId, 9, 0, NOW.plusHours(1));
        matchStatusService.changeStatus(matchId, MatchStatus.CANCELED, NOW.plusHours(1));
        assertThat(matchRow(matchId)).isEqualTo(saved);
    }

    @Test
    @DisplayName("경기 중 취소: 취소 시각이 저장되고 점수와 승리 팀은 비어 있다")
    void canceledWhileLive() {
        long matchId = match();
        matchStatusService.changeStatus(matchId, MatchStatus.LIVE, NOW.minusHours(1));
        matchStatusService.changeStatus(matchId, MatchStatus.CANCELED, NOW);

        assertThat(matchRow(matchId)).containsEntry("match_status", "CANCELED").containsEntry("ended", "2026-09-20 20:30:00")
                .containsEntry("home_team_score", null).containsEntry("visit_team_score", null).containsEntry("win_side", null);
    }

    // ---------- 팀 / 선수 / 시즌 기록 ----------

    @Test
    @DisplayName("팀·선수 동기화: 30팀과 PHI 로스터 36명이 저장되고, 반복해도 늘지 않으며, 사라진 팀은 비활성화된다")
    void teamsAndPlayers() throws IOException {
        syncTeams();
        syncTeams();
        assertThat(count("team_master")).isEqualTo(30);
        assertThat(jdbc.queryForMap("SELECT full_name, short_name, division, is_active + 0 active FROM team_master WHERE external_id = 143"))
                .containsEntry("full_name", "Philadelphia Phillies").containsEntry("division", "NL_EAST").extractingByKey("active").asString().isEqualTo("1");

        jdbc.update("UPDATE team_master SET is_active = 0 WHERE external_id <> 143"); //PHI 로스터만 조회
        RESPONSES.put("/teams/143/roster", read(EVIDENCE, "roster-143-playerData.json"));
        playerService.updatePlayerMaster();
        playerService.updatePlayerMaster();
        assertThat(count("player_master")).isEqualTo(36);
        assertThat(jdbc.queryForMap("SELECT p.name, p.position, p.jersey_number, t.external_id team FROM player_master p JOIN team_master t ON t.id = p.team_id WHERE p.external_id = 605400"))
                .containsEntry("name", "Aaron Nola").containsEntry("position", "1").containsEntry("jersey_number", 27).containsEntry("team", 143);

        ObjectNode teams = (ObjectNode) JSON.readTree(read(EVIDENCE, "teams-teamData.json"));
        ArrayNode remaining = JSON.createArrayNode();
        for (JsonNode team : teams.get("teams")) if (team.get("id").asInt() != 143) remaining.add(team);
        teams.set("teams", remaining);
        RESPONSES.put("/v1/teams?", teams.toString());
        teamService.updateTeamMaster();
        assertThat(jdbc.queryForList("SELECT external_id FROM team_master WHERE is_active = 0", Integer.class)).containsExactly(143);
        assertThat(count("team_master")).isEqualTo(30);
    }

    @Test
    @DisplayName("시즌 기록: 선수마다 한 행이 저장되고, 다시 받으면 새 값으로 덮어쓴다")
    void seasonStats() throws IOException {
        JsonNode source = JSON.readTree(read(EVIDENCE, "stats-hitting-2026-seasonStats.json"));
        RESPONSES.put("group=hitting", source.toString());
        RESPONSES.put("group=pitching", "{\"stats\":[]}");
        seasonStatService.updateSeasonStats(2026);
        assertThat(count("player_hitter_record")).isEqualTo(50);
        assertThat(jdbc.queryForMap("SELECT * FROM player_hitter_record WHERE player_external_id = 682989"))
                .containsEntry("player_avg", 1.0).containsEntry("player_ops", 2.0).containsEntry("team_external_id", 144).containsEntry("season_year", "2026");

        ((ObjectNode) source.at("/stats/0/splits/0/stat")).put("avg", ".285").put("ops", "-.--");
        RESPONSES.put("group=hitting", source.toString());
        seasonStatService.updateSeasonStats(2026);
        assertThat(count("player_hitter_record")).isEqualTo(50);
        assertThat(jdbc.queryForMap("SELECT * FROM player_hitter_record WHERE player_external_id = 682989"))
                .containsEntry("player_avg", 0.285).containsEntry("player_ops", null);
    }

    // ---------- 도우미 ----------

    private void syncTeams() throws IOException {
        RESPONSES.put("/v1/teams?", read(EVIDENCE, "teams-teamData.json"));
        teamService.updateTeamMaster();
    }

    private long match() {
        jdbc.update("INSERT INTO matches (home_team_id, visit_team_id, match_status, scheduled_started_time, season_year, game_pk) VALUES (30, 11, 'SCHEDULED', '2026-09-20 17:10:00', '2026', ?)", GAME_PK);
        return jdbc.queryForObject("SELECT id FROM matches WHERE game_pk = ?", Long.class, GAME_PK);
    }

    private long player(int externalId) {
        jdbc.update("INSERT INTO player_master (external_id, team_id, name, position) VALUES (?, 1, 'p', '1')", externalId);
        return jdbc.queryForObject("SELECT id FROM player_master WHERE external_id = ?", Long.class, externalId);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private List<Integer> indexes(long matchId) {
        return jdbc.queryForList("SELECT at_bat_index FROM match_play_log WHERE match_id = ? ORDER BY at_bat_index", Integer.class, matchId);
    }

    private Map<String, Object> matchRow(long matchId) {
        return jdbc.queryForMap("SELECT match_status, home_team_score, visit_team_score, win_side, DATE_FORMAT(real_started_time, '%Y-%m-%d %H:%i:%s') real_start, DATE_FORMAT(ended_time, '%Y-%m-%d %H:%i:%s') ended FROM matches WHERE id = ?", matchId);
    }

    private static ObjectNode firstPlays(ObjectNode source, int size) {
        ObjectNode copy = source.deepCopy();
        ArrayNode plays = JSON.createArrayNode();
        for (int i = 0; i < size; i++) plays.add(copy.get("allPlays").get(i));
        copy.set("allPlays", plays);
        return copy;
    }

    private static String text(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? null : node.asString();
    }

    private static String read(Path dir, String file) throws IOException {
        return Files.readString(dir.resolve(file));
    }
}
