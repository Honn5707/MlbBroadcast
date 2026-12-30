package com.mlbbroadcast.member;

import com.mlbbroadcast.configuration.BusinessException;
import com.mlbbroadcast.configuration.ErrorCode;
import com.mlbbroadcast.configuration.OauthProperties;
import com.mlbbroadcast.member.dto.OauthTokenResponse;
import com.mlbbroadcast.member.dto.OauthUserInfoResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Map;
import java.util.function.Supplier;

//구글 OAuth 통신 담당 (로그인 화면 주소 생성, code → 구글 회원 식별자)
@Slf4j
@Component
@RequiredArgsConstructor
public class GoogleOauthClient {
    private static final String AUTHORIZATION_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String USER_INFO_URL = "https://www.googleapis.com/oauth2/v3/userinfo";

    private final RestClient googleRestClient;
    private final OauthProperties oauthProperties;

    //구글에는 codeVerifier 원본 대신 해시(code_challenge)만 전달. 원본은 토큰 교환 때 보내 구글이 비교
    public URI authorizationUri(String state, String codeVerifier) {
        return UriComponentsBuilder.fromUriString(AUTHORIZATION_URL)
                .queryParam("client_id", "{clientId}")
                .queryParam("redirect_uri", "{redirectUri}")
                .queryParam("response_type", "code")
                .queryParam("scope", "openid")
                .queryParam("state", "{state}")
                .queryParam("code_challenge", "{challenge}")
                .queryParam("code_challenge_method", "S256")
                .encode()
                .buildAndExpand(Map.of(
                        "clientId", oauthProperties.getGoogleOauthId(),
                        "redirectUri", oauthProperties.getGoogleRedirectUri(),
                        "state", state,
                        "challenge", sha256(codeVerifier)))
                .toUri();
    }

    public String fetchSub(String code, String codeVerifier) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("code", code);
        form.add("code_verifier", codeVerifier);
        form.add("client_id", oauthProperties.getGoogleOauthId());
        form.add("client_secret", oauthProperties.getGoogleOauthSecret());
        form.add("redirect_uri", oauthProperties.getGoogleRedirectUri());
        form.add("grant_type", "authorization_code");

        OauthTokenResponse token = call("토큰 발급", () -> googleRestClient.post()
                .uri(TOKEN_URL)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(OauthTokenResponse.class));
        if (token == null || token.token() == null) throw new BusinessException(ErrorCode.OAUTH_NOT_RESPONSE);

        OauthUserInfoResponse userInfo = call("회원 정보 조회", () -> googleRestClient.get()
                .uri(USER_INFO_URL)
                .header("Authorization", "Bearer " + token.token())
                .retrieve()
                .body(OauthUserInfoResponse.class));
        if (userInfo == null || userInfo.sub() == null) throw new BusinessException(ErrorCode.OAUTH_NOT_RESPONSE);
        return userInfo.sub();
    }

    private <T> T call(String action, Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            //오류 응답 본문에는 원인(invalid_grant, redirect_uri_mismatch 등)만 있고 토큰은 없음
            log.warn("구글 {} 실패: status={}, body={}", action, e.getStatusCode(), e.getResponseBodyAsString());
            throw new BusinessException(ErrorCode.OAUTH_NOT_RESPONSE);
        } catch (ResourceAccessException e) {
            log.warn("구글 {} 연결 실패 또는 시간 초과: {}", action, e.getMessage());
            throw new BusinessException(ErrorCode.NETWORK_ERROR);
        } catch (RestClientException e) {
            log.warn("구글 {} 응답 해석 실패: {}", action, e.getMessage());
            throw new BusinessException(ErrorCode.OAUTH_NOT_RESPONSE);
        }
    }

    private static String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
