package com.mlbbroadcast.external.mlbStatus.dto.allPlays;

import com.fasterxml.jackson.annotation.JsonProperty;

public record Result(

	@JsonProperty("description")
	String description,

	@JsonProperty("eventType")
	String eventType,

	@JsonProperty("event")
	String event,

	//이 타석 직후 점수
	@JsonProperty("homeScore")
	Integer homeScore,

	@JsonProperty("awayScore")
	Integer awayScore
) {
}