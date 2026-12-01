package org.example.mlbbroadcast.match;

import com.mlbbroadcast.configuration.DefaultProperties;
import com.mlbbroadcast.external.mlbStatus.MlbApiClient;
import com.mlbbroadcast.external.mlbStatus.dto.allPlays.AllPlays;
import com.mlbbroadcast.external.mlbStatus.dto.allPlays.AllPlaysResponse;
import com.mlbbroadcast.external.mlbStatus.dto.batterOrderLineUp.LineUpResponse;
import com.mlbbroadcast.external.mlbStatus.dto.currentPlays.CurrentPlay;
import com.mlbbroadcast.external.mlbStatus.dto.currentPlays.CurrentPlayResponse;
import com.mlbbroadcast.external.mlbStatus.dto.defenseLocation.Defense;
import com.mlbbroadcast.external.mlbStatus.dto.defenseLocation.DefenseLocationResponse;
import com.mlbbroadcast.external.mlbStatus.dto.gameStatus.GameStatusResponse;
import com.mlbbroadcast.external.mlbStatus.dto.scheduled.GamesItem;
import com.mlbbroadcast.external.mlbStatus.dto.scheduled.ScheduledListResponse;
import com.mlbbroadcast.match.enums.MatchStatus;
import com.mlbbroadcast.match.service.MlbGameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

//계약 테스트: statsapi-sim이 출력한 대표 응답(statsapi-sim/samples/)을 앱의 실제 응답 클래스로 역직렬화
//(실제 MlbApiClient + RestClient 메시지 변환기 경로). 앱이 쓰는 핵심 필드의 null 여부와 값 범위를 검증
//샘플 재생성: (statsapi-sim 디렉토리에서) ./gradlew exportSamples
class SimContractTest {

    static final Path SAMPLES = Path.of("statsapi-sim/samples");
    static final String BASE_URL = "https://statsapi-sim.test/api";
    static final int GAME_PK = 990001;
    static final int AWAY_TEAM = 143, HOME_TEAM = 121;

    @BeforeAll
    static void samplesExist(){
        assertThat(SAMPLES.resolve("manifest.json"))
                .as("샘플이 없습니다. statsapi-sim 디렉토리에서 ./gradlew exportSamples 를 실행하세요").exists();
    }

    static Stream<String> points() throws IOException {
        try(Stream<Path> dirs = Files.list(SAMPLES)){
            return dirs.filter(Files::isDirectory).map(p -> p.getFileName().toString()).sorted().toList().stream();
        }
    }

    //설계 4장 상태 규칙: 시작 전 SCHEDULED, 시작 정각 ~ 마지막 투구 직전 LIVE, 마지막 투구 정각 이후 FINAL
    static MatchStatus expectedStatus(String point){
        if(point.contains("before-start")) return MatchStatus.SCHEDULED;
        if(point.contains("final")) return MatchStatus.FINAL;
        return MatchStatus.LIVE;
    }

