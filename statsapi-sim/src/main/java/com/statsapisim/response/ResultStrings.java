package com.statsapisim.response;

import com.statsapisim.game.AtBatResult;
import com.statsapisim.game.PitchCall;

//승인된 표(A): 시뮬레이터 결과 -> 응답 문자열 (녹화본 823570의 실제 값)
final class ResultStrings {

    private ResultStrings() {
    }

    static String event(AtBatResult result){
        return switch (result){
            case OUT -> "Groundout";
            case SINGLE -> "Single";
            case HOME_RUN -> "Home Run";
        };
    }

    static String eventType(AtBatResult result){
        return switch (result){
            case OUT -> "field_out";
            case SINGLE -> "single";
            case HOME_RUN -> "home_run";
        };
    }

    //playsByInning.hits[].type: 안타 H, 아웃 O
    static String hitType(AtBatResult result){
        return result == AtBatResult.OUT ? "O" : "H";
    }

    //투구 판정 코드와 설명. 인플레이는 결과/득점에 따라 X(아웃) / D(무득점) / E(득점)
    static String callCode(PitchCall call, AtBatResult result, int runs){
        return switch (call){
            case BALL -> "B";
            case STRIKE -> "C";
            case IN_PLAY -> result == AtBatResult.OUT ? "X" : runs > 0 ? "E" : "D";
        };
    }

    static String callDescription(String code){
        return switch (code){
            case "B" -> "Ball";
            case "C" -> "Called Strike";
            case "X" -> "In play, out(s)";
            case "D" -> "In play, no out";
            case "E" -> "In play, run(s)";
            default -> throw new IllegalArgumentException(code);
        };
    }

    static final String FASTBALL_CODE = "FF";
    static final String FASTBALL_DESCRIPTION = "Four-Seam Fastball";
}
