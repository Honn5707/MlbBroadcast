package com.mlbbroadcast.match.polling;

import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Supplier;

//경기(matchId)당 폴링 작업은 하나만 존재하도록 관리 (단일 인스턴스 전제, 다중화 시 분산 락 구현체로 교체)
//연기되어 다시 열린 경기는 gamePk가 같고 matchId가 다름 -> 취소된 경기의 정리가 새 경기의 폴링을 끊지 않도록 gamePk를 키로 쓰지 않음
public interface PollingRegistry {

    //이미 등록된 matchId면 등록을 거부하고 false. taskStarter는 등록이 허용될 때만 실행됨
    boolean register(Long matchId, PollingPhase phase, Supplier<ScheduledFuture<?>> taskStarter);

    //같은 경기의 폴링 단계 전환 (기존 작업 취소 후 새 작업 등록)
    void replace(Long matchId, PollingPhase phase, Supplier<ScheduledFuture<?>> taskStarter);

    void cancel(Long matchId);

    Optional<PollingPhase> phaseOf(Long matchId);
}
