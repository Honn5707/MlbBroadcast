package com.statsapisim.game;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

//타석당 1구(투구 판정 난수 없음) 설정에서 타석 결과만 나열하는 도우미
final class Scripts {

    private Scripts() {
    }

    static List<Double> outs(int count){
        return Collections.nCopies(count, ScriptedRandomness.OUT);
    }

    @SafeVarargs
    static List<Double> concat(List<Double>... parts){
        List<Double> all = new ArrayList<>();
        for(List<Double> part : parts) all.addAll(part);
        return all;
    }

    static List<Double> of(Double... values){
        return List.of(values);
    }

    //설계 5장 기본값에서 타석당 투구 수와 결과 강제만 바꾼 설정
    static SimConfig config(int pitchesPerAtBat, ForceResult force){
        return new SimConfig(Duration.ofMinutes(5), Duration.ofSeconds(2), pitchesPerAtBat,
                0.80, 0.18, 0.02, 9, 13, SimConfig.DEFAULT_SEED, Scenario.NORMAL, force);
    }

    static SimConfig onePitch(){
        return config(1, ForceResult.RANDOM);
    }
}
