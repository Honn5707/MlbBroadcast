package com.mlbbroadcast.match.service;


import com.mlbbroadcast.configuration.DefaultProperties;
import com.mlbbroadcast.external.mlbStatus.MlbApiClient;
import com.mlbbroadcast.external.mlbStatus.dto.currentPlays.CurrentPlay;
import com.mlbbroadcast.external.mlbStatus.dto.currentPlays.CurrentPlayResponse;
import com.mlbbroadcast.external.mlbStatus.retry.MlbApiRetryExecutor;
import com.mlbbroadcast.match.entities.Matches;
import com.mlbbroadcast.match.enums.MatchStatus;
import com.mlbbroadcast.match.event.MatchCanceledEvent;
import com.mlbbroadcast.match.event.MatchEndedPollingEvent;
import com.mlbbroadcast.match.event.MatchFinalizedEvent;
import com.mlbbroadcast.match.event.MatchStartedEvent;
import com.mlbbroadcast.match.event.MatchStatusPollingEvent;
import com.mlbbroadcast.match.repositories.MatchesRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

//경기 폴링 흐름 담당 (docs/design/MatchSystem 5, 6장)
//외부 API 호출이 많아 트랜잭션을 걸지 않고, 상태 변경은 MatchStatusService 트랜잭션에서 처리 후 이벤트 발행
@Slf4j
@Service
@RequiredArgsConstructor
public class TotalMatchService {
    private static final String LIVE_DESTINATION_PREFIX = "/topic/matches/";

    private final MlbApiClient mlbApiClient;
    private final DefaultProperties properties;
    private final SimpMessagingTemplate messagingTemplate;
    private final MatchesRepository matchesRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final SaveMatchService saveMatchService;
    private final MatchStatusService matchStatusService;
    private final MlbApiRetryExecutor retryExecutor;
    private final Clock clock;

    //10초 폴링 캐시 (메모리, 재시작 시 유실되어도 됨). 마지막으로 내용이 바뀐 시각을 함께 보관
    private record CachedPlay(CurrentPlay play, Instant changedAt) {}
    private final Map<Long, CachedPlay> currentPlayCache = new ConcurrentHashMap<>();
    //FINAL 응답이지만 타석이 완전하지 않아 확정을 보류 중인 경기. since: 저장된 타석 수가 마지막으로 늘어난 시각 (메모리, 재시작하면 다시 셈)
    private record FinalHold(long savedAtBats, Instant since) {}
    private final Map<Long, FinalHold> finalHolds = new ConcurrentHashMap<>();


    //날짜별로 재시도 정책 적용. 하루가 실패해도 나머지 날짜는 계속 저장
    //MLB 일정 API의 date는 미국 현지 날짜(officialDate)라, UTC 오늘 새벽에 시작하는 경기는 미국 기준 전날 일정에 들어 있음
    //(예: 2026-10-12T00:00Z 경기 = officialDate 2026-10-11) -> 전날부터 조회해야 누락되지 않음
    public void updateScheduleListForMatch(LocalDate utcToday){
        for(int i = -1; i < 14; i++) {
            LocalDate targetDate = utcToday.plusDays(i);
            retryExecutor.execute("schedule-sync:" + targetDate, () -> saveMatchService.saveScheduledMatches(targetDate));
        }
    }

