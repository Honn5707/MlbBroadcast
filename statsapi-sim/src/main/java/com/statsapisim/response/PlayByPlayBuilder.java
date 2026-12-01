package com.statsapisim.response;

import com.statsapisim.game.AtBat;
import com.statsapisim.game.AtBatResult;
import com.statsapisim.game.Bases;
import com.statsapisim.game.Pitch;
import com.statsapisim.game.PitchCall;
import com.statsapisim.roster.Position;
import com.statsapisim.roster.SimPlayer;
import com.statsapisim.roster.SimTeam;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import static com.statsapisim.response.Json.F;
import static com.statsapisim.response.Json.obj;

//playByPlay 응답 (feed/live의 liveData.plays도 같은 결과를 사용)
final class PlayByPlayBuilder {

    private final Templates templates;
    private final int gamePk;

    PlayByPlayBuilder(Templates templates, int gamePk){
        this.templates = templates;
        this.gamePk = gamePk;
    }

    ObjectNode build(GameView view){
        ObjectNode root = obj(templates.playByPlay().deepCopy());
        ArrayNode allPlays = F.arrayNode();
        for(GameView.PlayView play : view.plays()) allPlays.add(play(view, play));
        root.set("allPlays", allPlays);
        //시작 전에는 currentPlay 키 없음 (실제 API와 동일)
        if(allPlays.isEmpty()) root.remove("currentPlay");
        else root.set("currentPlay", allPlays.get(allPlays.size() - 1).deepCopy());
        root.set("scoringPlays", scoringPlays(view));
        root.set("playsByInning", playsByInning(view));
        return root;
    }

    private ArrayNode scoringPlays(GameView view){
        ArrayNode array = F.arrayNode();
        for(GameView.PlayView play : view.completedPlays()){
            if(play.atBat().runs() > 0) array.add(play.atBat().index());
        }
        return array;
    }

    private ArrayNode playsByInning(GameView view){
        TreeMap<Integer, List<GameView.PlayView>> byInning = new TreeMap<>();
        for(GameView.PlayView play : view.plays()) byInning.computeIfAbsent(play.atBat().inning(), k -> new ArrayList<>()).add(play);

        JsonNode template = templates.playByPlay().get("playsByInning").get(0);
        ArrayNode array = F.arrayNode();
        byInning.forEach((inning, plays) -> {
            ObjectNode node = obj(template.deepCopy());
            node.put("startIndex", plays.getFirst().atBat().index());
            node.put("endIndex", plays.getLast().atBat().index());
            ArrayNode top = F.arrayNode(), bottom = F.arrayNode();
            ArrayNode awayHits = F.arrayNode(), homeHits = F.arrayNode();
            for(GameView.PlayView play : plays){
                AtBat atBat = play.atBat();
                (atBat.isTopInning() ? top : bottom).add(atBat.index());
                if(play.complete()) (atBat.isTopInning() ? awayHits : homeHits).add(hit(atBat));
            }
            node.set("top", top);
            node.set("bottom", bottom);
            ObjectNode hits = F.objectNode();
            hits.set("away", awayHits);
            hits.set("home", homeHits);
            node.set("hits", hits);
            array.add(node);
        });
        return array;
    }

    //playsByInning.hits: 완료 타석의 타구 (좌표는 결과별 녹화본 첫 타구 값 재사용)
    private ObjectNode hit(AtBat atBat){
        SimTeam batting = SimTeam.of(atBat.battingTeam());
        String description = ResultStrings.event(atBat.result());
        ObjectNode node = obj(templates.hitTemplate(batting.key(), description).deepCopy());
        node.put("inning", atBat.inning());
        node.set("pitcher", Json.person(batting.opponent().pitcher()));
        node.set("batter", Json.person(batting.batter(atBat.batterSlot())));
        node.put("type", ResultStrings.hitType(atBat.result()));
        node.put("description", description);
        return node;
    }

