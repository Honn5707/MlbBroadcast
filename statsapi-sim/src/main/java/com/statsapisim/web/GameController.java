package com.statsapisim.web;

import com.statsapisim.response.GameResponses;
import com.statsapisim.response.GameView;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.function.Function;

//가상 경기 데이터 엔드포인트 5개 (설계 3-1). fields 등 다른 쿼리 파라미터는 무시
@RestController
public class GameController {

    private final GameResponses responses;

    public GameController(GameResponses responses){
        this.responses = responses;
    }

    //date가 없으면 현재 시각의 UTC 날짜 (실제 API의 기본 동작과 동일하게 오늘 일정)
    @GetMapping(value = "/api/v1/schedule", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> schedule(@RequestParam(required = false) String date){
        GameView view = responses.view();
        LocalDate day;
        try {
            day = date == null ? LocalDate.ofInstant(view.now(), ZoneOffset.UTC) : LocalDate.parse(date);
        } catch (DateTimeParseException e){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "date 형식은 yyyy-MM-dd 입니다: " + date);
        }
        return ok(responses.schedule(view, day));
    }

    @GetMapping(value = "/api/v1/game/{gamePk}/playByPlay", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> playByPlay(@PathVariable int gamePk){
        return game(gamePk, responses::playByPlay);
    }

    @GetMapping(value = "/api/v1/game/{gamePk}/boxscore", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> boxscore(@PathVariable int gamePk){
        return game(gamePk, responses::boxscore);
    }

    @GetMapping(value = "/api/v1/game/{gamePk}/linescore", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> linescore(@PathVariable int gamePk){
        return game(gamePk, responses::linescore);
    }

    @GetMapping(value = "/api/v1.1/game/{gamePk}/feed/live", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> live(@PathVariable int gamePk){
        return game(gamePk, responses::live);
    }

    private ResponseEntity<String> game(int gamePk, Function<GameView, ObjectNode> builder){
        if(!responses.isKnownGame(gamePk)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "알 수 없는 gamePk: " + gamePk);
        return ok(builder.apply(responses.view()));
    }

    private ResponseEntity<String> ok(ObjectNode body){
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(responses.json(body));
    }
}
