package com.statsapisim.roster;

//홈 NYM(121). 녹화본(823570) 타순 중 PlayerMaster에 있는 선수, 없으면 시드의 같은 팀 선수로 보충
public enum HomePlayer implements SimPlayer {
    HOME_1(596019, 11, Position.SS, 0, 596019),      //Lindor
    HOME_2(665742, 12, Position.LF, 1, 665742),      //Soto
    HOME_3(666182, 13, Position.THIRD, 2, 666182),   //Bichette
    HOME_4(668901, 14, Position.FIRST, 3, 668901),   //Vientos
    HOME_5(701807, 15, Position.RF, 4, 701807),      //Benge
    HOME_6(543760, 16, Position.SECOND, 5, 543760),  //Semien
    HOME_7(682626, 17, Position.C, 6, 682626),       //Alvarez
    HOME_8(805999, 18, Position.CF, 7, 805999),      //Ewing
    HOME_9(593871, 19, Position.DH, 8, 666624),      //보충: Polanco (NYM DH 코드 최소 ID). 틀은 녹화본 9번 Morel(대타)
    HOME_P(804636, 20, Position.P, -1, 804636);      //선발 투수 Tong

    private final int id;
    private final int number;
    private final Position position;
    private final int battingSlot;
    private final int templateId;

    HomePlayer(int id, int number, Position position, int battingSlot, int templateId){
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
    @Override public SimTeam team(){ return SimTeam.HOME; }
}
