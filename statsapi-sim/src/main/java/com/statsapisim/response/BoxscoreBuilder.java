package com.statsapisim.response;

import com.statsapisim.game.AtBat;
import com.statsapisim.game.AtBatResult;
import com.statsapisim.game.GameResult;
import com.statsapisim.game.GameStatus;
import com.statsapisim.roster.SimPlayer;
import com.statsapisim.roster.SimTeam;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.statsapisim.response.Json.F;
import static com.statsapisim.response.Json.obj;

//boxscore 응답 (feed/live의 liveData.boxscore도 같은 결과를 사용)
final class BoxscoreBuilder {

    private final Templates templates;

    BoxscoreBuilder(Templates templates){
        this.templates = templates;
    }

    ObjectNode build(GameView view){
        ObjectNode root = obj(templates.boxscore().deepCopy());
        ObjectNode teams = obj(root.get("teams"));
        for(SimTeam team : SimTeam.values()) team(obj(teams.get(team.key())), team);
        //문장 안에 녹화 선수 실명이 있는 필드는 비움 (C-11)
        root.set("info", F.arrayNode());
        root.set("pitchingNotes", F.arrayNode());
        root.set("topPerformers", topPerformers(view, teams));
        return root;
    }

    private void team(ObjectNode node, SimTeam team){
        JsonNode templatePlayers = node.get("players");
        ObjectNode players = F.objectNode();
        for(SimPlayer player : team.players()) players.set("ID" + player.id(), player(templatePlayers, player));
        node.set("players", players);
        List<Integer> lineup = team.lineup().stream().map(SimPlayer::id).toList();
        node.set("batters", Json.ints(lineup));
        node.set("pitchers", Json.ints(List.of(team.pitcher().id())));
        node.set("bench", F.arrayNode());
        node.set("bullpen", F.arrayNode());
        node.set("battingOrder", Json.ints(lineup));
        node.set("info", F.arrayNode());
    }

    //녹화본의 같은 자리 선수 객체를 틀로, 선수 식별 정보/포지션/타순만 교체 (기록 값은 녹화본 유지)
    private static ObjectNode player(JsonNode templatePlayers, SimPlayer player){
        JsonNode template = templatePlayers.get("ID" + player.templateId());
        if(template == null) throw new IllegalStateException("녹화본 boxscore에 틀 선수가 없습니다: " + player.templateId());
        ObjectNode node = obj(template.deepCopy());
        ObjectNode person = obj(node.get("person"));
        person.put("id", player.id());
        person.put("fullName", player.displayName());
        person.put("link", Json.link(player));
        if(person.has("boxscoreName")) person.put("boxscoreName", player.displayName());
        if(person.has("nameSlug")) person.put("nameSlug", Json.slug(player));
        node.set("position", Json.position(player.position()));
        if(player.battingSlot() >= 0) node.put("battingOrder", String.valueOf((player.battingSlot() + 1) * 100));
        else node.remove("battingOrder");
        if(node.has("allPositions")){
            ArrayNode positions = F.arrayNode();
            positions.add(Json.position(player.position()));
            node.set("allPositions", positions);
        }
        return node;
    }

    //C-11: 녹화본 개수/유형 그대로, starter는 승리 팀(종료 전/무승부면 홈) 투수, hitter는 홈런 -> 안타 많은 순
    private ArrayNode topPerformers(GameView view, ObjectNode teams){
        JsonNode template = templates.boxscore().get("topPerformers");
        List<SimPlayer> hitters = rankedHitters(view);
        SimTeam starterTeam = view.status() == GameStatus.FINAL && view.result() == GameResult.VISIT ? SimTeam.AWAY : SimTeam.HOME;
        ArrayNode array = F.arrayNode();
        int hitterIndex = 0;
        for(JsonNode entry : template){
            ObjectNode node = obj(entry.deepCopy());
            SimPlayer player = "hitter".equals(node.path("type").asString())
                    ? hitters.get(Math.min(hitterIndex++, hitters.size() - 1))
                    : starterTeam.pitcher();
            ObjectNode playerNode = obj(teams.get(player.team().key()).get("players").get("ID" + player.id()).deepCopy());
            playerNode.remove("battingOrder");
            node.set("player", playerNode);
            array.add(node);
        }
        return array;
    }

    private static List<SimPlayer> rankedHitters(GameView view){
        Map<SimPlayer, int[]> stats = new HashMap<>();
        List<SimPlayer> all = new ArrayList<>();
        for(SimTeam team : SimTeam.values()) all.addAll(team.lineup());
        for(SimPlayer player : all) stats.put(player, new int[2]);
        for(GameView.PlayView play : view.completedPlays()){
            AtBat atBat = play.atBat();
            SimPlayer batter = SimTeam.of(atBat.battingTeam()).batter(atBat.batterSlot());
            if(atBat.result() == AtBatResult.HOME_RUN) stats.get(batter)[0]++;
            if(atBat.result() != AtBatResult.OUT) stats.get(batter)[1]++;
        }
        return all.stream().sorted(Comparator
                .comparingInt((SimPlayer p) -> -stats.get(p)[0])
                .thenComparingInt(p -> -stats.get(p)[1])
                .thenComparingInt(SimPlayer::number)).toList();
    }
}
