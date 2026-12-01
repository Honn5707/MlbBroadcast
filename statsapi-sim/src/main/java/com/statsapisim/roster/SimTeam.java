package com.statsapisim.roster;

import com.statsapisim.game.TeamSide;

import java.util.Arrays;
import java.util.List;

//가상 경기 팀 (TeamMaster.external_id)
public enum SimTeam {
    AWAY(143, "Philadelphia Phillies", TeamSide.AWAY),
    HOME(121, "New York Mets", TeamSide.HOME);

    private final int id;
    private final String teamName;
    private final TeamSide side;

    SimTeam(int id, String teamName, TeamSide side){
        this.id = id;
        this.teamName = teamName;
        this.side = side;
    }

    public int id(){ return id; }
    public String teamName(){ return teamName; }
    public TeamSide side(){ return side; }
    public String link(){ return "/api/v1/teams/" + id; }
    //recorded JSON의 teams.{away,home} 키
    public String key(){ return this == AWAY ? "away" : "home"; }

    public static SimTeam of(TeamSide side){
        return side == TeamSide.AWAY ? AWAY : HOME;
    }

    public SimTeam opponent(){
        return this == AWAY ? HOME : AWAY;
    }

    public List<SimPlayer> players(){
        return this == AWAY ? Arrays.asList(AwayPlayer.values()) : Arrays.asList(HomePlayer.values());
    }

    //타순 slot(0~8)의 타자
    public SimPlayer batter(int slot){
        return players().stream().filter(p -> p.battingSlot() == slot).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("타순 없음: " + slot));
    }

    public List<SimPlayer> lineup(){
        return players().stream().filter(p -> p.battingSlot() >= 0)
                .sorted((a, b) -> Integer.compare(a.battingSlot(), b.battingSlot())).toList();
    }

    public SimPlayer pitcher(){
        return players().stream().filter(p -> p.position() == com.statsapisim.roster.Position.P).findFirst().orElseThrow();
    }

    //수비 포지션의 선수 (투수 포함, DH는 수비하지 않음)
    public SimPlayer fielder(Position position){
        return players().stream().filter(p -> p.position() == position).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("포지션 없음: " + position));
    }
}
