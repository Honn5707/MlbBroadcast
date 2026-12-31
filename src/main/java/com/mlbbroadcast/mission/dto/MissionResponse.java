package com.mlbbroadcast.mission.dto;

import com.mlbbroadcast.mission.Mission;
import com.mlbbroadcast.mission.MissionType;

//claimed: 현재 기간(일일이면 KST 오늘)에 이미 받았는지
public record MissionResponse(String code, String name, MissionType type, String conditionDesc, int rewardCoin, boolean claimed) {

    public static MissionResponse of(Mission mission, boolean claimed){
        return new MissionResponse(mission.getCode(), mission.getName(), mission.getType(), mission.getConditionDesc(), mission.getRewardCoin(), claimed);
    }
}
