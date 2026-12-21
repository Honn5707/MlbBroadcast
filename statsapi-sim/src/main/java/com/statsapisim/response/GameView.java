package com.statsapisim.response;

import com.statsapisim.game.AtBat;
import com.statsapisim.game.AtBatResult;
import com.statsapisim.game.Bases;
import com.statsapisim.game.GameResult;
import com.statsapisim.game.GameSnapshot;
import com.statsapisim.game.GameStatus;
import com.statsapisim.game.Pitch;
import com.statsapisim.game.Score;
import com.statsapisim.game.SimGame;
import com.statsapisim.game.TeamSide;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

//한 시각의 공개 상태. 5개 응답은 모두 이 값 하나로 생성 (엔드포인트별 상태 없음)
public final class GameView {

    //공개된 타석 (완료 타석 + 진행 중 타석). pitchesShown: 공개된 투구 수
    public record PlayView(AtBat atBat, int pitchesShown, boolean complete, long firstGlobalPitch) {
        public List<Pitch> pitches(){
            return atBat.pitches().subList(0, pitchesShown);
        }
    }

    //이닝별 한 팀의 기록
    public record HalfLine(int runs, int hits, int leftOnBase) {
    }

    public record InningLine(int inning, HalfLine away, HalfLine home) {
    }

    private final SimGame game;
    private final GameSnapshot snapshot;
    private final boolean canceled;
    private final Instant now;
    private final List<PlayView> plays;

    public GameView(SimGame game){
        this.game = game;
        this.now = game.clock().instant();
        //취소 후에는 취소 시각의 경기 내용에서 멈춤 (시작 시각에 취소되면 시작 전 상태 그대로)
        Instant cancelTime = game.cancelTime();
        this.canceled = cancelTime != null && !now.isBefore(cancelTime);
        this.snapshot = !canceled ? game.snapshotAt(now)
                : cancelTime.equals(game.startTime()) ? game.snapshotAt(cancelTime.minusNanos(1)) : game.snapshotAt(cancelTime);
        this.plays = buildPlays();
    }

    private List<PlayView> buildPlays(){
        List<PlayView> list = new ArrayList<>();
        if(snapshot.status() == GameStatus.SCHEDULED) return list;
        long globalPitch = 1;
        for(AtBat atBat : snapshot.completedAtBats()){
            list.add(new PlayView(atBat, atBat.pitches().size(), true, globalPitch));
            globalPitch += atBat.pitches().size();
        }
        if(snapshot.status() == GameStatus.LIVE){
            list.add(new PlayView(snapshot.currentAtBat(), snapshot.currentPitchesThrown(), false, globalPitch));
        }
        return list;
    }

    public SimGame game(){ return game; }
    public Instant now(){ return now; }
    //경기 진행 상태 (취소 여부와 별개)
    public GameStatus status(){ return snapshot.status(); }
    public boolean canceled(){ return canceled; }
    public Score score(){ return snapshot.score(); }
    public GameResult result(){ return snapshot.result(); }
    public List<PlayView> plays(){ return plays; }

    public PlayView currentPlay(){
        return plays.isEmpty() ? null : plays.getLast();
    }

    public List<PlayView> completedPlays(){
        return plays.stream().filter(PlayView::complete).toList();
    }

    //현재 이닝/초말 (시작 전: 1회 초, 종료: 마지막 타석의 이닝)
    public int inning(){
        PlayView current = currentPlay();
        return current == null ? 1 : current.atBat().inning();
    }

    public boolean isTopInning(){
        PlayView current = currentPlay();
        return current == null || current.atBat().isTopInning();
    }

    public TeamSide battingSide(){
        return isTopInning() ? TeamSide.AWAY : TeamSide.HOME;
    }

    //현재 아웃 (진행 중이면 타석 시작 전 아웃, 종료면 마지막 타석 직후 아웃)
    public int outs(){
        PlayView current = currentPlay();
        if(current == null) return 0;
        return current.complete() ? current.atBat().outsAfter() : current.atBat().outsBefore();
    }

    public int balls(){
        Pitch last = lastShownPitch();
        return last == null ? 0 : last.balls();
    }

    public int strikes(){
        Pitch last = lastShownPitch();
        return last == null ? 0 : last.strikes();
    }

    private Pitch lastShownPitch(){
        PlayView current = currentPlay();
        if(current == null || current.pitchesShown() == 0) return null;
        return current.pitches().getLast();
    }

    public Bases bases(){
        PlayView current = currentPlay();
        if(current == null) return Bases.EMPTY;
        return current.complete() ? current.atBat().basesAfter() : current.atBat().basesBefore();
    }

    //현재 타자 타순 slot (종료면 마지막 타자 다음 slot)
    public int currentBatterSlot(){
        PlayView current = currentPlay();
        if(current == null) return 0;
        return current.complete() ? (current.atBat().batterSlot() + 1) % 9 : current.atBat().batterSlot();
    }

    //해당 팀의 다음 타자 slot (공격 중이 아니면, 그 팀이 마지막으로 친 타자 다음)
    public int dueUpSlot(TeamSide side){
        if(side == battingSide()) return currentBatterSlot();
        for(int i = completedPlays().size() - 1; i >= 0; i--){
            AtBat atBat = completedPlays().get(i).atBat();
            if(atBat.battingTeam() == side) return (atBat.batterSlot() + 1) % 9;
        }
        return 0;
    }

    //이닝별 기록 (완료 타석 기준). 잔루는 3아웃으로 끝난 초/말에서만 계산
    public List<InningLine> innings(){
        List<InningLine> lines = new ArrayList<>();
        if(status() == GameStatus.SCHEDULED) return lines;
        for(int inning = 1; inning <= inning(); inning++){
            lines.add(new InningLine(inning, half(inning, true), half(inning, false)));
        }
        return lines;
    }

    private HalfLine half(int inning, boolean top){
        int runs = 0, hits = 0, lob = 0;
        for(PlayView play : completedPlays()){
            AtBat atBat = play.atBat();
            if(atBat.inning() != inning || atBat.isTopInning() != top) continue;
            runs += atBat.runs();
            if(atBat.result() != AtBatResult.OUT) hits++;
            if(atBat.outsAfter() == 3) lob = countRunners(atBat.basesAfter());
        }
        return new HalfLine(runs, hits, lob);
    }

    public HalfLine total(TeamSide side){
        int runs = 0, hits = 0, lob = 0;
        for(InningLine line : innings()){
            HalfLine half = side == TeamSide.AWAY ? line.away() : line.home();
            runs += half.runs();
            hits += half.hits();
            lob += half.leftOnBase();
        }
        return new HalfLine(runs, hits, lob);
    }

    static int countRunners(Bases bases){
        int count = 0;
        if(bases.first() != null) count++;
        if(bases.second() != null) count++;
        if(bases.third() != null) count++;
        return count;
    }

    //투구가 공개되는 시각
    public Instant pitchTime(PlayView play, int pitchIndexInAtBat){
        return game.pitchTime(play.firstGlobalPitch() + pitchIndexInAtBat);
    }

    //타석 시작 시각 = 직전 투구 시각 (첫 타석은 경기 시작 시각)
    public Instant playStartTime(PlayView play){
        return game.pitchTime(play.firstGlobalPitch() - 1);
    }

    //타석 마지막 공개 시각 (투구가 없으면 시작 시각)
    public Instant playEndTime(PlayView play){
        return play.pitchesShown() == 0 ? playStartTime(play) : pitchTime(play, play.pitchesShown() - 1);
    }
}
