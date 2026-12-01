package com.statsapisim.export;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

//샘플 출력용: 경기 생성 시각에 맞춘 뒤 원하는 시점으로 옮기는 시계
final class AdjustableClock extends Clock {

    private Instant now;

    AdjustableClock(Instant now){
        this.now = now;
    }

    void set(Instant now){
        this.now = now;
    }

    @Override public ZoneId getZone(){ return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone){ return this; }
    @Override public Instant instant(){ return now; }
}
