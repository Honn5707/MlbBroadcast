package com.statsapisim.roster;

//원정 PHI(143). 녹화본(823570) 타순 중 PlayerMaster에 있는 선수, 없으면 시드의 같은 팀 선수로 보충
//보충 규칙: 같은 포지션 코드 중 external_id 최소, 없으면 비투수 중 external_id 최소
public enum AwayPlayer implements SimPlayer {
    AWAY_1(656941, 1, Position.DH, 0, 656941),       //Schwarber
    AWAY_2(607208, 2, Position.SS, 1, 607208),       //Turner
    AWAY_3(656537, 3, Position.RF, 2, 656537),       //Hill
    AWAY_4(665561, 4, Position.SECOND, 3, 650333),   //보충: Marchán (PHI 2B 코드 선수 없음 -> 비투수 최소 ID). 틀은 녹화본 4번 Arraez
    AWAY_5(547180, 5, Position.FIRST, 4, 664761),    //보충: Harper (PHI 1B 코드 최소 ID). 틀은 녹화본 5번 Bohm
    AWAY_6(681082, 6, Position.THIRD, 5, 681082),    //Stott
    AWAY_7(669016, 7, Position.LF, 6, 669016),       //Marsh
    AWAY_8(592663, 8, Position.C, 7, 592663),        //Realmuto
    AWAY_9(702222, 9, Position.CF, 8, 702222),       //Crawford
    AWAY_P(650911, 10, Position.P, -1, 650911);      //선발 투수 Sánchez

    private final int id;
    private final int number;
    private final Position position;
    private final int battingSlot;
    private final int templateId;

    AwayPlayer(int id, int number, Position position, int battingSlot, int templateId){
        this.id = id;
        this.number = number;
        this.position = position;
        this.battingSlot = battingSlot;
        this.templateId = templateId;
    }

    @Override public int id(){ return id; }
    @Override public int number(){ return number; }
    @Override public Position position(){ return position; }
    @Override public int battingSlot(){ return battingSlot; }
    @Override public int templateId(){ return templateId; }
    @Override public SimTeam team(){ return SimTeam.AWAY; }
}
