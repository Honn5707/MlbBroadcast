package com.statsapisim.response;

import com.statsapisim.roster.Position;
import com.statsapisim.roster.SimPlayer;
import com.statsapisim.roster.SimTeam;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.UUID;

//응답 생성 공통 도우미 (선수/팀 참조, 상태 코드, 시각 형식)
final class Json {

    static final JsonNodeFactory F = JsonNodeFactory.instance;

    //녹화본 형식: "2026-09-20T17:24:13.206Z" (투구/타석 시각), "2026-09-20T17:10:00Z" (경기 시각)
    static final DateTimeFormatter MILLIS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    static final DateTimeFormatter SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private Json() {
    }

    static String millis(Instant instant){
        return MILLIS.format(instant.truncatedTo(ChronoUnit.MILLIS));
    }

    static String seconds(Instant instant){
        return SECONDS.format(instant.truncatedTo(ChronoUnit.SECONDS));
    }

    static String date(Instant instant){
        return DATE.format(instant);
    }

    static ObjectNode obj(JsonNode node){
        return (ObjectNode) node;
    }

    //{id, fullName, link, nameSlug}
    static ObjectNode person(SimPlayer player){
        ObjectNode node = F.objectNode();
        node.put("id", player.id());
        node.put("fullName", player.displayName());
        node.put("link", link(player));
        node.put("nameSlug", slug(player));
        return node;
    }

    //{id, link} (credits, responsiblePitcher)
    static ObjectNode personIdLink(SimPlayer player){
        ObjectNode node = F.objectNode();
        node.put("id", player.id());
        node.put("link", link(player));
        return node;
    }

    static String link(SimPlayer player){
        return "/api/v1/people/" + player.id();
    }

    static String slug(SimPlayer player){
        return player.displayName() + "-" + player.id();
    }

    static ObjectNode team(SimTeam team){
        ObjectNode node = F.objectNode();
        node.put("id", team.id());
        node.put("name", team.teamName());
        node.put("link", team.link());
        return node;
    }

    static ObjectNode position(Position position){
        ObjectNode node = F.objectNode();
        node.put("code", position.code());
        node.put("name", position.positionName());
        node.put("type", position.type());
        node.put("abbreviation", position.abbreviation());
        return node;
    }

    static ArrayNode ints(Collection<Integer> values){
        ArrayNode array = F.arrayNode();
        values.forEach(array::add);
        return array;
    }

    //승인된 표(B): abstractGameState / codedGameState / detailedState / statusCode / abstractGameCode
    //취소: MLB 공식 상태 목록(/api/v1/gameStatus)의 Postponed 값. 실제 취소 경기 응답 전체로는 검증하지 못함
    static void status(ObjectNode status, GameView view){
        String[] codes = view.canceled() ? new String[]{"Final", "D", "Postponed", "DO", "F"} : switch (view.status()){
            case SCHEDULED -> new String[]{"Preview", "S", "Scheduled", "S", "P"};
            case LIVE -> new String[]{"Live", "I", "In Progress", "I", "L"};
            case FINAL -> new String[]{"Final", "F", "Final", "F", "F"};
        };
        status.put("abstractGameState", codes[0]);
        status.put("codedGameState", codes[1]);
        status.put("detailedState", codes[2]);
        status.put("statusCode", codes[3]);
        status.put("abstractGameCode", codes[4]);
    }

    static String ordinal(int n){
        int mod100 = n % 100;
        if(mod100 >= 11 && mod100 <= 13) return n + "th";
        return switch (n % 10){
            case 1 -> n + "st";
            case 2 -> n + "nd";
            case 3 -> n + "rd";
            default -> n + "th";
        };
    }

    //결정적 UUID (playId, gameGuid). 같은 입력이면 같은 값
    static String uuid(String seed){
        return UUID.nameUUIDFromBytes(seed.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }
}
