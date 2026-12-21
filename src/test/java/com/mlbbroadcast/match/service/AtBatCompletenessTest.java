package com.mlbbroadcast.match.service;

import com.mlbbroadcast.external.mlbStatus.dto.allPlays.About;
import com.mlbbroadcast.external.mlbStatus.dto.allPlays.AllPlays;
import com.mlbbroadcast.external.mlbStatus.dto.allPlays.AllPlaysResponse;
import com.mlbbroadcast.external.mlbStatus.dto.allPlays.Count;
import com.mlbbroadcast.external.mlbStatus.dto.allPlays.Result;
import com.mlbbroadcast.match.service.AtBatCompleteness.Saved;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

//FINAL 확정 전 타석 완전성 검사. 기준 경기: 타석 0~9, 마지막 타석 9회 초 3아웃, 홈 3 : 원정 1
class AtBatCompletenessTest {

    static final Saved ALL_SAVED = new Saved(10, 0, 9);

    private static AllPlays play(int index, boolean top, int outs, int home, int away) {
        return new AllPlays(new Result("d", null, null, home, away), null, null, new About(9, index, top, true),
                new Count(outs, 0, 0), index, null, List.of(), null);
    }

    private static AllPlaysResponse game(int size, AllPlays last, Integer currentIndex) {
        List<AllPlays> plays = IntStream.range(0, size).mapToObj(i -> i == size - 1 ? last : play(i, true, 0, 0, 0)).toList();
        return new AllPlaysResponse(plays, currentIndex == null ? null : play(currentIndex, true, 0, 0, 0));
    }

    private static List<String> check(AllPlaysResponse response, Saved saved) {
        return AtBatCompleteness.problems(response, saved, 3, 1);
    }

    @Test
    @DisplayName("모두 저장되고 3아웃으로 끝났으면 문제 없음")
    void complete() {
        assertThat(check(game(10, play(9, true, 3, 3, 1), 9), ALL_SAVED)).isEmpty();
    }

    @Test
    @DisplayName("끝내기: 말 공격에서 홈팀이 앞서면 3아웃이 아니어도 정상")
    void walkOff() {
        assertThat(check(game(10, play(9, false, 1, 3, 1), 9), ALL_SAVED)).isEmpty();
    }

    @Test
    @DisplayName("3아웃도 끝내기도 아닌 종료 (초 공격 중 홈 리드 포함)")
    void impossibleEnding() {
        assertThat(check(game(10, play(9, true, 2, 3, 1), 9), ALL_SAVED)).singleElement().asString().contains("3아웃");
        assertThat(AtBatCompleteness.problems(game(10, play(9, false, 2, 1, 3), 9), ALL_SAVED, 1, 3)).singleElement().asString().contains("3아웃");
    }

    @Test
    @DisplayName("타석 목록이 없거나 비어 있음 (f6)")
    void emptyPlays() {
        assertThat(check(null, ALL_SAVED)).hasSize(1);
        assertThat(check(new AllPlaysResponse(null, play(9, true, 3, 3, 1)), ALL_SAVED)).hasSize(1);
        assertThat(check(new AllPlaysResponse(List.of(), null), ALL_SAVED)).hasSize(1);
    }

    @Test
    @DisplayName("이닝 경계에서 잘려 3아웃/점수는 맞아도, 현재 타석보다 짧으면 잡아낸다")
    void truncatedPlays() {
        assertThat(check(game(10, play(9, true, 3, 3, 1), 12), ALL_SAVED)).singleElement().asString().contains("현재 타석");
        assertThat(check(game(10, play(9, true, 3, 3, 1), null), ALL_SAVED)).singleElement().asString().contains("현재 타석");
    }

    @Test
    @DisplayName("DB 저장 누락: 중간, 처음, 끝, 전부")
    void missingRows() {
        AllPlaysResponse response = game(10, play(9, true, 3, 3, 1), 9);
        for (Saved saved : List.of(new Saved(9, 0, 9), new Saved(9, 1, 9), new Saved(9, 0, 8), new Saved(0, null, null)))
            assertThat(check(response, saved)).singleElement().asString().contains("저장된 타석");
    }

    @Test
    @DisplayName("마지막 타석 점수와 최종 점수가 다르거나 없음")
    void scoreMismatch() {
        assertThat(check(game(10, play(9, true, 3, 2, 1), 9), ALL_SAVED)).singleElement().asString().contains("점수");
    }

    @Test
    @DisplayName("실제 녹화 경기(2026-09-20 PHI 7:2 NYM, 79타석)는 통과한다")
    void recordedGame() throws Exception {
        AllPlaysResponse recorded = JsonMapper.builder().build()
                .readValue(Files.readString(Path.of("statsapi-sim/src/main/resources/recorded/playByPlay.json")), AllPlaysResponse.class);
        assertThat(AtBatCompleteness.problems(recorded, new Saved(79, 0, 78), 2, 7)).isEmpty();
    }
}
