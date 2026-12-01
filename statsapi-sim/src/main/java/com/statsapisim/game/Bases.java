package com.statsapisim.game;

import java.util.ArrayList;
import java.util.List;

//주자 상태. 값은 공격 팀 타순 슬롯(0~8), 비어 있으면 null
public record Bases(Integer first, Integer second, Integer third) {

    public static final Bases EMPTY = new Bases(null, null, null);

    public boolean isEmpty(){
        return first == null && second == null && third == null;
    }

    //홈런 시 득점하는 주자 순서(3루 -> 2루 -> 1루)
    List<Integer> runnersFromThird(){
        List<Integer> runners = new ArrayList<>();
        if(third != null) runners.add(third);
        if(second != null) runners.add(second);
        if(first != null) runners.add(first);
        return runners;
    }
}