    //STATUS 폴링: 시작 감지, 지연 대기, 재시작 따라잡기에서 공통으로 사용
    public void checkMatchStatus(Long matchId, int gamePk){
        Matches match = matchesRepository.findById(matchId).orElse(null);
        if(match == null){
            log.error("경기를 찾을 수 없어 폴링을 종료합니다: matchId={}", matchId);
            eventPublisher.publishEvent(new MatchEndedPollingEvent(matchId, gamePk));
            return;
        }
        if(match.getMatchStatus().isTerminal()){
            endPolling(match);
            return;
        }

        MlbGameState state = fetchGameState(match.getGamePk());
        if(state == null){
            log.error("경기 상태를 정상적으로 받아오지 못했습니다: gamePk={}", match.getGamePk());
            return;
        }
        if(state.status() != MatchStatus.FINAL) finalHolds.remove(matchId);

        switch (state.status()){
            case LIVE -> onLive(match);
            case DELAYED -> onDelayed(match, false);
            case FINAL -> finalizeMatch(match, state);
            case CANCELED -> cancelMatch(match);
            default -> {
                //지연된 경기가 재개 전에 시작 전 상태(Preview)로 응답되어도 지연 한도를 계속 적용 (폴링만 끝나면 베팅이 묶임)
                if(match.getMatchStatus() == MatchStatus.DELAYED) onDelayed(match, false);
                //시작 전 상태가 계속되면 한도까지만 대기
                else cancelIfNotStarted(match);
            }
        }
    }


    //  실시간 타석 정보 데이터를 외부 API로부터 받아오는 메서드 (external.mlbstatus 디렉토리 참고)
    // 해당 로직은 스케쥴 경기시간동안 스케쥴러가 10초마다 폴링. ->타석 종료 시, 타석데이터를 덮어씀
    public void fetchCurrentPlayData(Long matchId, int gamePk){
        CurrentPlayResponse currentPlayResponse = mlbApiClient.getCurrentPlay(gamePk);
        CurrentPlay response = currentPlayResponse == null ? null : currentPlayResponse.currentPlay();

        if(response == null || response.atBatIndex() == null){
            log.info("타석데이터가 존재하지 않는 상태입니다: gamePk={}", gamePk);
            return;
        }
        CachedPlay cached = currentPlayCache.get(matchId);
        CurrentPlay cachedPlay = cached == null ? null : cached.play();

        //캐시가 없으면(재시작 직후) DB의 마지막 저장 타석 이후를 backfill, 타석이 바뀌었으면 직전 타석까지 저장
        if(cachedPlay == null || cachedPlay.atBatIndex() == null || cachedPlay.atBatIndex() < response.atBatIndex()){
            //저장이 실패해도 전송과 종료 감지는 계속. 저장하지 못한 타석은 다음 타석 변경 또는 종료 확정 때 다시 저장
            saveAtBatSafely(matchId, gamePk);
        }
        //종료 응답 이후 새 타석이 시작되면(종료 번복) 확정 보류 시간을 다시 셈
        if(cachedPlay != null && cachedPlay.atBatIndex() != null && cachedPlay.atBatIndex() < response.atBatIndex()) finalHolds.remove(matchId);
        //이전데이터와 다른 데이터를 응답받았을 경우 캐시 갱신 후 웹소켓 전송
        if(!response.equals(cachedPlay)){
            log.info("실시간 타석데이터를 전송하였습니다: gamePk= {} ",gamePk);
            currentPlayCache.put(matchId, new CachedPlay(response, clock.instant()));
            messagingTemplate.convertAndSend(LIVE_DESTINATION_PREFIX + matchId, response);
            return;
        }

        //일정 시간 타석 갱신이 없으면 status 재확인 (종료 판정이 아니라 재확인 트리거)
        if(Duration.between(cached.changedAt(), clock.instant()).compareTo(properties.getCurrentPlay().getGameStatusCheckInterval()) < 0) return;

        Matches match = matchesRepository.findById(matchId).orElse(null);
        MlbGameState state = fetchGameState(gamePk);
        if(match == null || state == null) return;
        if(state.status() != MatchStatus.FINAL) finalHolds.remove(matchId);

        switch (state.status()){
            case FINAL -> finalizeMatch(match, state);
            //타석 폴링을 멈추고 status만 반복 조회
            case DELAYED -> onDelayed(match, true);
            case CANCELED -> cancelMatch(match);
            default -> {
                //LIVE 유지: 다음 주기에 다시 확인
            }
        }
    }

