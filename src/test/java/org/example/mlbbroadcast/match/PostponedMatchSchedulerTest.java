package org.example.mlbbroadcast.match;

import com.mlbbroadcast.match.PostponedMatchScheduler;
import com.mlbbroadcast.match.event.MatchCanceledEvent;
import com.mlbbroadcast.match.polling.InMemoryJobLock;
import com.mlbbroadcast.match.service.PostponedMatchService;
import com.mlbbroadcast.match.service.SaveMatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.TaskScheduler;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PostponedMatchSchedulerTest {
    static final Instant NOW = Instant.parse("2026-04-02T20:10:00Z");
    static final LocalDate LAST_DATE = LocalDate.of(2026, 4, 15); //일일 동기화와 같은 범위: 오늘 + 13일

    @Mock PostponedMatchService postponedMatchService;
    @Mock SaveMatchService saveMatchService;
    @Mock TaskScheduler taskScheduler;
    PostponedMatchScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new PostponedMatchScheduler(postponedMatchService, saveMatchService, taskScheduler, new InMemoryJobLock(), new MutableClock(NOW));
    }

    @Test
    @DisplayName("경기가 취소되면 1분 뒤에 확인을 예약하고, 실행되면 대상 경기의 일정을 조회한다")
    void lookupAfterCancel() {
        when(postponedMatchService.findLookupTargets()).thenReturn(List.of(824621));

        scheduler.onMatchCanceled(new MatchCanceledEvent(1L));

        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(task.capture(), eq(NOW.plusSeconds(60)));
        verifyNoInteractions(saveMatchService);
        task.getValue().run();
        verify(saveMatchService).syncPostponedGame(824621, LAST_DATE);
    }

    @Test
    @DisplayName("한 경기의 조회가 실패해도 나머지 경기는 계속 확인한다")
    void continueAfterFailure() {
        when(postponedMatchService.findLookupTargets()).thenReturn(List.of(1, 2));
        doThrow(new IllegalStateException("api")).when(saveMatchService).syncPostponedGame(1, LAST_DATE);

        scheduler.lookup();

        verify(saveMatchService).syncPostponedGame(2, LAST_DATE);
    }
}
