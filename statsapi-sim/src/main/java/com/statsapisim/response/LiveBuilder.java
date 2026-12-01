package com.statsapisim.response;

import com.statsapisim.game.GameResult;
import com.statsapisim.game.GameStatus;
import com.statsapisim.roster.SimPlayer;
import com.statsapisim.roster.SimTeam;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Set;

import static com.statsapisim.response.Json.F;
import static com.statsapisim.response.Json.obj;

//feed/live 응답: plays/linescore/boxscore는 단독 응답과 같은 결과를 넣음
final class LiveBuilder {

    //이름 문자열 필드는 모두 숫자 이름으로 (C-3)
    private static final Set<String> NAME_KEYS = Set.of("fullName", "firstName", "lastName", "useName", "useLastName",
            "middleName", "boxscoreName", "nickName", "nameFirstLast", "firstLastName", "lastFirstName", "lastInitName",
            "initLastName", "fullFMLName", "fullLFMName", "nameTitle", "nameMatrilineal", "pronunciation");
    private static final DateTimeFormatter META_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC);

    private final Templates templates;
    private final int gamePk;

    LiveBuilder(Templates templates, int gamePk){
        this.templates = templates;
        this.gamePk = gamePk;
    }

    ObjectNode build(GameView view, ObjectNode playByPlay, ObjectNode linescore, ObjectNode boxscore){
        ObjectNode root = obj(templates.live().deepCopy());
        root.put("gamePk", gamePk);
        root.put("link", "/api/v1.1/game/" + gamePk + "/feed/live");
        obj(root.get("metaData")).put("timeStamp", META_TIMESTAMP.format(view.now()));

        ObjectNode gameData = obj(root.get("gameData"));
        String date = Json.date(view.game().startTime());
        ObjectNode game = obj(gameData.get("game"));
        game.put("pk", gamePk);
        game.put("id", date.replace('-', '/') + "/phimlb-nynmlb-1");
        game.put("calendarEventID", "14-" + gamePk + "-" + date);
        game.put("season", date.substring(0, 4));
        game.put("seasonDisplay", date.substring(0, 4));

        ObjectNode datetime = obj(gameData.get("datetime"));
        datetime.put("dateTime", Json.seconds(view.game().startTime()));
        datetime.put("originalDate", date);
        datetime.put("officialDate", date);
        datetime.put("dayNight", DateFields.dayNight(view.game().startTime()));
        datetime.put("time", DateFields.time(view.game().startTime()));
        datetime.put("ampm", DateFields.ampm(view.game().startTime()));
        Json.status(obj(gameData.get("status")), view.status());

        ObjectNode players = F.objectNode();
        JsonNode templatePlayers = gameData.get("players");
        for(SimTeam team : SimTeam.values()) for(SimPlayer player : team.players()) players.set("ID" + player.id(), player(templatePlayers, player));
        gameData.set("players", players);

        ObjectNode probable = obj(gameData.get("probablePitchers"));
        probable.set("away", Json.person(SimTeam.AWAY.pitcher()));
        probable.set("home", Json.person(SimTeam.HOME.pitcher()));

        ObjectNode liveData = obj(root.get("liveData"));
        ObjectNode plays = playByPlay.deepCopy();
        plays.remove("copyright");
        liveData.set("plays", plays);

        //녹화본 live.linescore에는 teams.*.isWinner가 없음
        ObjectNode liveLinescore = linescore.deepCopy();
        liveLinescore.remove("copyright");
        obj(liveLinescore.get("teams").get("home")).remove("isWinner");
        obj(liveLinescore.get("teams").get("away")).remove("isWinner");
        liveData.set("linescore", liveLinescore);

        //녹화본 live.boxscore에는 players.*.person.boxscoreName이 없음
        ObjectNode liveBoxscore = boxscore.deepCopy();
        liveBoxscore.remove("copyright");
        for(SimTeam team : SimTeam.values()){
            for(JsonNode player : liveBoxscore.get("teams").get(team.key()).get("players")) obj(player.get("person")).remove("boxscoreName");
        }
        liveData.set("boxscore", liveBoxscore);

        //C-11: 종료 + 승부가 났을 때만 승/패 투수
        if(view.status() == GameStatus.FINAL && view.result() != GameResult.NONE){
            SimTeam winner = view.result() == GameResult.HOME ? SimTeam.HOME : SimTeam.AWAY;
            ObjectNode decisions = F.objectNode();
            decisions.set("winner", Json.person(winner.pitcher()));
            decisions.set("loser", Json.person(winner.opponent().pitcher()));
            liveData.set("decisions", decisions);
        } else {
            liveData.remove("decisions");
        }
        return root;
    }

    private static ObjectNode player(JsonNode templatePlayers, SimPlayer player){
        JsonNode template = templatePlayers.get("ID" + player.templateId());
        if(template == null) throw new IllegalStateException("녹화본 gameData.players에 틀 선수가 없습니다: " + player.templateId());
        ObjectNode node = obj(template.deepCopy());
        for(String key : NAME_KEYS) if(node.has(key)) node.put(key, player.displayName());
        node.put("id", player.id());
        node.put("link", Json.link(player));
        if(node.has("nameSlug")) node.put("nameSlug", Json.slug(player));
        if(node.has("primaryPosition")) node.set("primaryPosition", Json.position(player.position()));
        return node;
    }
}