    //LIVE 진입. 첫 시작이면 수비/라인업 저장, 지연·재시작 후 복귀면 현재 타석까지 저장 후 타석 폴링 재개
    private void onLive(Matches match){
        boolean resumed = match.getRealStartedTime() != null;
        MatchStatusService.Transition transition = matchStatusService.changeStatus(match.getId(), MatchStatus.LIVE, now());
        if(transition.outcome() == MatchStatusService.Outcome.REJECTED || transition.outcome() == MatchStatusService.Outcome.NOT_FOUND) return;

        if(resumed) saveAtBatSafely(match.getId(), match.getGamePk());
        else openMatch(match.getId(), match.getGamePk());
        eventPublisher.publishEvent(new MatchStartedEvent(match.getId(), match.getGamePk()));
    }

    //경기가 시작되면 수비/라인업을 1회 저장. 실패는 재시도 예약으로 처리되어 중계 시작을 막지 않음
    private void openMatch(Long matchId, int gamePk){
        retryExecutor.execute("defense-location:" + matchId, () -> saveMatchService.saveDefenseLocationToRedis(matchId, gamePk));
        retryExecutor.execute("line-up:" + matchId, () -> saveMatchService.saveBattingOrderLineUp(matchId));
    }

    //DELAYED: 재개될 때까지 status 반복 조회. 한도(24시간) 안에 재개되지 않으면 취소 처리 -> 베팅 전액 환불
    //(2023~2026년 중단 후 다음 날 재개된 12경기 모두 지연 시작 후 21시간 안에 재개됨)
    private void onDelayed(Matches match, boolean fromLivePolling){
        MatchStatusService.Transition transition = matchStatusService.changeStatus(match.getId(), MatchStatus.DELAYED, now());
        if(transition.outcome() == MatchStatusService.Outcome.REJECTED || transition.outcome() == MatchStatusService.Outcome.NOT_FOUND) return;

        Matches updated = transition.match();
        Duration limit = updated.getRealStartedTime() == null
                ? properties.getPlayInfo().getDelayBeforeStartLimit()
                : properties.getPlayInfo().getDelayInGameLimit();

        if(now().isAfter(updated.getDelayedSince().plus(limit))){
            log.warn("지연 한도({}) 안에 재개되지 않아 취소 처리: matchId={}, 지연 시작={}", limit, match.getId(), updated.getDelayedSince());
            cancelMatch(updated);
            return;
        }
        if(fromLivePolling){
            log.info("경기 중 지연으로 타석 폴링 중단, status 폴링 전환: matchId={}", match.getId());
            eventPublisher.publishEvent(new MatchStatusPollingEvent(match.getId(), match.getGamePk()));
        }
    }

    //FINAL 확정: 1) 마지막 타석까지 저장 2) 점수·승리팀·종료시각·상태를 한 트랜잭션으로 저장 3) 커밋 후 이벤트
    private void finalizeMatch(Matches match, MlbGameState state){
        if(!state.hasScore()){
            log.error("FINAL 응답에 점수가 없어 확정을 보류합니다(다음 폴링에서 재시도): matchId={}", match.getId());
            return;
        }
        //타석이 빠진 채 확정되면 이후 보완할 수 없으므로, 저장 실패 시 확정을 보류하고 다음 폴링에서 재시도
        if(holdIncompleteFinal(match, finalProblems(match, state))) return;

        MatchStatusService.Transition transition = matchStatusService.finalizeMatch(match.getId(), state.homeRuns(), state.awayRuns(), now());
        if(transition.changed()) eventPublisher.publishEvent(new MatchFinalizedEvent(match.getId()));
        if(transition.outcome() != MatchStatusService.Outcome.REJECTED) endPolling(match);
    }

