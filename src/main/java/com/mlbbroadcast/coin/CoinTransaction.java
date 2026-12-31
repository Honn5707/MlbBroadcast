package com.mlbbroadcast.coin;


import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

//코인 이동 기록. amount는 부호 포함 (차감: 음수, 지급/환불: 양수)
//(bet_id, coin_reason) UNIQUE: 같은 베팅의 같은 사유는 한 번만 기록 (이중 지급의 마지막 방어선). bet_id가 NULL인 기록은 제약 대상 아님
//(mission_log_id) UNIQUE: 미션 수령 기록 하나당 한 번만 지급
@Entity
@Table(name = "coin_transaction",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_coin_transaction_bet_reason", columnNames = {"bet_id", "coin_reason"}),
                @UniqueConstraint(name = "uk_coin_transaction_mission_log", columnNames = "mission_log_id")},
        indexes = @Index(name = "idx_coin_transaction_member_id", columnList = "member_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CoinTransaction {
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Id
    private Long id;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "coin_reason", nullable = false, length = 32)
    private CoinReason coinReason;

    @Column(name = "amount", nullable = false)
    private Integer amount;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "bet_id", nullable = true)
    private Long betId;

    @Column(name = "mission_log_id", nullable = true)
    private Long missionLogId;

    @Builder
    public CoinTransaction(Long memberId, CoinReason coinReason, Integer amount,
                           LocalDateTime createdAt, Long betId, Long missionLogId) {
        this.memberId = memberId;
        this.coinReason = coinReason;
        this.amount = amount;
        this.createdAt = createdAt;
        this.betId = betId;
        this.missionLogId = missionLogId;
    }
}
