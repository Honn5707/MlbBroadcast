package com.mlbbroadcast.match;

import com.mlbbroadcast.match.event.MatchCanceledEvent;
import com.mlbbroadcast.match.polling.JobLock;
import com.mlbbroadcast.match.service.PostponedMatchService;
import com.mlbbroadcast.match.service.SaveMatchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;

//취소된 경기가 새 날짜로 다시 열리는지 확인: 취소 1분 뒤 + 1시간마다
//(하루 한 번인 일정 동기화만으로는, 다음 날 바로 열리는 경기를 시작 전에 등록하지 못할 수 있음)
@Slf4j
@Component
@RequiredArgsConstructor
public class PostponedMatchScheduler {
    private static final String JOB = "postponed-match-lookup";
    private static final Duration DELAY_AFTER_CANCEL = Duration.ofMinutes(1);
    //일일 일정 동기화와 같은 범위 (오늘부터 13일 뒤까지). 더 늦은 날짜는 범위에 들어올 때 일일 동기화가 등록
    private static final int LAST_DAY_OFFSET = 13;

    private final PostponedMatchService postponedMatchService;
    private final SaveMatchService saveMatchService;
    private final TaskScheduler taskScheduler;
    private final JobLock jobLock;
    private final Clock clock;

    @EventListener
    public void onMatchCanceled(MatchCanceledEvent event){
        taskScheduler.schedule(this::lookup, clock.instant().plus(DELAY_AFTER_CANCEL));
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    public void lookup(){
        jobLock.runExclusively(JOB, () -> postponedMatchService.findLookupTargets().forEach(this::sync));
    }

    //한 경기가 실패해도 나머지는 계속. 실패한 경기는 다음 확인에서 다시 시도
    private void sync(int gamePk){
        try {
            saveMatchService.syncPostponedGame(gamePk, LocalDate.now(clock.withZone(ZoneOffset.UTC)).plusDays(LAST_DAY_OFFSET));
        } catch (RuntimeException e) {
            log.error("연기 경기 확인 실패(다음 확인에서 재시도): gamePk={}", gamePk, e);
        }
    }
}
