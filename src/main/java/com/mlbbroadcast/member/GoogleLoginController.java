package com.mlbbroadcast.member;

import com.mlbbroadcast.configuration.BusinessException;
import com.mlbbroadcast.configuration.ErrorCode;
import com.mlbbroadcast.configuration.OauthProperties;
import com.mlbbroadcast.member.dto.TotalLoginResponse;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

//구글 로그인 시작/복귀 (docs/design/AuthSystem/AuthSystem.md)
//state, codeVerifier는 서버에 저장하지 않고 쿠키로만 보관
@RestController
@RequiredArgsConstructor
public class GoogleLoginController {
    private static final String STATE_COOKIE = "oauth_state";
    private static final String VERIFIER_COOKIE = "oauth_verifier";
    private static final Duration COOKIE_MAX_AGE = Duration.ofMinutes(5);

    private final MemberService memberService;
    private final GoogleOauthClient googleOauthClient;
    private final OauthProperties oauthProperties;
    private final SecureRandom random = new SecureRandom();

    @GetMapping("/api/auth/google/start")
    public ResponseEntity<Void> start(HttpServletResponse response) {
        String state = randomValue();
        String codeVerifier = randomValue();
        addCookie(response, STATE_COOKIE, state, COOKIE_MAX_AGE);
        addCookie(response, VERIFIER_COOKIE, codeVerifier, COOKIE_MAX_AGE);
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(googleOauthClient.authorizationUri(state, codeVerifier))
                .build();
    }

    // /login/oauth2/code/google: 구글 콘솔에 등록된 복귀 주소 (GOOGLE_REDIRECT_URI)
    @GetMapping({"/api/auth/google/callback", "/login/oauth2/code/google"})
    public ResponseEntity<TotalLoginResponse> callback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            @CookieValue(name = STATE_COOKIE, required = false) String savedState,
            @CookieValue(name = VERIFIER_COOKIE, required = false) String codeVerifier,
            HttpServletResponse response) {
        //성공/실패와 관계없이 한 번만 사용
        addCookie(response, STATE_COOKIE, "", Duration.ZERO);
        addCookie(response, VERIFIER_COOKIE, "", Duration.ZERO);

        if (!matches(state, savedState) || isBlank(codeVerifier)) {
            throw new BusinessException(ErrorCode.OAUTH_STATE_MISMATCH);
        }
        if (error != null) {
            throw new BusinessException("access_denied".equals(error) ? ErrorCode.OAUTH_CANCELED : ErrorCode.OAUTH_NOT_RESPONSE);
        }
        if (isBlank(code)) throw new BusinessException(ErrorCode.INVALID_REQUEST);

        return ResponseEntity.ok(memberService.googleAuth(code, codeVerifier));
    }

    private void addCookie(HttpServletResponse response, String name, String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(name, value)
                .httpOnly(true)
                //로컬 개발(http)에서는 Secure를 붙이지 않음. 복귀 주소가 https인 환경에서는 항상 붙음
                .secure(oauthProperties.getGoogleRedirectUri().startsWith("https://"))
                //Lax: 구글에서 돌아오는 이동(GET)에는 쿠키가 함께 전송됨. Strict면 전송되지 않아 로그인이 실패함
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private String randomValue() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean matches(String state, String savedState) {
        return !isBlank(state) && !isBlank(savedState)
                && MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8), savedState.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
