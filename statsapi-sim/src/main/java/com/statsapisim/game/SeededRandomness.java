package com.statsapisim.game;

import java.util.Random;

//java.util.Random은 알고리즘이 명세로 고정되어 있어 JVM과 무관하게 같은 시드면 같은 수열을 냄
public final class SeededRandomness implements Randomness {

    private final Random random;

    public SeededRandomness(long seed){
        this.random = new Random(seed);
    }

    @Override
    public double nextDouble(){
        return random.nextDouble();
    }
}
