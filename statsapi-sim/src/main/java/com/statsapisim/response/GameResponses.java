package com.statsapisim.response;

import com.statsapisim.game.SimGame;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;

//가상 경기 응답 5종. 매 호출마다 Clock 시각 한 번으로 GameView를 만들어 생성 (엔드포인트별 상태 없음)
public final class GameResponses {

    //가상 경기 gamePk (C-1). 녹화 경기 823570과 다른 값
    public static final int GAME_PK = 990001;

    private final SimGame game;
    private final JsonMapper mapper;
    private final PlayByPlayBuilder playByPlay;
    private final LinescoreBuilder linescore;
    private final BoxscoreBuilder boxscore;
    private final ScheduleBuilder schedule;
    private final LiveBuilder live;

    public GameResponses(SimGame game, Templates templates, JsonMapper mapper){
        this.game = game;
        this.mapper = mapper;
        this.playByPlay = new PlayByPlayBuilder(templates, GAME_PK);
        this.linescore = new LinescoreBuilder(templates);
        this.boxscore = new BoxscoreBuilder(templates);
        this.schedule = new ScheduleBuilder(templates, GAME_PK);
        this.live = new LiveBuilder(templates, GAME_PK);
    }

    public boolean isKnownGame(int gamePk){
        return gamePk == GAME_PK;
    }

    public GameView view(){
        return new GameView(game);
    }

    public ObjectNode schedule(GameView view, LocalDate date){ return schedule.build(view, date); }
    public ObjectNode playByPlay(GameView view){ return playByPlay.build(view); }
    public ObjectNode boxscore(GameView view){ return boxscore.build(view); }
    public ObjectNode linescore(GameView view){ return linescore.build(view); }

    public ObjectNode live(GameView view){
        return live.build(view, playByPlay.build(view), linescore.build(view), boxscore.build(view));
    }

    public String json(ObjectNode node){
        return mapper.writeValueAsString(node);
    }
}
