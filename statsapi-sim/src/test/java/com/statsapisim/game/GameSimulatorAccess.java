package com.statsapisim.game;

import java.util.List;

//다른 패키지 테스트에서 스크립트 경기를 만들기 위한 통로
public final class GameSimulatorAccess {

    private GameSimulatorAccess() {
    }

    public static SimulatedGame play(SimConfig config, List<Double> script){
        return GameSimulator.play(config, config.seed(), ScriptedRandomness.thenOuts(script));
    }
}
