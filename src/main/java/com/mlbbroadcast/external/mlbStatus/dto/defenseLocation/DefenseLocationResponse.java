package com.mlbbroadcast.external.mlbStatus.dto.defenseLocation;

import com.fasterxml.jackson.annotation.JsonProperty;

//linescore 응답은 수비 위치를 최상위가 아니라 defense 객체 아래에 담는다
//예) /v1/game/{gamePk}/linescore?fields=defense,catcher,... -> {"defense":{"catcher":{"id":592663}, ...}}
public record DefenseLocationResponse(

	@JsonProperty("defense")
	Defense defense
) {
}
