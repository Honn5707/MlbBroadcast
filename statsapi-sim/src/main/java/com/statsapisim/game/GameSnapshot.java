package com.statsapisim.game;

import java.util.List;

//특정 시각의 경기 상태
//completedAtBats: 완료된 타석(FINAL이면 전체), currentAtBat: 진행 중인 타석(FINAL이면 마지막 타석, SCHEDULED면 null)
//currentPitchesThrown: currentAtBat에서 지금까지 던진 투구 수, score: 완료된 타석 기준 점수
//result: FINAL일 때만 값이 있음
public record GameSnapshot(
        GameStatus status,
        List<AtBat> completedAtBats,
        AtBat currentAtBat,
        int currentPitchesThrown,
        Score score,
        GameResult result
) {
    public GameSnapshot {
        completedAtBats = List.copyOf(completedAtBats);
    }

    public List<Pitch> currentPitches(){
        return currentAtBat == null ? List.of() : currentAtBat.pitches().subList(0, currentPitchesThrown);
    }
}
