package org.example.mlbbroadcast.match;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

//회귀: 외부 API가 연결만 받고 응답하지 않아도 폴링 스레드가 무한히 멈추지 않아야 한다
//실제 application.yml(응답 10초)로 구성된 RestClient.Builder(MlbApiClient가 주입받는 것과 같은 빈)를 사용
class MlbApiTimeoutTest {

    @Test
    @DisplayName("응답 없는 서버 호출은 응답 제한(10초) 후 ResourceAccessException으로 끝난다")
    void readTimeout() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(HttpClientAutoConfiguration.class,
                        ImperativeHttpClientAutoConfiguration.class, RestClientAutoConfiguration.class))
                .run(context -> {
                    try (ServerSocket silent = new ServerSocket(0)) {
                        RestClient client = context.getBean(RestClient.Builder.class).build();
                        Instant start = Instant.now();
                        assertThatThrownBy(() -> client.get().uri("http://localhost:" + silent.getLocalPort() + "/x")
                                .retrieve().body(String.class)).isInstanceOf(ResourceAccessException.class);
                        assertThat(Duration.between(start, Instant.now())).isBetween(Duration.ofSeconds(9), Duration.ofSeconds(15));
                    }
                });
    }
}
