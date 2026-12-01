package com.statsapisim.game;

import java.util.List;

//완료된 타석 하나
//index: 경기 전체 타석 번호(0부터, MLB atBatIndex 대응), batterSlot: 공격 팀 타순 슬롯(0~8)
//scoredRunners: 이 타석에서 득점한 주자의 타순 슬롯(홈런이면 타자 포함), scoreAfter: 이 타석 직후 점수(조정 전 실제 진행 점수)
public record AtBat(
        int index,
        int inning,
        boolean isTopInning,
        TeamSide battingTeam,
        int batterSlot,
        int outsBefore,
        Bases basesBefore,
        List<Pitch> pitches,
        AtBatResult result,
        List<Integer> scoredRunners,
        int outsAfter,
        Bases basesAfter,
        Score scoreAfter
) {
    public AtBat {
        pitches = List.copyOf(pitches);
        scoredRunners = List.copyOf(scoredRunners);
    }

    public int runs(){
        return scoredRunners.size();
    }
}
