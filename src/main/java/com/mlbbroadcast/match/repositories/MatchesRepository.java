package com.mlbbroadcast.match.repositories;

import com.mlbbroadcast.match.entities.Matches;
import com.mlbbroadcast.match.enums.MatchStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;


public interface MatchesRepository extends JpaRepository<Matches, Long> {

    //수정용 조회: 비관적 쓰기 락(SELECT ... FOR UPDATE). 트랜잭션이 끝날 때까지 다른 트랜잭션의 같은 경기 수정은 대기
    //경기 상태/필드를 바꾸는 코드는 반드시 이 메서드로 조회 (트랜잭션 밖에서 호출하면 예외)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Matches m WHERE m.id = :id")
    Optional<Matches> findByIdForUpdate(@Param("id") Long id);

    List<Matches> findAllByMatchStatus(MatchStatus matchStatus);

    List<Matches> findAllByMatchStatusIn(Collection<MatchStatus> matchStatuses);

    //연기된 경기는 같은 gamePk의 행이 여러 개일 수 있음 (시작 시각이 가장 늦은 행이 현재 경기)
    List<Matches> findAllByGamePkIn(Collection<Integer> gamePks);

    //다시 열리는지 확인할 경기: 최근에 취소되었거나, 시작 시각이 지났는데 시작하지 않은 경기 (같은 gamePk의 더 늦은 경기가 있으면 제외)
    @Query("""
            SELECT m.gamePk FROM Matches m
            WHERE ((m.matchStatus = :canceled AND m.endedTime >= :from)
                OR (m.matchStatus IN :notStarted AND m.scheduledStartedTime >= :from AND m.scheduledStartedTime <= :now))
              AND NOT EXISTS (SELECT 1 FROM Matches n WHERE n.gamePk = m.gamePk AND n.scheduledStartedTime > m.scheduledStartedTime)""")
    List<Integer> findPostponedLookupTargets(@Param("canceled") MatchStatus canceled, @Param("notStarted") Collection<MatchStatus> notStarted,
                                             @Param("from") LocalDateTime from, @Param("now") LocalDateTime now);

    //베팅 보정 스캔: 종료(FINAL/CANCELED) 시각이 [from, to]인 경기
    @Query("SELECT m.id FROM Matches m WHERE m.matchStatus IN :statuses AND m.endedTime >= :from AND m.endedTime <= :to")
    List<Long> findIdsEndedBetween(@Param("statuses") Collection<MatchStatus> statuses, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    //일정 조회: [start, end) 시각 범위 (UTC)
    List<Matches> findAllByScheduledStartedTimeGreaterThanEqualAndScheduledStartedTimeLessThanOrderByScheduledStartedTimeAsc(LocalDateTime start, LocalDateTime end);
}
