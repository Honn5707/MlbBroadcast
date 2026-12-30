package com.mlbbroadcast.match.service;

import com.mlbbroadcast.configuration.DefaultProperties;
import com.mlbbroadcast.external.mlbStatus.dto.scheduled.GamesItem;
import com.mlbbroadcast.match.entities.Matches;
import com.mlbbroadcast.match.enums.MatchStatus;
import com.mlbbroadcast.match.event.MatchCanceledEvent;
import com.mlbbroadcast.match.event.MatchEndedPollingEvent;
import com.mlbbroadcast.match.repositories.MatchesRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

//연기된 경기(Postponed) 판단. 연기된 경기는 취소 + 환불하고, 다시 열리는 경기는 같은 gamePk의 새 경기로 저장 (docs/design/MatchSystem 5장)
@Slf4j
@Service
@RequiredArgsConstructor
public class PostponedMatchService {
    private final MatchesRepository matchesRepository;
    private final MatchStatusService matchStatusService;
    private final ApplicationEventPublisher eventPublisher;
    private final DefaultProperties properties;
    private final Clock clock;

    //그 날짜에 열리지 않는 항목 (연기 또는 완전 취소)
    static boolean isOff(GamesItem game){
        if(game.status() == null || game.status().detailedState() == null) return false;
        String state = game.status().detailedState();
        return state.startsWith("Postponed") || state.startsWith("Cancelled");
    }

    //latest: 같은 gamePk의 가장 늦은 경기. 연기로 취소된 경기 뒤에 다시 열리는 항목이면 true
    //resumedFrom은 중단된 경기의 재개라 제외 (24시간이 지나 환불한 경기를 다시 열지 않음)
    static boolean isMakeupOf(GamesItem game, Matches latest){
        return latest.getMatchStatus() == MatchStatus.CANCELED
                && game.rescheduledFrom() != null && game.resumedFrom() == null
                && SaveMatchService.toUtc(game.gameDate()).isAfter(latest.getScheduledStartedTime());
    }

    static Matches later(Matches a, Matches b){
        return a.getScheduledStartedTime().isAfter(b.getScheduledStartedTime()) ? a : b;
    }

    //일정에서 연기/취소가 확인된 경기를 취소 처리 (베팅 환불, 폴링 종료)
    //새 날짜가 정해지면 경기 상태 API가 새 날짜 기준(시작 전)으로 응답할 수 있어, status 폴링만으로는 연기를 놓칠 수 있음
    void cancelPostponed(List<GamesItem> games){
        List<GamesItem> offGames = games.stream().filter(PostponedMatchService::isOff).toList();
        if(offGames.isEmpty()) return;

        Map<Integer, Matches> latest = matchesRepository.findAllByGamePkIn(offGames.stream().map(GamesItem::gamePk).toList())
                .stream().collect(Collectors.toMap(Matches::getGamePk, match -> match, PostponedMatchService::later));
        for(GamesItem game : offGames){
            Matches match = latest.get(game.gamePk());
            if(match == null || match.getMatchStatus().isTerminal() || !isEntryOf(game, match)) continue;
            MatchStatusService.Transition transition = matchStatusService.changeStatus(match.getId(), MatchStatus.CANCELED, now());
            if(!transition.changed()) continue;
            log.info("일정에서 연기/취소 확인: matchId={}, gamePk={}, 새 시작 시각={}", match.getId(), match.getGamePk(), game.rescheduleDate());
            eventPublisher.publishEvent(new MatchCanceledEvent(match.getId()));
            eventPublisher.publishEvent(new MatchEndedPollingEvent(match.getId(), match.getGamePk()));
        }
    }

    //이미 새 날짜로 저장된 경기를 이전 날짜의 연기 항목으로 취소하지 않도록 확인
    private static boolean isEntryOf(GamesItem game, Matches match){
        if(game.rescheduleDate() != null) return match.getScheduledStartedTime().isBefore(SaveMatchService.toUtc(game.rescheduleDate()));
        return match.getScheduledStartedTime().equals(SaveMatchService.toUtc(game.gameDate()));
    }

    //다시 열리는지 확인할 경기의 gamePk
    public List<Integer> findLookupTargets(){
        LocalDateTime now = now();
        return matchesRepository.findPostponedLookupTargets(MatchStatus.CANCELED, EnumSet.of(MatchStatus.SCHEDULED, MatchStatus.DELAYED),
                now.minus(properties.getPlayInfo().getPostponedLookupWindow()), now);
    }

    private LocalDateTime now(){
        return LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
    }
}
