package com.mlbbroadcast.external.mlbStatus.dto.defenseLocation;

import com.fasterxml.jackson.annotation.JsonProperty;

//linescore.defense: 현재 수비 중인 팀의 포지션별 선수
public record Defense(

	@JsonProperty("shortstop")
	Shortstop shortstop,

	@JsonProperty("third")
	Third third,

	@JsonProperty("left")
	Left left,

	@JsonProperty("center")
	Center center,

	@JsonProperty("catcher")
	Catcher catcher,

	@JsonProperty("right")
	Right right,

	@JsonProperty("first")
	First first,

	@JsonProperty("second")
	Second second
) {
}
