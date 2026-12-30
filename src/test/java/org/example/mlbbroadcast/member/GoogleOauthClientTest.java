package org.example.mlbbroadcast.member;

import com.mlbbroadcast.configuration.BusinessException;
import com.mlbbroadcast.configuration.ErrorCode;
import com.mlbbroadcast.configuration.GoogleRestClientConfig;
import com.mlbbroadcast.configuration.OauthProperties;
import com.mlbbroadcast.member.GoogleOauthClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GoogleOauthClientTest {
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String USER_INFO_URL = "https://www.googleapis.com/oauth2/v3/userinfo";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer google = MockRestServiceServer.bindTo(builder).build();
    private final GoogleOauthClient client = new GoogleOauthClient(builder.build(), properties());

    private static OauthProperties properties() {
        OauthProperties properties = new OauthProperties();
        properties.setGoogleOauthId("client-id");
        properties.setGoogleOauthSecret("client-secret");
        properties.setGoogleRedirectUri("http://localhost:8080/login/oauth2/code/google");
        return properties;
    }

    private void expectError(ErrorCode expected) {
        assertThatThrownBy(() -> client.fetchSub("code-1", "verifier-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(expected));
        google.verify();
    }

    @Test
    @DisplayName("code와 code_verifier를 구글에 보내 토큰을 받고, 그 토큰으로 회원 식별자를 조회한다")
    void fetchSub() {
        google.expect(requestTo(TOKEN_URL)).andExpect(method(HttpMethod.POST))
                .andExpect(content().formDataContains(Map.of(
                        "code", "code-1", "code_verifier", "verifier-1",
                        "client_id", "client-id", "client_secret", "client-secret",
                        "redirect_uri", "http://localhost:8080/login/oauth2/code/google",
                        "grant_type", "authorization_code")))
                .andRespond(withSuccess("{\"access_token\":\"token-1\"}", MediaType.APPLICATION_JSON));
        google.expect(requestTo(USER_INFO_URL)).andExpect(header("Authorization", "Bearer token-1"))
                .andRespond(withSuccess("{\"sub\":\"google-sub\"}", MediaType.APPLICATION_JSON));

        assertThat(client.fetchSub("code-1", "verifier-1")).isEqualTo("google-sub");
        google.verify();
    }

    @Test
    @DisplayName("구글이 code나 verifier를 거절하면 OAUTH_NOT_RESPONSE이고 회원 정보는 조회하지 않는다")
    void rejectedByGoogle() {
        google.expect(requestTo(TOKEN_URL)).andRespond(withBadRequest().body("{\"error\":\"invalid_grant\"}").contentType(MediaType.APPLICATION_JSON));
        expectError(ErrorCode.OAUTH_NOT_RESPONSE);
    }

    @Test
    @DisplayName("토큰 발급 중 연결 실패/시간 초과는 NETWORK_ERROR")
    void tokenNetworkError() {
        google.expect(requestTo(TOKEN_URL)).andRespond(withException(new IOException("timeout")));
        expectError(ErrorCode.NETWORK_ERROR);
    }

    @Test
    @DisplayName("회원 정보 조회 중 연결 실패/시간 초과는 NETWORK_ERROR")
    void userInfoNetworkError() {
        google.expect(requestTo(TOKEN_URL)).andRespond(withSuccess("{\"access_token\":\"token-1\"}", MediaType.APPLICATION_JSON));
        google.expect(requestTo(USER_INFO_URL)).andRespond(withException(new IOException("timeout")));
        expectError(ErrorCode.NETWORK_ERROR);
    }

    //실제 application.yml로 구성된 구글 전용 RestClient 사용 (전역 10초가 아니라 5초가 적용되어야 함)
    @Test
    @DisplayName("구글이 연결만 받고 응답하지 않으면 5초 후 ResourceAccessException으로 끝난다")
    void readTimeout() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("GOOGLE_OAUTH_ID=id", "GOOGLE_OAUTH_SECRET=secret", "GOOGLE_REDIRECT_URI=http://localhost")
                .withConfiguration(AutoConfigurations.of(HttpClientAutoConfiguration.class,
                        ImperativeHttpClientAutoConfiguration.class, RestClientAutoConfiguration.class))
                .withUserConfiguration(PropertiesConfig.class, OauthProperties.class, GoogleRestClientConfig.class)
                .run(context -> {
                    assertThat(context.getBean(OauthProperties.class).getGoogleConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    try (ServerSocket silent = new ServerSocket(0)) {
                        RestClient restClient = context.getBean("googleRestClient", RestClient.class);
                        Instant start = Instant.now();
                        assertThatThrownBy(() -> restClient.get().uri("http://localhost:" + silent.getLocalPort() + "/x")
                                .retrieve().body(String.class)).isInstanceOf(ResourceAccessException.class);
                        assertThat(Duration.between(start, Instant.now())).isBetween(Duration.ofMillis(4500), Duration.ofSeconds(8));
                    }
                });
    }

    @EnableConfigurationProperties
    static class PropertiesConfig {
    }
}