    ObjectNode play(GameView view, GameView.PlayView play){
        AtBat atBat = play.atBat();
        boolean complete = play.complete();
        SimTeam batting = SimTeam.of(atBat.battingTeam());
        SimTeam fielding = batting.opponent();
        SimPlayer batter = batting.batter(atBat.batterSlot());
        SimPlayer pitcher = fielding.pitcher();

        JsonNode resultTemplate = templates.playTemplate(ResultStrings.event(atBat.result()));
        ObjectNode node = obj(resultTemplate.deepCopy());

        ObjectNode result = obj(node.get("result"));
        if(complete){
            result.put("event", ResultStrings.event(atBat.result()));
            result.put("eventType", ResultStrings.eventType(atBat.result()));
            result.put("description", description(atBat, batting, fielding));
            result.put("rbi", atBat.runs());
            result.put("awayScore", atBat.scoreAfter().away());
            result.put("homeScore", atBat.scoreAfter().home());
            result.put("isOut", atBat.result() == AtBatResult.OUT);
        } else {
            //진행 중 타석: 결과 키 없음 (실제 API와 동일)
            result.remove("event");
            result.remove("eventType");
            result.remove("description");
            result.put("rbi", 0);
            result.put("awayScore", view.score().away());
            result.put("homeScore", view.score().home());
            result.put("isOut", false);
        }

        ObjectNode about = obj(node.get("about"));
        about.put("atBatIndex", atBat.index());
        about.put("halfInning", atBat.isTopInning() ? "top" : "bottom");
        about.put("isTopInning", atBat.isTopInning());
        about.put("inning", atBat.inning());
        about.put("startTime", Json.millis(view.playStartTime(play)));
        about.put("endTime", Json.millis(view.playEndTime(play)));
        about.put("isComplete", complete);
        about.put("isScoringPlay", complete && atBat.runs() > 0);
        about.put("hasReview", false);
        about.put("hasOut", complete && atBat.result() == AtBatResult.OUT);
        about.put("captivatingIndex", 0);

        List<Pitch> pitches = play.pitches();
        Pitch lastPitch = pitches.isEmpty() ? null : pitches.getLast();
        ObjectNode count = obj(node.get("count"));
        count.put("balls", lastPitch == null ? 0 : lastPitch.balls());
        count.put("strikes", lastPitch == null ? 0 : lastPitch.strikes());
        count.put("outs", complete ? atBat.outsAfter() : atBat.outsBefore());

        //matchup: 선수/주자/상황 값은 틀 타석이 아니라 이 타석의 상태로 계산 (녹화본 79/79 검증 규칙)
        ObjectNode matchup = obj(node.get("matchup"));
        String pitchHand = templates.templatePerson(pitcher.templateId()).at("/pitchHand/code").asString();
        String batSide = batSide(templates.templatePerson(batter.templateId()).at("/batSide/code").asString(), pitchHand);
        matchup.set("batter", Json.person(batter));
        matchup.set("batSide", hand(batSide));
        matchup.set("pitcher", Json.person(pitcher));
        matchup.set("pitchHand", hand(pitchHand));
        matchup.remove(List.of("postOnFirst", "postOnSecond", "postOnThird"));
        //postOn*: 타석 종료 후 주자 (진행 중이면 현재 주자)
        Bases bases = complete ? atBat.basesAfter() : atBat.basesBefore();
        if(bases.first() != null) matchup.set("postOnFirst", Json.person(batting.batter(bases.first())));
        if(bases.second() != null) matchup.set("postOnSecond", Json.person(batting.batter(bases.second())));
        if(bases.third() != null) matchup.set("postOnThird", Json.person(batting.batter(bases.third())));
        ObjectNode splits = obj(matchup.get("splits"));
        splits.put("batter", "vs_" + pitchHand + "HP");
        splits.put("pitcher", "vs_" + batSide + "HB");
        splits.put("menOnBase", menOnBase(bases));

        ArrayNode runners = complete ? runners(atBat, batting, fielding, pitches.size() - 1) : F.arrayNode();
        node.set("pitchIndex", Json.ints(range(pitches.size())));
        node.set("actionIndex", F.arrayNode());
        node.set("runnerIndex", Json.ints(range(runners.size())));
        node.set("runners", runners);

        ArrayNode events = F.arrayNode();
        JsonNode inPlayTemplate = lastPitchEvent(resultTemplate);
        for(int i = 0; i < pitches.size(); i++){
            events.add(pitchEvent(view, play, i, pitches.get(i), inPlayTemplate));
        }
        node.set("playEvents", events);
        node.put("playEndTime", Json.millis(view.playEndTime(play)));
        node.put("atBatIndex", atBat.index());
        return node;
    }

