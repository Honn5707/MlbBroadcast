package com.mlbbroadcast.mission;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.IsoFields;

//미션을 다시 받을 수 있는 주기. 초기에는 DAILY, ACHIEVEMENT만 사용
public enum MissionType {
    DAILY, WEEKLY, MONTHLY, ACHIEVEMENT;

    //같은 기간의 중복 수령을 막는 값 (MissionLog UNIQUE). 값이 바뀌면 다시 받을 수 있음
    public String periodKey(LocalDate kstDate){
        return switch (this) {
            case DAILY -> kstDate.toString();
            //ISO 주 기준 연도: 2027-01-01 -> 2026-W53
            case WEEKLY -> "%d-W%02d".formatted(kstDate.get(IsoFields.WEEK_BASED_YEAR), kstDate.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
            case MONTHLY -> YearMonth.from(kstDate).toString();
            case ACHIEVEMENT -> "ONCE";
        };
    }
}
