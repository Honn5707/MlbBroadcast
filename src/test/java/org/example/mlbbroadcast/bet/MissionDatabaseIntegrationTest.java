package org.example.mlbbroadcast.bet;

import com.mlbbroadcast.bet.dto.PlaceBetRequest;
import com.mlbbroadcast.coin.CoinReason;
import com.mlbbroadcast.coin.CoinTransaction;
import com.mlbbroadcast.common.Side;
import com.mlbbroadcast.configuration.BusinessException;
import com.mlbbroadcast.configuration.ErrorCode;
import com.mlbbroadcast.mission.MissionLog;
import com.mlbbroadcast.mission.MissionLogRepository;
import com.mlbbroadcast.mission.MissionService;
import com.mlbbroadcast.mission.MissionType;
import com.mlbbroadcast.mission.dto.MissionClaimResponse;
import com.mlbbroadcast.mission.dto.MissionResponse;
import org.example.mlbbroadcast.match.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

//미션 수령을 실제 MySQL로 검증 (docs/design/Mission/MissionSystemDesign.md 검증 기준). 공통 설정은 AbstractBetDatabaseTest
class MissionDatabaseIntegrationTest extends AbstractBetDatabaseTest {

    static final int THREADS = 16;

    @Autowired MissionService missionService;
    @Autowired MissionLogRepository missionLogRepository;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        missionLogRepository.deleteAllInBatch();
        clock.set(NOW);
    }

    @AfterEach
    void restore() {
        clock.set(NOW); //컨텍스트를 다른 베팅 테스트와 공유
        jdbc.update("UPDATE mission SET is_active = 1");
    }

    private void assertRejected(Long memberId, String code, ErrorCode expected) {
        assertThatThrownBy(() -> missionService.claim(memberId, code))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    @Test
    @DisplayName("초기 미션: 회원가입 1,000코인(도전과제), 출석체크 200코인(일일). 수령 여부는 회원별로 표시")
    void missions() {
        Long memberId = member(0);
        Long other = member(0);
        missionService.claim(memberId, "SIGN_UP");

        assertThat(missionService.getMissions(memberId))
                .extracting(MissionResponse::code, MissionResponse::name, MissionResponse::type, MissionResponse::rewardCoin, MissionResponse::claimed)
                .containsExactly(tuple("SIGN_UP", "회원가입", MissionType.ACHIEVEMENT, 1000, true),
                        tuple("ATTENDANCE", "출석체크", MissionType.DAILY, 200, false));
        assertThat(missionService.getMissions(other)).extracting(MissionResponse::claimed).containsExactly(false, false);
    }

    @Test
    @DisplayName("같은 회원이 출석을 동시에 16번 요청하면 1번만 성공하고 나머지는 MISSION_ALREADY_CLAIMED")
    void concurrentClaim() throws Exception {
        Long memberId = member(0);

        List<Outcome<MissionClaimResponse>> outcomes = runConcurrently(THREADS, i -> () -> missionService.claim(memberId, "ATTENDANCE"));

        assertThat(successes(outcomes)).containsExactly(new MissionClaimResponse("ATTENDANCE", 200, 200));
        assertThat(errorCodes(outcomes)).isEqualTo(Map.of(ErrorCode.MISSION_ALREADY_CLAIMED, (long) THREADS - 1));
        assertThat(missionLogRepository.count()).isEqualTo(1);
        assertThat(transactions(memberId, CoinReason.MISSION_REWARD)).hasSize(1);
        assertThat(coinOf(memberId)).isEqualTo(200);
        assertLedgerConsistent();
    }

    @Test
    @DisplayName("회원가입 미션은 회원당 1번. 날짜가 지나도 다시 받을 수 없고, 다른 회원에게는 영향이 없다")
    void signUpOnce() {
        Long memberId = member(0);
        assertThat(missionService.claim(memberId, "SIGN_UP")).isEqualTo(new MissionClaimResponse("SIGN_UP", 1000, 1000));

        assertRejected(memberId, "SIGN_UP", ErrorCode.MISSION_ALREADY_CLAIMED);
        clock.set(Instant.parse("2027-11-20T10:00:00Z"));
        assertRejected(memberId, "SIGN_UP", ErrorCode.MISSION_ALREADY_CLAIMED);

        assertThat(coinOf(memberId)).isEqualTo(1000);
        assertThat(missionService.claim(member(0), "SIGN_UP").coinRemain()).isEqualTo(1000);
        assertLedgerConsistent();
    }

    @Test
    @DisplayName("출석 경계는 KST 00:00: 23:59와 다음 날 00:00은 각각 성공하고, 같은 날은 409")
    void attendanceDayBoundary() {
        Long memberId = member(0);

        clock.set(Instant.parse("2026-12-31T14:59:59Z")); //KST 12-31 23:59:59
        missionService.claim(memberId, "ATTENDANCE");
        assertRejected(memberId, "ATTENDANCE", ErrorCode.MISSION_ALREADY_CLAIMED);

        clock.set(Instant.parse("2026-12-31T15:00:00Z")); //KST 01-01 00:00:00
        assertThat(missionService.getMissions(memberId)).filteredOn(m -> m.code().equals("ATTENDANCE"))
                .extracting(MissionResponse::claimed).containsExactly(false);
        assertThat(missionService.claim(memberId, "ATTENDANCE").coinRemain()).isEqualTo(400);

        clock.set(Instant.parse("2027-01-01T14:59:59Z")); //KST 01-01 23:59:59 (UTC 날짜는 바뀌었지만 KST로는 같은 날)
        assertRejected(memberId, "ATTENDANCE", ErrorCode.MISSION_ALREADY_CLAIMED);

        assertThat(missionLogRepository.findAll()).extracting(MissionLog::getPeriodKey, MissionLog::getClearedAt)
                .containsExactlyInAnyOrder(tuple("2026-12-31", LocalDateTime.parse("2026-12-31T14:59:59")),
                        tuple("2027-01-01", LocalDateTime.parse("2026-12-31T15:00:00")));
        assertLedgerConsistent();
    }

    @Test
    @DisplayName("거래 기록 저장이 실패하면 수령 기록과 잔액도 롤백되고, 다시 받을 수 있다")
    void rollbackWhenTransactionRecordFails() {
        Long memberId = member(0);
        //다음 mission_log id를 먼저 차지한 거래 기록 -> 지급 기록이 UNIQUE(mission_log_id) 위반으로 실패
        MissionLog probe = missionLogRepository.saveAndFlush(MissionLog.builder().missionId(1L).memberId(memberId).periodKey("probe").clearedAt(NOW_UTC).build());
        coinTransactionRepository.saveAndFlush(CoinTransaction.builder().memberId(memberId).missionLogId(probe.getId() + 1)
                .coinReason(CoinReason.MISSION_REWARD).amount(0).createdAt(NOW_UTC).build());

        assertThatThrownBy(() -> missionService.claim(memberId, "ATTENDANCE")).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(missionLogRepository.findAll()).extracting(MissionLog::getPeriodKey).containsExactly("probe");
        assertThat(coinOf(memberId)).isZero();
        assertThat(missionService.claim(memberId, "ATTENDANCE").coinRemain()).isEqualTo(200);
        assertLedgerConsistent();
    }

    @Test
    @DisplayName("없는 미션과 비활성 미션은 MISSION_NOT_FOUND. 비활성 미션은 목록에도 없다")
    void notFound() {
        Long memberId = member(0);
        jdbc.update("UPDATE mission SET is_active = 0 WHERE code = 'ATTENDANCE'");

        assertRejected(memberId, "NOPE", ErrorCode.MISSION_NOT_FOUND);
        assertRejected(memberId, "ATTENDANCE", ErrorCode.MISSION_NOT_FOUND);
        assertThat(missionService.getMissions(memberId)).extracting(MissionResponse::code).containsExactly("SIGN_UP");
        assertThat(missionLogRepository.count()).isZero();
        assertThat(coinOf(memberId)).isZero();
    }

    @Test
    @DisplayName("0코인 회원이 미션 보상 1,200코인으로 베팅할 수 있다")
    void betWithMissionCoin() {
        Long memberId = member(0);
        missionService.claim(memberId, "SIGN_UP");
        missionService.claim(memberId, "ATTENDANCE");

        assertThat(betService.placeBet(memberId, new PlaceBetRequest(scheduledMatch(), Side.HOME, 1000)).coinRemain()).isEqualTo(200);
        assertLedgerConsistent();
    }

    @Test
    @DisplayName("미션 수령과 베팅이 동시에 들어와도 잔액이 거래 합계와 같다")
    void claimAndBetConcurrently() throws Exception {
        Long memberId = member(5000);
        List<Long> matches = java.util.stream.IntStream.range(0, 8).mapToObj(i -> scheduledMatch()).toList();

        List<Outcome<Object>> outcomes = runConcurrently(10, i -> () -> i < 8
                ? betService.placeBet(memberId, new PlaceBetRequest(matches.get(i), Side.HOME, 100))
                : missionService.claim(memberId, i == 8 ? "SIGN_UP" : "ATTENDANCE"));

        assertThat(failures(outcomes)).isEmpty();
        assertThat(coinOf(memberId)).isEqualTo(5000 - 800 + 1200);
        assertLedgerConsistent();
    }
}