    //스위치 타자(S)는 투수 반대편 타석
    static String batSide(String batterSide, String pitchHand){
        if(!"S".equals(batterSide)) return batterSide;
        return "R".equals(pitchHand) ? "L" : "R";
    }

    private static ObjectNode hand(String code){
        ObjectNode node = F.objectNode();
        node.put("code", code);
        node.put("description", "L".equals(code) ? "Left" : "Right");
        return node;
    }

    //splits.menOnBase: postOn*(타석 종료 후 주자)와 같은 주자 상태로 분류
    static String menOnBase(Bases bases){
        if(bases.first() != null && bases.second() != null && bases.third() != null) return "Loaded";
        if(bases.second() != null || bases.third() != null) return "RISP";
        if(bases.first() != null) return "Men_On";
        return "Empty";
    }

    private static List<Integer> range(int size){
        List<Integer> list = new ArrayList<>(size);
        for(int i = 0; i < size; i++) list.add(i);
        return list;
    }

    private static JsonNode lastPitchEvent(JsonNode play){
        JsonNode last = null;
        for(JsonNode event : play.get("playEvents")) if("pitch".equals(event.path("type").asString())) last = event;
        return last;
    }

    private ObjectNode pitchEvent(GameView view, GameView.PlayView play, int i, Pitch pitch, JsonNode inPlayTemplate){
        AtBat atBat = play.atBat();
        boolean inPlay = pitch.call() == PitchCall.IN_PLAY;
        JsonNode fastball = templates.fastballPitch();
        ObjectNode event = obj((inPlay ? inPlayTemplate : fastball).deepCopy());
        if(!inPlay) event.remove("hitData");

        String code = ResultStrings.callCode(pitch.call(), atBat.result(), atBat.runs());
        ObjectNode details = obj(event.get("details"));
        ObjectNode call = F.objectNode();
        call.put("code", code);
        call.put("description", ResultStrings.callDescription(code));
        details.set("call", call);
        details.put("description", ResultStrings.callDescription(code));
        details.put("code", code);
        details.put("isInPlay", inPlay);
        details.put("isStrike", pitch.call() == PitchCall.STRIKE);
        details.put("isBall", pitch.call() == PitchCall.BALL);
        ObjectNode type = F.objectNode();
        type.put("code", ResultStrings.FASTBALL_CODE);
        type.put("description", ResultStrings.FASTBALL_DESCRIPTION);
        details.set("type", type);
        details.put("isOut", inPlay && atBat.result() == AtBatResult.OUT);
        details.put("hasReview", false);
        details.remove("runnerGoing");

        ObjectNode count = obj(event.get("count"));
        count.put("balls", pitch.balls());
        count.put("strikes", pitch.strikes());
        count.put("outs", atBat.outsBefore());

        //구속 등 투구 데이터는 녹화본 첫 FF 투구 값으로 고정
        event.set("pitchData", fastball.get("pitchData").deepCopy());
        event.put("index", i);
        event.put("playId", Json.uuid("sim-" + gamePk + "-" + atBat.index() + "-" + i));
        event.put("pitchNumber", pitch.number());
        String time = Json.millis(view.pitchTime(play, i));
        event.put("startTime", time);
        event.put("endTime", time);
        event.put("isPitch", true);
        event.put("type", "pitch");
        return event;
    }