    //확정 전 문제 목록: 남은 타석 저장 + 완전성 검사. 저장/조회 실패도 문제로 보고 보류 한도를 적용 (무한 대기 방지)
    private List<String> finalProblems(Matches match, MlbGameState state){
        if(!saveAtBatSafely(match.getId(), match.getGamePk())) return List.of("타석 저장 실패");
        try {
            return saveMatchService.findAtBatProblems(match.getId(), match.getGamePk(), state.homeRuns(), state.awayRuns());
        } catch (Exception e) {
            log.error("타석 완전성 검사 실패: matchId={}", match.getId(), e);
            return List.of("타석 완전성 검사 실패");
        }
    }

    //문제가 있으면 true(확정 보류, 다음 폴링에서 재시도). 저장된 타석 수가 한도(기본 30분) 동안 늘지 않으면 ERROR 로그를 남기고 확정
    //(승패는 공식 최종 점수로 정해지므로 정산 금액에는 영향이 없고, 계속 보류하면 베팅이 PENDING에 묶임)
    private boolean holdIncompleteFinal(Matches match, List<String> problems){
        if(problems.isEmpty()) return false;

        Instant now = clock.instant();
        long saved = saveMatchService.countSavedAtBats(match.getId());
        FinalHold hold = finalHolds.compute(match.getId(),
                (id, previous) -> previous == null || saved > previous.savedAtBats() ? new FinalHold(saved, now) : previous);
        Duration limit = properties.getPlayInfo().getIncompleteFinalLimit();
        if(Duration.between(hold.since(), now).compareTo(limit) < 0){
            log.warn("타석이 완전하지 않아 FINAL 확정 보류(다음 폴링에서 재시도): matchId={}, 저장된 타석={}, 마지막 진전={}, 문제={}",
                    match.getId(), saved, hold.since(), problems);
            return true;
        }
        log.error("타석이 완전하지 않지만 보류 한도({})를 넘어 확정합니다. 타석 수동 확인 필요: matchId={}, gamePk={}, 저장된 타석={}, 문제={}",
                limit, match.getId(), match.getGamePk(), saved, problems);
        return false;
    }

    private void cancelMatch(Matches match){
        MatchStatusService.Transition transition = matchStatusService.changeStatus(match.getId(), MatchStatus.CANCELED, now());
        if(transition.changed()) eventPublisher.publishEvent(new MatchCanceledEvent(match.getId()));
        if(transition.outcome() != MatchStatusService.Outcome.REJECTED) endPolling(match);
    }

    //시작 시각이 지나고 한도(24시간)까지 시작 전 상태면 취소 처리 -> 베팅 전액 환불 (연기/취소 표시 없이 열리지 않은 경기)
    private void cancelIfNotStarted(Matches match){
        //이미 시작한 경기의 시작 전 응답은 역행이므로 무시하고 다음 폴링에서 다시 확인
        if(match.getMatchStatus() == MatchStatus.LIVE) return;
        Duration limit = properties.getPlayInfo().getMatchStartPollingLimit();
        if(now().isAfter(match.getScheduledStartedTime().plus(limit))){
            log.warn("시작 예정 시각에서 {} 안에 시작되지 않아 취소 처리: matchId={}, 시작 예정={}", limit, match.getId(), match.getScheduledStartedTime());
            cancelMatch(match);
        }
    }

    private boolean saveAtBatSafely(Long matchId, int gamePk){
        try {
            saveMatchService.saveAtBat(matchId, gamePk);
            return true;
        } catch (Exception e) {
            log.error("타석 저장 실패: matchId={}", matchId, e);
            return false;
        }
    }

    private void endPolling(Matches match){
        currentPlayCache.remove(match.getId());
        finalHolds.remove(match.getId());
        eventPublisher.publishEvent(new MatchEndedPollingEvent(match.getId(), match.getGamePk()));
    }

    private MlbGameState fetchGameState(int gamePk){
        return MlbGameState.from(mlbApiClient.getGameStatus(gamePk));
    }

    private LocalDateTime now(){
        return LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
    }

}
