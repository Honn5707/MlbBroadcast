package com.mlbbroadcast.external.mlbStatus.dto.allPlays;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record AllPlaysResponse(
        @JsonProperty("allPlays")
        List<AllPlays> allPlays,

        //현재(종료 후에는 마지막) 타석. FINAL 확정 전 타석 목록이 잘리지 않았는지 비교용
        @JsonProperty("currentPlay")
        AllPlays currentPlay
) {
}