    //승인된 표(A)의 주자 기록
    private ArrayNode runners(AtBat atBat, SimTeam batting, SimTeam fielding, int playIndex){
        ArrayNode runners = F.arrayNode();
        SimPlayer batter = batting.batter(atBat.batterSlot());
        SimPlayer pitcher = fielding.pitcher();
        Bases before = atBat.basesBefore();
        switch (atBat.result()){
            case OUT -> {
                ArrayNode credits = F.arrayNode();
                credits.add(credit(fielding.fielder(Position.FIRST), Position.FIRST, "f_putout"));
                runners.add(runner(batter, null, null, null, "1B", true, atBat.outsAfter(), atBat, null, false, playIndex, credits));
            }
            case SINGLE -> {
                ArrayNode credits = F.arrayNode();
                credits.add(credit(fielding.fielder(Position.RF), Position.RF, "f_fielded_ball"));
                runners.add(runner(batter, null, null, "1B", null, false, null, atBat, null, false, playIndex, credits));
                if(before.first() != null) runners.add(runner(batting.batter(before.first()), "1B", "1B", "2B", null, false, null, atBat, "r_adv_force", false, playIndex, F.arrayNode()));
                if(before.second() != null) runners.add(runner(batting.batter(before.second()), "2B", "2B", "3B", null, false, null, atBat, "r_adv_force", false, playIndex, F.arrayNode()));
                if(before.third() != null) runners.add(runnerScored(batting.batter(before.third()), "3B", atBat, "r_adv_force", pitcher, playIndex));
            }
            case HOME_RUN -> {
                runners.add(runnerScored(batter, null, atBat, null, pitcher, playIndex));
                if(before.third() != null) runners.add(runnerScored(batting.batter(before.third()), "3B", atBat, null, pitcher, playIndex));
                if(before.second() != null) runners.add(runnerScored(batting.batter(before.second()), "2B", atBat, null, pitcher, playIndex));
                if(before.first() != null) runners.add(runnerScored(batting.batter(before.first()), "1B", atBat, null, pitcher, playIndex));
            }
        }
        return runners;
    }

    private ObjectNode runnerScored(SimPlayer runner, String fromBase, AtBat atBat, String reason, SimPlayer pitcher, int playIndex){
        ObjectNode node = runner(runner, fromBase, fromBase, "score", null, false, null, atBat, reason, true, playIndex, F.arrayNode());
        obj(node.get("details")).set("responsiblePitcher", Json.personIdLink(pitcher));
        return node;
    }

    private ObjectNode runner(SimPlayer runner, String originBase, String start, String end, String outBase, boolean isOut,
                              Integer outNumber, AtBat atBat, String reason, boolean scored, int playIndex, ArrayNode credits){
        ObjectNode movement = F.objectNode();
        putNullable(movement, "originBase", originBase);
        putNullable(movement, "start", start);
        putNullable(movement, "end", end);
        putNullable(movement, "outBase", outBase);
        movement.put("isOut", isOut);
        if(outNumber == null) movement.putNull("outNumber"); else movement.put("outNumber", outNumber);

        ObjectNode details = F.objectNode();
        details.put("event", ResultStrings.event(atBat.result()));
        details.put("eventType", ResultStrings.eventType(atBat.result()));
        putNullable(details, "movementReason", reason);
        details.set("runner", Json.person(runner));
        details.putNull("responsiblePitcher");
        details.put("isScoringEvent", scored);
        details.put("rbi", scored);
        details.put("earned", scored);
        details.put("teamUnearned", false);
        details.put("playIndex", playIndex);

        ObjectNode node = F.objectNode();
        node.set("movement", movement);
        node.set("details", details);
        node.set("credits", credits);
        return node;
    }

    private static ObjectNode credit(SimPlayer player, Position position, String credit){
        ObjectNode node = F.objectNode();
        node.set("player", Json.personIdLink(player));
        node.set("position", Json.position(position));
        node.put("credit", credit);
        return node;
    }

    private static void putNullable(ObjectNode node, String key, String value){
        if(value == null) node.putNull(key); else node.put(key, value);
    }

    //승인된 표(A)의 description (이름은 숫자)
    private static String description(AtBat atBat, SimTeam batting, SimTeam fielding){
        String batter = batting.batter(atBat.batterSlot()).displayName();
        return switch (atBat.result()){
            case OUT -> batter + " grounds out to first baseman " + fielding.fielder(Position.FIRST).displayName() + ".";
            case SINGLE -> {
                StringBuilder text = new StringBuilder(batter + " singles on a ground ball to right fielder "
                        + fielding.fielder(Position.RF).displayName() + ".");
                for(Integer slot : atBat.scoredRunners()) text.append(" ").append(batting.batter(slot).displayName()).append(" scores.");
                yield text.toString();
            }
            case HOME_RUN -> batter + " homers on a fly ball to center field.";
        };
    }
}
