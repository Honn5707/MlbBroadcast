package com.statsapisim.response;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

//recorded/ 녹화 JSON (응답 틀). 응답마다 deepCopy해서 사용하고 원본은 변경하지 않음
public final class Templates {

    public static final String RECORDED_GAME_PK = "823570";

    private final JsonNode schedule;
    private final JsonNode playByPlay;
    private final JsonNode boxscore;
    private final JsonNode linescore;
    private final JsonNode live;

    public Templates(JsonMapper mapper){
        this.schedule = load(mapper, "schedule.json");
        this.playByPlay = load(mapper, "playByPlay.json");
        this.boxscore = load(mapper, "boxscore.json");
        this.linescore = load(mapper, "linescore.json");
        this.live = load(mapper, "live.json");
    }

    private static JsonNode load(JsonMapper mapper, String name){
        try(InputStream in = Templates.class.getResourceAsStream("/recorded/" + name)){
            if(in == null) throw new IllegalStateException("녹화본이 없습니다: recorded/" + name);
            return mapper.readTree(in);
        } catch (IOException e){
            throw new UncheckedIOException(e);
        }
    }

    public JsonNode schedule(){ return schedule; }
    public JsonNode playByPlay(){ return playByPlay; }
    public JsonNode boxscore(){ return boxscore; }
    public JsonNode linescore(){ return linescore; }
    public JsonNode live(){ return live; }

    //녹화본 allPlays 중 event가 일치하는 첫 타석
    public JsonNode playTemplate(String event){
        for(JsonNode play : playByPlay.get("allPlays")){
            if(event.equals(play.path("result").path("event").asString())) return play;
        }
        throw new IllegalStateException("녹화본에 " + event + " 타석이 없습니다");
    }

    //playsByInning.hits 중 description이 일치하는 첫 타구 (side: away/home)
    public JsonNode hitTemplate(String side, String description){
        for(JsonNode inning : playByPlay.get("playsByInning")){
            for(JsonNode hit : inning.path("hits").path(side)){
                if(description.equals(hit.path("description").asString())) return hit;
            }
        }
        for(JsonNode inning : playByPlay.get("playsByInning")){
            for(JsonNode hit : inning.path("hits").path(side)) return hit;
        }
        throw new IllegalStateException("녹화본에 타구가 없습니다: " + side);
    }

    //녹화본 live.gameData.players의 선수 (가상 선수의 틀 선수. 타석 방향/투구 손 등 선수 정보)
    public JsonNode templatePerson(int templateId){
        JsonNode person = live.at("/gameData/players/ID" + templateId);
        if(person.isMissingNode()) throw new IllegalStateException("녹화본 gameData.players에 선수가 없습니다: " + templateId);
        return person;
    }

    //녹화본 첫 FF(직구) 투구
    public JsonNode fastballPitch(){
        for(JsonNode play : playByPlay.get("allPlays")){
            for(JsonNode event : play.get("playEvents")){
                if("pitch".equals(event.path("type").asString())
                        && "FF".equals(event.path("details").path("type").path("code").asString())) return event;
            }
        }
        throw new IllegalStateException("녹화본에 FF 투구가 없습니다");
    }
}
