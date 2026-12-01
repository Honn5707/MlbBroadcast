package com.statsapisim.response;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

//경기 시작 시각(UTC) 기준 날짜 필드 (C-7)
final class DateFields {

    private DateFields() {
    }

    //06~18시(UTC)는 day
    static String dayNight(Instant start){
        int hour = start.atZone(ZoneOffset.UTC).getHour();
        return hour >= 6 && hour < 18 ? "day" : "night";
    }

    //"1:10" 형식 (12시간제)
    static String time(Instant start){
        ZonedDateTime t = start.atZone(ZoneOffset.UTC);
        int hour = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
        return hour + ":" + String.format("%02d", t.getMinute());
    }

    static String ampm(Instant start){
        return start.atZone(ZoneOffset.UTC).getHour() < 12 ? "AM" : "PM";
    }
}
