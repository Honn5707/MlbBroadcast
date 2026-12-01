package com.statsapisim.game;

public record Score(int home, int away) {

    public static final Score ZERO = new Score(0, 0);

    public Score plus(TeamSide side, int runs){
        return side == TeamSide.HOME ? new Score(home + runs, away) : new Score(home, away + runs);
    }

    public GameResult result(){
        if(home > away) return GameResult.HOME;
        if(away > home) return GameResult.VISIT;
        return GameResult.NONE;
    }
}
