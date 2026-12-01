package com.statsapisim.game;

//시뮬레이터가 쓰는 난수 공급원. 운영은 SIM_SEED 기반(SeededRandomness), 테스트는 값을 지정해 주입
public interface Randomness {
    //[0, 1) 구간의 값
    double nextDouble();
}
