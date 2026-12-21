package com.statsapisim.response;

import com.statsapisim.game.GameResult;
import com.statsapisim.game.GameStatus;
import com.statsapisim.roster.SimTeam;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.ZoneOffset;

import static com.statsapisim.response.Json.F;
import static com.statsapisim.response.Json.obj;

//schedule 응답: date가 경기 시작 시각의 UTC 날짜와 같으면 가상 경기 1개, 다르면 빈 dates
final class ScheduleBuilder {

    private final Templates templates;
    private final int gamePk;

    ScheduleBuilder(Templates templates, int gamePk){
        this.templates = templates;
        this.gamePk = gamePk;
    }

    ObjectNode build(GameView view, LocalDate date){
        ObjectNode root = obj(templates.schedule().deepCopy());
        LocalDate gameDate = LocalDate.ofInstant(view.game().startTime(), ZoneOffset.UTC);
        if(!gameDate.equals(date)){
            totals(root, 0, 0);
            root.set("dates", F.arrayNode());
            return root;
        }
        int inProgress = view.status() == GameStatus.LIVE && !view.canceled() ? 1 : 0;
        totals(root, 1, inProgress);

        ObjectNode day = obj(templates.schedule().get("dates").get(0).deepCopy());
        day.put("date", Json.date(view.game().startTime()));
        totals(day, 1, inProgress);
        ArrayNode games = F.arrayNode();
        games.add(game(view, obj(day.get("games").get(0))));
        day.set("games", games);
        day.set("events", F.arrayNode());
        ArrayNode dates = F.arrayNode();
        dates.add(day);
        root.set("dates", dates);
        return root;
    }

    private static void totals(ObjectNode node, int games, int inProgress){
        node.put("totalItems", games);
        node.put("totalEvents", 0);
        node.put("totalGames", games);
        node.put("totalGamesInProgress", inProgress);
    }

    //녹화본 첫 경기(PHI @ NYM) 틀
    private ObjectNode game(GameView view, ObjectNode game){
        String date = Json.date(view.game().startTime());
        game.put("gamePk", gamePk);
        game.put("gameGuid", Json.uuid("sim-game-" + gamePk));
        game.put("link", "/api/v1.1/game/" + gamePk + "/feed/live");
        game.put("season", date.substring(0, 4));
        game.put("gameDate", Json.seconds(view.game().startTime()));
        game.put("officialDate", date);
        Json.status(obj(game.get("status")), view);

        boolean fin = view.status() == GameStatus.FINAL;
        ObjectNode teams = obj(game.get("teams"));
        for(SimTeam team : SimTeam.values()){
            ObjectNode side = obj(teams.get(team.key()));
            ObjectNode teamNode = obj(side.get("team"));
            teamNode.put("id", team.id());
            teamNode.put("name", team.teamName());
            teamNode.put("link", team.link());
            side.put("score", team == SimTeam.HOME ? view.score().home() : view.score().away());
            GameResult win = team == SimTeam.HOME ? GameResult.HOME : GameResult.VISIT;
            side.put("isWinner", fin && view.result() == win);
        }
        game.put("isTie", fin && view.result() == GameResult.NONE);
        game.put("calendarEventID", "14-" + gamePk + "-" + date);
        game.put("seasonDisplay", date.substring(0, 4));
        game.put("dayNight", DateFields.dayNight(view.game().startTime()));
        obj(game.get("content")).put("link", "/api/v1/game/" + gamePk + "/content");
        return game;
    }
}
