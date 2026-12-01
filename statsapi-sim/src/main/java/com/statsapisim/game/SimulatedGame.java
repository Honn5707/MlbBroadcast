package com.statsapisim.game;

import java.util.List;

//서버 시작 시(경기 시작 전) 미리 계산한 경기 전체. 응답은 이 데이터로 생성
//seed: 실제로 사용된 시드 (SIM_FORCE_RESULT로 다시 시뮬레이션했다면 SIM_SEED와 다를 수 있음)
//finalScore: 마지막 타석 직후 점수와 같음 (점수 조정 없음)
public record SimulatedGame(long seed, List<AtBat> atBats, Score finalScore, GameResult result) {

    public SimulatedGame {
        atBats = List.copyOf(atBats);
    }

    public int totalPitches(){
        return atBats.stream().mapToInt(atBat -> atBat.pitches().size()).sum();
    }

    public AtBat lastAtBat(){
        return atBats.getLast();
    }
}
