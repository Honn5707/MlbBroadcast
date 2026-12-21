package com.mlbbroadcast.match.service;

import com.mlbbroadcast.external.mlbStatus.dto.allPlays.AllPlays;
import com.mlbbroadcast.external.mlbStatus.dto.allPlays.AllPlaysResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

//FINAL 확정 직전 타석 완전성 검사 (docs/design/MatchSystem 6장). 문제가 없으면 빈 목록
//FINAL 이후에는 타석을 보완하지 않으므로, 빠진 채 확정되는 것을 막음
final class AtBatCompleteness {

    //match_play_log 집계 결과. 저장된 타석이 없으면 first/last는 null
    record Saved(long count, Integer first, Integer last) {}

    private AtBatCompleteness() {
    }

    static List<String> problems(AllPlaysResponse response, Saved saved, int homeRuns, int awayRuns){
        if(response == null || response.allPlays() == null || response.allPlays().isEmpty()) return List.of("타석 목록이 비어 있음");
        List<String> problems = new ArrayList<>();
        AllPlays last = response.allPlays().getLast();
        Integer lastIndex = last.atBatIndex();
        if(lastIndex == null) return List.of("마지막 타석 번호가 없음");

        //1) DB: 0부터 마지막 타석까지 빠짐없이 저장되었는지
        if(saved.count() != lastIndex + 1L || !Objects.equals(saved.first(), 0) || !Objects.equals(saved.last(), lastIndex))
            problems.add("저장된 타석이 응답과 다름(저장 " + saved.count() + "개, " + saved.first() + "~" + saved.last() + ", 응답 마지막 " + lastIndex + ")");

        //2) 타석 목록이 현재 타석보다 짧게 잘리지 않았는지
        Integer current = response.currentPlay() == null ? null : response.currentPlay().atBatIndex();
        if(!lastIndex.equals(current)) problems.add("타석 목록의 마지막(" + lastIndex + ")과 현재 타석(" + current + ")이 다름");

        //3) 마지막 타석 직후 점수 = 최종 점수
        Integer home = last.result() == null ? null : last.result().homeScore();
        Integer away = last.result() == null ? null : last.result().awayScore();
        if(!Objects.equals(home, homeRuns) || !Objects.equals(away, awayRuns))
            problems.add("마지막 타석 점수(홈 " + home + ", 원정 " + away + ")와 최종 점수(홈 " + homeRuns + ", 원정 " + awayRuns + ")가 다름");

        //4) 경기가 끝날 수 있는 타석인지: 3아웃이거나 말 공격에서 홈팀이 앞섬(끝내기). 콜드게임은 해당하지 않을 수 있어 보류 한도로 처리
        boolean threeOuts = last.count() != null && Objects.equals(last.count().outs(), 3);
        boolean walkOff = last.about() != null && Boolean.FALSE.equals(last.about().isTopInning()) && homeRuns > awayRuns;
        if(!threeOuts && !walkOff) problems.add("마지막 타석이 3아웃도 끝내기도 아님");
        return problems;
    }
}
