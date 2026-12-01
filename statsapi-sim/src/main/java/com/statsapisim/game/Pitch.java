package com.statsapisim.game;

//타석 내 투구. number는 1부터, balls/strikes는 이 투구 직후의 볼카운트
public record Pitch(int number, PitchCall call, int balls, int strikes) {
}
