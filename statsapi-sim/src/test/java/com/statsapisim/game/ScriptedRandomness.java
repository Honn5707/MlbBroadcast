package com.statsapisim.game;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

//테스트용 난수: 지정한 값을 순서대로 내고, 다 쓰면 fallback 값을 계속 냄
final class ScriptedRandomness implements Randomness {

    //SimConfig 기본 확률(0.80 / 0.18 / 0.02) 기준 결과 값: [0, 0.80) 아웃, [0.80, 0.98) 단타, [0.98, 1) 홈런
    static final double OUT = 0.0;
    static final double SINGLE = 0.90;
    static final double HR = 0.99;
    //투구 판정 값: 0.5 미만 볼, 이상 스트라이크
    static final double BALL = 0.0;
    static final double STRIKE = 0.7;

    private final Deque<Double> values;
    private final double fallback;

    ScriptedRandomness(List<Double> values, double fallback){
        this.values = new ArrayDeque<>(values);
        this.fallback = fallback;
    }

    //스크립트 이후는 모두 아웃(투구 판정이면 볼)
    static ScriptedRandomness thenOuts(List<Double> values){
        return new ScriptedRandomness(values, OUT);
    }

    @Override
    public double nextDouble(){
        return values.isEmpty() ? fallback : values.poll();
    }
}
