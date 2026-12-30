package com.mlbbroadcast.configuration;

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class GoogleRestClientConfig {

    //구글 로그인 전용 RestClient. 사용자가 화면에서 기다리는 요청이라 MLB API(spring.http.clients)보다 짧은 타임아웃을 따로 적용
    @Bean
    public RestClient googleRestClient(RestClient.Builder builder, OauthProperties properties) {
        HttpClientSettings settings = HttpClientSettings.defaults()
                .withConnectTimeout(properties.getGoogleConnectTimeout())
                .withReadTimeout(properties.getGoogleReadTimeout());
        return builder.requestFactory(ClientHttpRequestFactoryBuilder.detect().build(settings)).build();
    }
}
