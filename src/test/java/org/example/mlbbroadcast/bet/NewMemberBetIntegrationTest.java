package org.example.mlbbroadcast.bet;

import com.mlbbroadcast.bet.BetStatus;
import com.mlbbroadcast.bet.dto.BetResponse;
import com.mlbbroadcast.bet.dto.PlaceBetRequest;
import com.mlbbroadcast.coin.CoinTransaction;
import com.mlbbroadcast.coin.PointReason;
import com.mlbbroadcast.common.Side;
import com.mlbbroadcast.configuration.AuthProperties;
import com.mlbbroadcast.configuration.BusinessException;
import com.mlbbroadcast.configuration.ErrorCode;
import com.mlbbroadcast.configuration.JwtProperties;
import com.mlbbroadcast.member.GoogleOauthClient;
import com.mlbbroadcast.member.MemberService;
import com.mlbbroadcast.member.dto.RegisterRequest;
import com.mlbbroadcast.member.dto.TotalLoginResponse;
import com.mlbbroadcast.util.RedisUtilities;
import com.mlbbroadcast.util.TokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

//구글 로그인 -> 가입 -> 0코인 -> 임시 코인 지급 -> 베팅 -> 정산까지 한 회원의 흐름을 실제 MySQL로 검증
//구글 통신과 Redis만 대역. 가입 보너스는 없으므로(BetSystemDesign.md) 코인은 테스트에서 직접 지급
@Import({MemberService.class, TokenProvider.class, JwtProperties.class, AuthProperties.class})
@TestPropertySource(properties = "jwt.secret=test-only-secret-test-only-secret-1234")
class NewMemberBetIntegrationTest extends AbstractBetDatabaseTest {

    @Autowired MemberService memberService;
    @Autowired TokenProvider tokenProvider;
    @MockitoBean GoogleOauthClient googleOauthClient;
    @MockitoBean RedisUtilities redis;

    private final Map<String, Object> redisStore = new HashMap<>();

    @BeforeEach
    void setUp() {
        when(googleOauthClient.fetchSub("code", "verifier")).thenReturn("google-sub-new");
        when(redis.setIfAbsent(anyString(), any(), any())).thenAnswer(i -> redisStore.putIfAbsent(i.getArgument(0), i.getArgument(1)) == null);
        when(redis.load(anyString(), any())).thenAnswer(i -> redisStore.get(i.<String>getArgument(0)));
        doAnswer(i -> redisStore.remove(i.<String>getArgument(0))).when(redis).remove(anyString());
    }

    private Long signUp() {
        TotalLoginResponse login = memberService.googleAuth("code", "verifier");
        assertThat(login.loginResponse()).as("신규 회원은 가입 전이므로 JWT 없음").isNull();
        String jwt = memberService.register(new RegisterRequest(login.registerTempToken(), "newbie")).token();
        return tokenProvider.validateToken(jwt); //베팅 API가 회원을 식별하는 방법과 같음
    }

    //잔액과 기록을 한 트랜잭션에서 함께 변경 (statsapi-sim/e2e/grant_coin.py와 같은 방식)
    private void grantCoin(Long memberId, int amount) {
        tx.executeWithoutResult(s -> {
            coinTransactionRepository.save(coin(memberId, null, PointReason.CHARGE, amount));
            membersRepository.findByIdForUpdate(memberId).orElseThrow().earnCoin(amount);
        });
    }

    private void assertLackCoin(Long memberId, Long matchId, int amount) {
        assertThatThrownBy(() -> betService.placeBet(memberId, new PlaceBetRequest(matchId, Side.HOME, amount)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LACK_COIN));
    }

    @Test
    @DisplayName("가입 직후 0코인이라 최소 금액도 LACK_COIN이고, Bet과 코인 기록이 남지 않는다")
    void newMemberCannotBet() {
        Long memberId = signUp();

        assertThat(coinOf(memberId)).isZero();
        assertLackCoin(memberId, scheduledMatch(), 100);

        assertThat(betRepository.count()).isZero();
        assertThat(coinTransactionRepository.count()).as("가입 보너스 없음").isZero();
        assertThat(coinOf(memberId)).isZero();
    }

    @Test
    @DisplayName("1000코인 지급 후 600 베팅 -> 잔액 400 -> 500 베팅은 LACK_COIN -> 적중(배율 1.05) 시 630 지급, 잔액 1030")
    void betAfterGrant() {
        Long memberId = signUp();
        Long matchId = scheduledMatch();
        assertLackCoin(memberId, matchId, 600);

        grantCoin(memberId, 1000);
        BetResponse bet = betService.placeBet(memberId, new PlaceBetRequest(matchId, Side.HOME, 600));

        assertThat(bet.coinRemain()).isEqualTo(400);
        assertThat(coinOf(memberId)).isEqualTo(400);
        assertThat(statusOf(bet.betId())).isEqualTo(BetStatus.PENDING);
        assertLackCoin(memberId, scheduledMatch(), 500);
        assertThat(betRepository.count()).isEqualTo(1);
        assertLedgerConsistent();

        //혼자 베팅했으므로 배율 = 2.05 - 600/600 = 1.05
        finish(matchId, 3, 1);
        settlementService.settleMatch(matchId, false);

        assertThat(statusOf(bet.betId())).isEqualTo(BetStatus.WON);
        assertThat(coinOf(memberId)).isEqualTo(1030);
        assertThat(coinTransactionRepository.findAll())
                .extracting(CoinTransaction::getMemberId, CoinTransaction::getBetId, CoinTransaction::getPointReason, CoinTransaction::getAmount)
                .containsExactlyInAnyOrder(
                        tuple(memberId, null, PointReason.CHARGE, 1000),
                        tuple(memberId, bet.betId(), PointReason.BET_PLACED, -600),
                        tuple(memberId, bet.betId(), PointReason.BET_REWARD, 630));
        assertLedgerConsistent();
    }

    @Test
    @DisplayName("다시 로그인하면 새로 가입하지 않고 같은 회원으로 이어지며 잔액이 유지된다")
    void loginAgainKeepsCoin() {
        Long memberId = signUp();
        grantCoin(memberId, 1000);

        TotalLoginResponse again = memberService.googleAuth("code", "verifier");

        assertThat(again.registerTempToken()).isNull();
        assertThat(tokenProvider.validateToken(again.loginResponse().token())).isEqualTo(memberId);
        assertThat(membersRepository.count()).isEqualTo(1);
        assertThat(coinOf(memberId)).isEqualTo(1000);
    }
}