    @Test
    void 대표_시점이_모두_있다() throws IOException {
        List<String> points = points().toList();
        assertThat(points).anyMatch(p -> expectedStatus(p) == MatchStatus.SCHEDULED);
        assertThat(points.stream().filter(p -> expectedStatus(p) == MatchStatus.LIVE)).hasSizeGreaterThanOrEqualTo(3);
        assertThat(points).anyMatch(p -> expectedStatus(p) == MatchStatus.FINAL);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("points")
    void 일정_응답(String point) throws IOException {
        ScheduledListResponse response = call(point, "schedule.json", "/v1/schedule", c -> c.getListOfSchedule(LocalDate.parse("2026-12-01")));

        assertThat(response.dates()).hasSize(1);
        assertThat(response.dates().getFirst().games()).hasSize(1);
        GamesItem game = response.dates().getFirst().games().getFirst();
        assertThat(game.gamePk()).isEqualTo(GAME_PK);
        assertThat(Instant.parse(game.gameDate())).isNotNull();
        assertThat(game.officialDate()).isEqualTo(response.dates().getFirst().date());
        assertThat(game.season()).matches("\\d{4}");
        assertThat(game.teams().away().team().id()).isEqualTo(AWAY_TEAM);
        assertThat(game.teams().home().team().id()).isEqualTo(HOME_TEAM);
        String expected = switch (expectedStatus(point)){
            case SCHEDULED -> "Preview";
            case LIVE -> "Live";
            default -> "Final";
        };
        assertThat(game.status().abstractGameState()).isEqualTo(expected);

        ScheduledListResponse other = call(point, "schedule-other-date.json", "/v1/schedule", c -> c.getListOfSchedule(LocalDate.parse("2026-12-02")));
        assertThat(other.dates()).isEmpty();
        assertThat(other.totalGames()).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("points")
    void 경기_상태_응답(String point) throws IOException {
        GameStatusResponse response = call(point, "live.json", "/v1.1/game/" + GAME_PK + "/feed/live", c -> c.getGameStatus(GAME_PK));
        MlbGameState state = MlbGameState.from(response);

        assertThat(state).isNotNull();
        assertThat(state.status()).isEqualTo(expectedStatus(point));
        if(expectedStatus(point) != MatchStatus.SCHEDULED){
            assertThat(state.homeRuns()).isNotNull().isGreaterThanOrEqualTo(0);
            assertThat(state.awayRuns()).isNotNull().isGreaterThanOrEqualTo(0);
        }
        if(expectedStatus(point) == MatchStatus.FINAL) assertThat(state.hasScore()).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("points")
    void 라인업_응답(String point) throws IOException {
        LineUpResponse response = call(point, "boxscore.json", "/v1/game/" + GAME_PK + "/boxscore", c -> c.getLineUp(GAME_PK));

        List<Integer> home = response.teams().home().battingOrder();
        List<Integer> away = response.teams().away().battingOrder();
        assertThat(home).hasSize(9).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(away).hasSize(9).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(home).doesNotContainAnyElementsOf(away);
        assertThat(response.teams().home().pitchers()).isNotEmpty().doesNotContainAnyElementsOf(home);
        assertThat(response.teams().away().pitchers()).isNotEmpty().doesNotContainAnyElementsOf(away);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("points")
    void 수비_위치_응답(String point) throws IOException {
        DefenseLocationResponse response = call(point, "linescore.json", "/v1/game/" + GAME_PK + "/linescore", c -> c.getDefenseLineUp(GAME_PK));
        LineUpResponse lineUp = call(point, "boxscore.json", "/v1/game/" + GAME_PK + "/boxscore", c -> c.getLineUp(GAME_PK));

        Defense d = response.defense();
        assertThat(d).isNotNull();
        List<Integer> ids = new ArrayList<>();
        for(Object position : List.of(d.catcher(), d.first(), d.second(), d.third(), d.shortstop(), d.left(), d.center(), d.right())) assertThat(position).isNotNull();
        ids.addAll(List.of(d.catcher().id(), d.first().id(), d.second().id(), d.third().id(), d.shortstop().id(), d.left().id(), d.center().id(), d.right().id()));
        assertThat(ids).doesNotContainNull().doesNotHaveDuplicates();
        //수비 8명은 한 팀의 타순 안에 있어야 함 (DH 1명 제외)
        Set<Integer> home = new HashSet<>(lineUp.teams().home().battingOrder());
        Set<Integer> away = new HashSet<>(lineUp.teams().away().battingOrder());
        assertThat(home.containsAll(ids) || away.containsAll(ids)).as("수비 8명 소속 " + ids).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("points")
    void 현재_타석_응답(String point) throws IOException {
        CurrentPlayResponse response = call(point, "playByPlay.json", "/v1/game/" + GAME_PK + "/playByPlay", c -> c.getCurrentPlay(GAME_PK));
        CurrentPlay play = response.currentPlay();
        if(expectedStatus(point) == MatchStatus.SCHEDULED){
            assertThat(play).isNull();
            return;
        }
        assertThat(play).isNotNull();
        assertThat(play.atBatIndex()).isNotNull().isGreaterThanOrEqualTo(0);
        assertThat(play.count().balls()).isBetween(0, 3);
        assertThat(play.count().strikes()).isBetween(0, 2);
        assertThat(play.count().outs()).isBetween(0, 3);
        assertThat(play.matchup().batter().id()).isNotNull();
        assertThat(play.matchup().pitcher().id()).isNotNull().isNotEqualTo(play.matchup().batter().id());
        assertThat(play.playEvents()).isNotNull().hasSizeLessThanOrEqualTo(6);
        for(int i = 0; i < play.playEvents().size(); i++){
            var event = play.playEvents().get(i);
            assertThat(event.type()).isEqualTo("pitch");
            assertThat(event.index()).isEqualTo(i);
            assertThat(event.details()).isNotNull();
            assertThat(event.count().balls()).isBetween(0, 3);
            assertThat(event.count().strikes()).isBetween(0, 2);
            assertThat(event.pitchData().startSpeed()).isNotNull();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("points")
    void 전체_타석_응답(String point) throws IOException {
        AllPlaysResponse response = call(point, "playByPlay.json", "/v1/game/" + GAME_PK + "/playByPlay", c -> c.getAllPlays(GAME_PK));
        List<AllPlays> plays = response.allPlays();
        MatchStatus status = expectedStatus(point);
        if(status == MatchStatus.SCHEDULED){
            assertThat(plays).isEmpty();
            return;
        }
        assertThat(plays).isNotEmpty();
        for(int i = 0; i < plays.size(); i++){
            AllPlays play = plays.get(i);
            boolean last = i == plays.size() - 1;
            assertThat(play.atBatIndex()).isEqualTo(i);
            assertThat(play.about().atBatIndex()).isEqualTo(i);
            assertThat(play.about().inning()).isBetween(1, 13);
            assertThat(play.about().isTopInning()).isNotNull();
            assertThat(play.about().isComplete()).isNotNull();
            //진행 중 타석은 LIVE의 마지막 타석만
            if(!last || status == MatchStatus.FINAL) assertThat(play.about().isComplete()).as("index " + i).isTrue();
            assertThat(play.matchup().batter().id()).isNotNull();
            assertThat(play.matchup().pitcher().id()).isNotNull();
            assertThat(play.playEvents()).hasSizeLessThanOrEqualTo(6);
            if(play.about().isComplete()){
                assertThat(play.result().event()).isIn("Groundout", "Single", "Home Run");
                assertThat(play.result().description()).isNotBlank();
                assertThat(play.playEvents()).isNotEmpty();
                assertThat(play.playEvents().getLast().details().isInPlay()).isTrue();
            }
            for(int p = 0; p < play.playEvents().size(); p++){
                var event = play.playEvents().get(p);
                assertThat(event.type()).isEqualTo("pitch");
                assertThat(event.pitchNumber()).isEqualTo(p + 1);
                assertThat(event.details().type().code()).isEqualTo("FF");
                assertThat(event.details().type().description()).isEqualTo("Four-Seam Fastball");
                assertThat(event.pitchData().startSpeed()).isNotNull();
                assertThat(event.pitchData().endSpeed()).isNotNull();
                assertThat(((Number) event.pitchData().startSpeed()).doubleValue()).isPositive();
            }
        }
    }

    private <T> T call(String point, String file, String path, Function<MlbApiClient, T> request) throws IOException {
        String body = Files.readString(SAMPLES.resolve(point).resolve(file));
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(startsWith(BASE_URL + path))).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        DefaultProperties properties = new DefaultProperties();
        properties.setMlbApiUrl(BASE_URL);
        properties.getCurrentPlay().setCurrentPlayFields("currentPlay");
        properties.getCurrentPlay().setAllPlayFields("allPlays");
        properties.getPlayInfo().setLineUpFields("teams");
        properties.getPlayInfo().setDefenseLocationFields("defense");
        properties.getPlayInfo().setGameStateFields("gameData,liveData");

        T result = request.apply(new MlbApiClient(builder, properties));
        server.verify();
        return result;
    }
}
