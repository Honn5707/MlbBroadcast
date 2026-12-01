package com.statsapisim.response;

import com.statsapisim.game.GameSimulator;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ResponseReproducibilityTest {

    @Test
    void 같은_시드와_같은_Clock이면_응답_JSON이_같다() {
        Fixtures.TestClock clockA = new Fixtures.TestClock(Fixtures.CREATED);
        Fixtures.TestClock clockB = new Fixtures.TestClock(Fixtures.CREATED);
        //경기를 각각 따로 시뮬레이션
        GameResponses a = Fixtures.responses(clockA, GameSimulator.simulate(Fixtures.config()));
        GameResponses b = Fixtures.responses(clockB, GameSimulator.simulate(Fixtures.config()));
        LocalDate date = LocalDate.parse("2026-12-01");

        for(Instant instant : List.of(Fixtures.START.minusSeconds(1), Fixtures.START, Fixtures.pitch(37), Fixtures.pitch(150), Fixtures.pitch(1000))){
            clockA.now = instant;
            clockB.now = instant;
            GameView va = a.view(), vb = b.view();
            assertThat(a.json(a.schedule(va, date))).isEqualTo(b.json(b.schedule(vb, date)));
            assertThat(a.json(a.playByPlay(va))).isEqualTo(b.json(b.playByPlay(vb)));
            assertThat(a.json(a.boxscore(va))).isEqualTo(b.json(b.boxscore(vb)));
            assertThat(a.json(a.linescore(va))).isEqualTo(b.json(b.linescore(vb)));
            assertThat(a.json(a.live(va))).isEqualTo(b.json(b.live(vb)));
        }
    }
}
