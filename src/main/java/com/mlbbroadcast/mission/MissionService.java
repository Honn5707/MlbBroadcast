package com.mlbbroadcast.mission;

import com.mlbbroadcast.coin.CoinTransactionService;
import com.mlbbroadcast.configuration.BusinessException;
import com.mlbbroadcast.configuration.ErrorCode;
import com.mlbbroadcast.member.Members;
import com.mlbbroadcast.member.MembersRepository;
import com.mlbbroadcast.mission.dto.MissionClaimResponse;
import com.mlbbroadcast.mission.dto.MissionResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

//미션 조회와 수령 (docs/design/Mission/MissionSystemDesign.md)
//SIGN_UP, ATTENDANCE는 "가입한 회원의 요청"이면 조건을 만족하므로 별도 판정이 없음. 조건이 있는 미션을 추가하면 claim에서 code별로 판정할 것
@Service
@RequiredArgsConstructor
public class MissionService {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final MissionRepository missionRepository;
    private final MissionLogRepository missionLogRepository;
    private final MembersRepository membersRepository;
    private final CoinTransactionService coinTransactionService;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<MissionResponse> getMissions(Long memberId){
        LocalDate today = kstDate(clock.instant());
        return missionRepository.findByActiveTrueOrderById().stream()
                .map(mission -> MissionResponse.of(mission, missionLogRepository.existsByMemberIdAndMissionIdAndPeriodKey(
                        memberId, mission.getId(), mission.getType().periodKey(today))))
                .toList();
    }

    //수령 기록 + 코인 기록 + 잔액 변경을 한 트랜잭션에서 처리
    @Transactional
    public MissionClaimResponse claim(Long memberId, String code){
        Members member = membersRepository.findByIdForUpdate(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NOT_FOUND));
        Mission mission = missionRepository.findByCodeAndActiveTrue(code)
                .orElseThrow(() -> new BusinessException(ErrorCode.MISSION_NOT_FOUND));

        MissionLog missionLog = saveLog(memberId, mission, clock.instant());
        coinTransactionService.rewardMission(member, missionLog.getId(), mission.getRewardCoin());
        return new MissionClaimResponse(mission.getCode(), mission.getRewardCoin(), member.getCoinRemain());
    }

    //바로 flush해 같은 기간의 중복 수령(UNIQUE 위반)을 잔액 변경 전에 드러냄
    private MissionLog saveLog(Long memberId, Mission mission, Instant now){
        try {
            return missionLogRepository.saveAndFlush(MissionLog.builder()
                    .missionId(mission.getId())
                    .memberId(memberId)
                    .periodKey(mission.getType().periodKey(kstDate(now)))
                    .clearedAt(LocalDateTime.ofInstant(now, ZoneOffset.UTC))
                    .build());
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(ErrorCode.MISSION_ALREADY_CLAIMED);
        }
    }

    private static LocalDate kstDate(Instant now){
        return now.atZone(KST).toLocalDate();
    }
}
