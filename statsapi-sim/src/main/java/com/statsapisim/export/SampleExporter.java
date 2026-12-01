package com.statsapisim.export;

import com.statsapisim.game.SimConfig;
import com.statsapisim.game.SimGame;
import com.statsapisim.response.GameResponses;
import com.statsapisim.response.GameView;
import com.statsapisim.response.Templates;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

//가상 서버 대표 응답을 파일로 출력 (메인 앱 계약 테스트 입력)
//사용: ./gradlew exportSamples  (SIM_* 환경변수 적용, 기본 출력 samples/)
//생성 시각을 고정해 같은 설정이면 항상 같은 파일이 나옴
public final class SampleExporter {

    //샘플용 서버 시작(경기 생성) 시각
    static final Instant CREATED_AT = Instant.parse("2026-12-01T00:00:00Z");

    public static void main(String[] args) throws IOException {
        Path out = Path.of(args.length > 0 ? args[0] : "samples");
        SimConfig config = SimConfig.fromEnv(System.getenv());
        List<String> written = export(config, out);
        written.forEach(System.out::println);
    }

    public static List<String> export(SimConfig config, Path out) throws IOException {
        JsonMapper mapper = JsonMapper.builder().build();
        AdjustableClock clock = new AdjustableClock(CREATED_AT);
        SimGame game = new SimGame(config, clock);
        GameResponses responses = new GameResponses(game, new Templates(mapper), mapper);
        long totalPitches = game.game().totalPitches();
        Instant start = game.startTime();
        Instant end = game.endTime();

        //시점: 시작 전, 시작 정각, 첫 투구, 진행 중 25/50/75%, 마지막 투구 직전, 마지막 투구 정각(종료), 종료 1시간 후
        Map<String, Instant> points = new LinkedHashMap<>();
        points.put("01-before-start", start.minusSeconds(1));
        points.put("02-start", start);
        points.put("03-first-pitch", game.pitchTime(1));
        points.put("04-live-25pct", game.pitchTime(totalPitches / 4));
        points.put("05-live-50pct", game.pitchTime(totalPitches / 2));
        points.put("06-live-75pct", game.pitchTime(totalPitches * 3 / 4));
        points.put("07-before-last-pitch", end.minusMillis(1));
        points.put("08-final", end);
        points.put("09-final-plus-1h", end.plusSeconds(3600));

        Files.createDirectories(out);
        List<String> written = new ArrayList<>();
        StringBuilder manifest = new StringBuilder("{\n  \"gamePk\": " + GameResponses.GAME_PK + ",\n  \"createdAt\": \"" + CREATED_AT + "\",\n"
                + "  \"startTime\": \"" + start + "\",\n  \"endTime\": \"" + end + "\",\n  \"seedUsed\": " + game.game().seed()
                + ",\n  \"points\": [\n");
        int i = 0;
        for(Map.Entry<String, Instant> point : points.entrySet()){
            clock.set(point.getValue());
            GameView view = responses.view();
            written.addAll(writePoint(responses, view, out.resolve(point.getKey()), mapper));
            manifest.append("    {\"label\": \"").append(point.getKey()).append("\", \"time\": \"").append(point.getValue())
                    .append("\", \"status\": \"").append(view.status()).append("\"}")
                    .append(++i < points.size() ? ",\n" : "\n");
        }
        manifest.append("  ]\n}\n");
        Files.writeString(out.resolve("manifest.json"), manifest);
        written.add(out.resolve("manifest.json").toString());
        return written;
    }

    private static List<String> writePoint(GameResponses responses, GameView view, Path dir, JsonMapper mapper) throws IOException {
        Files.createDirectories(dir);
        LocalDate gameDate = LocalDate.ofInstant(view.game().startTime(), ZoneOffset.UTC);
        Map<String, ObjectNode> files = new LinkedHashMap<>();
        files.put("schedule.json", responses.schedule(view, gameDate));
        files.put("schedule-other-date.json", responses.schedule(view, gameDate.plusDays(1)));
        files.put("playByPlay.json", responses.playByPlay(view));
        files.put("boxscore.json", responses.boxscore(view));
        files.put("linescore.json", responses.linescore(view));
        files.put("live.json", responses.live(view));
        List<String> written = new ArrayList<>();
        for(Map.Entry<String, ObjectNode> file : files.entrySet()){
            Path path = dir.resolve(file.getKey());
            Files.writeString(path, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(file.getValue()));
            written.add(path.toString());
        }
        return written;
    }
}
