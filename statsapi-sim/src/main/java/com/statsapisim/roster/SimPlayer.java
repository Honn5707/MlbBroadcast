package com.statsapisim.roster;

//가상 경기 선수
//id: PlayerMaster.external_id, number: 응답에 쓰는 이름(숫자), battingSlot: 타순 0~8 (투수는 -1)
//templateId: 응답 틀로 쓰는 녹화본 선수 (같은 타순 / 선발 투수)
public interface SimPlayer {
    int id();
    int number();
    Position position();
    int battingSlot();
    int templateId();
    SimTeam team();

    default String displayName(){
        return String.valueOf(number());
    }
}
