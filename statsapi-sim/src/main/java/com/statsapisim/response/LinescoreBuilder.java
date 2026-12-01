package com.statsapisim.response;

import com.statsapisim.game.Bases;
import com.statsapisim.game.GameResult;
import com.statsapisim.game.GameStatus;
import com.statsapisim.game.TeamSide;
import com.statsapisim.roster.Position;
import com.statsapisim.roster.SimTeam;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static com.statsapisim.response.Json.F;
import static com.statsapisim.response.Json.obj;

//linescore 응답 (feed/live의 liveData.linescore도 같은 결과를 사용)
final class LinescoreBuilder {

    private final Templates templates;

    LinescoreBuilder(Templates templates){
        this.templates = templates;
    }

    ObjectNode build(GameView view){
        ObjectNode root = obj(templates.linescore().deepCopy());
        root.put("currentInning", view.inning());
        root.put("currentInningOrdinal", Json.ordinal(view.inning()));
        root.put("inningState", view.isTopInning() ? "Top" : "Bottom");
        root.put("inningHalf", view.isTopInning() ? "Top" : "Bottom");
        root.put("isTopInning", view.isTopInning());
        root.put("scheduledInnings", view.game().config().minInnings());

        JsonNode inningTemplate = templates.linescore().get("innings").get(0);
        ArrayNode innings = F.arrayNode();
        for(GameView.InningLine line : view.innings()){
            ObjectNode inning = obj(inningTemplate.deepCopy());
            inning.put("num", line.inning());
            inning.put("ordinalNum", Json.ordinal(line.inning()));
            inning.set("home", half(obj(inning.get("home")), line.home()));
            inning.set("away", half(obj(inning.get("away")), line.away()));
            innings.add(inning);
        }
        root.set("innings", innings);

        ObjectNode teams = obj(root.get("teams"));
        GameResult result = view.status() == GameStatus.FINAL ? view.result() : null;
        teamLine(obj(teams.get("home")), view.total(TeamSide.HOME), view.score().home(), result == GameResult.HOME);
        teamLine(obj(teams.get("away")), view.total(TeamSide.AWAY), view.score().away(), result == GameResult.VISIT);

        SimTeam offense = SimTeam.of(view.battingSide());
        SimTeam defense = offense.opponent();
        root.set("defense", defense(view, defense));
        root.set("offense", offense(view, offense));
        root.put("balls", view.balls());
        root.put("strikes", view.strikes());
        root.put("outs", view.outs());
        return root;
    }

    private static ObjectNode half(ObjectNode node, GameView.HalfLine line){
        node.put("runs", line.runs());
        node.put("hits", line.hits());
        node.put("errors", 0);
        node.put("leftOnBase", line.leftOnBase());
        return node;
    }

    private static void teamLine(ObjectNode node, GameView.HalfLine total, int runs, boolean winner){
        //runs는 GameSnapshot 점수(=완료 타석 누적)와 같음
        node.put("runs", runs);
        node.put("hits", total.hits());
        node.put("errors", 0);
        node.put("leftOnBase", total.leftOnBase());
        node.put("isWinner", winner);
    }

    //수비 팀의 포지션별 선수 + 수비 팀의 다음 타자들
    private static ObjectNode defense(GameView view, SimTeam team){
        ObjectNode node = F.objectNode();
        node.set("pitcher", Json.person(team.pitcher()));
        node.set("catcher", Json.person(team.fielder(Position.C)));
        node.set("first", Json.person(team.fielder(Position.FIRST)));
        node.set("second", Json.person(team.fielder(Position.SECOND)));
        node.set("third", Json.person(team.fielder(Position.THIRD)));
        node.set("shortstop", Json.person(team.fielder(Position.SS)));
        node.set("left", Json.person(team.fielder(Position.LF)));
        node.set("center", Json.person(team.fielder(Position.CF)));
        node.set("right", Json.person(team.fielder(Position.RF)));
        int due = view.dueUpSlot(team.side());
        node.set("batter", Json.person(team.batter(due)));
        node.set("onDeck", Json.person(team.batter((due + 1) % 9)));
        node.set("inHole", Json.person(team.batter((due + 2) % 9)));
        node.set("team", Json.team(team));
        return node;
    }

    //공격 팀의 현재 타자, 주자
    private static ObjectNode offense(GameView view, SimTeam team){
        ObjectNode node = F.objectNode();
        int slot = view.currentBatterSlot();
        node.set("batter", Json.person(team.batter(slot)));
        node.set("onDeck", Json.person(team.batter((slot + 1) % 9)));
        node.set("inHole", Json.person(team.batter((slot + 2) % 9)));
        Bases bases = view.bases();
        if(bases.first() != null) node.set("first", Json.person(team.batter(bases.first())));
        if(bases.second() != null) node.set("second", Json.person(team.batter(bases.second())));
        if(bases.third() != null) node.set("third", Json.person(team.batter(bases.third())));
        node.set("pitcher", Json.person(team.pitcher()));
        node.put("battingOrder", slot + 1);
        node.set("team", Json.team(team));
        return node;
    }
}
