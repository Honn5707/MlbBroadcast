package com.statsapisim.upstream;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

//경기와 무관한 고정 데이터(팀/로스터/시즌 스탯)를 그대로 중계할 실제 MLB Stats API
@ConfigurationProperties("sim.upstream")
public record UpstreamProperties(String baseUrl, Duration connectTimeout, Duration readTimeout) {
}
