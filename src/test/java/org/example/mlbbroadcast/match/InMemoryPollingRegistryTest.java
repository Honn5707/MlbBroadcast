package org.example.mlbbroadcast.match;

import com.mlbbroadcast.match.polling.InMemoryPollingRegistry;
import com.mlbbroadcast.match.polling.PollingPhase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class InMemoryPollingRegistryTest {
    final InMemoryPollingRegistry registry = new InMemoryPollingRegistry();

    @Test
    @DisplayName("[10-2] 같은 matchId를 두 번 등록하면 두 번째는 거부되고 작업도 시작되지 않는다")
    void rejectDuplicate() {
        AtomicInteger started = new AtomicInteger();

        assertThat(registry.register(777L, PollingPhase.STATUS, () -> { started.incrementAndGet(); return mock(ScheduledFuture.class); })).isTrue();
        assertThat(registry.register(777L, PollingPhase.WAITING_START, () -> { started.incrementAndGet(); return mock(ScheduledFuture.class); })).isFalse();

        assertThat(started).hasValue(1);
        assertThat(registry.phaseOf(777L)).contains(PollingPhase.STATUS);
    }

    @Test
    @DisplayName("단계 전환(replace) 시 이전 작업을 취소하고 새 작업으로 교체한다")
    void replace() {
        ScheduledFuture<?> status = mock(ScheduledFuture.class);
        ScheduledFuture<?> live = mock(ScheduledFuture.class);
        registry.register(777L, PollingPhase.STATUS, () -> status);

        registry.replace(777L, PollingPhase.LIVE_PLAY, () -> live);

        verify(status).cancel(false);
        verify(live, never()).cancel(false);
        assertThat(registry.phaseOf(777L)).contains(PollingPhase.LIVE_PLAY);
    }

    @Test
    @DisplayName("취소하면 작업이 취소되고 다시 등록할 수 있다")
    void cancelThenRegister() {
        ScheduledFuture<?> future = mock(ScheduledFuture.class);
        registry.register(777L, PollingPhase.STATUS, () -> future);

        registry.cancel(777L);

        verify(future).cancel(false);
        assertThat(registry.phaseOf(777L)).isEmpty();
        assertThat(registry.register(777L, PollingPhase.STATUS, () -> mock(ScheduledFuture.class))).isTrue();
    }

    @Test
    @DisplayName("다른 matchId는 서로 영향을 주지 않는다")
    void independentKeys() {
        assertThat(registry.register(1L, PollingPhase.STATUS, () -> mock(ScheduledFuture.class))).isTrue();
        assertThat(registry.register(2L, PollingPhase.STATUS, () -> mock(ScheduledFuture.class))).isTrue();
    }
}
