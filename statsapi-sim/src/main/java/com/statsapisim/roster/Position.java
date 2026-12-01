package com.statsapisim.roster;

//MLB position 객체 값 (녹화본 boxscore의 position 객체와 동일한 code/name/type/abbreviation)
public enum Position {
    P("1", "Pitcher", "Pitcher", "P"),
    C("2", "Catcher", "Catcher", "C"),
    FIRST("3", "First Base", "Infielder", "1B"),
    SECOND("4", "Second Base", "Infielder", "2B"),
    THIRD("5", "Third Base", "Infielder", "3B"),
    SS("6", "Shortstop", "Infielder", "SS"),
    LF("7", "Outfielder", "Outfielder", "LF"),
    CF("8", "Outfielder", "Outfielder", "CF"),
    RF("9", "Outfielder", "Outfielder", "RF"),
    DH("10", "Designated Hitter", "Hitter", "DH");

    private final String code;
    private final String positionName;
    private final String type;
    private final String abbreviation;

    Position(String code, String positionName, String type, String abbreviation){
        this.code = code;
        this.positionName = positionName;
        this.type = type;
        this.abbreviation = abbreviation;
    }

    public String code(){ return code; }
    public String positionName(){ return positionName; }
    public String type(){ return type; }
    public String abbreviation(){ return abbreviation; }
}
