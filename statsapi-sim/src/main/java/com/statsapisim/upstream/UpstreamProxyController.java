package com.statsapisim.upstream;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.URI;

//고정 데이터 호출은 가상 응답을 만들지 않고 실제 MLB Stats API 응답을 그대로 돌려줌
//(앱은 base-url이 하나라서, 앱 코드 변경 없이 경기 API만 가상화하기 위한 중계)
//쿼리스트링(sportId, fields 등)은 받은 그대로 전달하고, 업스트림의 상태 코드/본문도 그대로 전달
@RestController
public class UpstreamProxyController {

    private static final Logger log = LoggerFactory.getLogger(UpstreamProxyController.class);

    private final RestClient restClient;
    private final String baseUrl;

    public UpstreamProxyController(RestClient upstreamRestClient, UpstreamProperties properties){
        this.restClient = upstreamRestClient;
        this.baseUrl = properties.baseUrl();
    }

    @GetMapping("/api/v1/teams")
    public ResponseEntity<byte[]> teams(HttpServletRequest request){
        return forward("/v1/teams", request);
    }

    @GetMapping("/api/v1/teams/{teamId}/roster")
    public ResponseEntity<byte[]> roster(@PathVariable int teamId, HttpServletRequest request){
        return forward("/v1/teams/" + teamId + "/roster", request);
    }

    @GetMapping("/api/v1/stats")
    public ResponseEntity<byte[]> stats(HttpServletRequest request){
        return forward("/v1/stats", request);
    }

    private ResponseEntity<byte[]> forward(String path, HttpServletRequest request){
        //이미 인코딩된 원본 쿼리를 그대로 붙여 이중 인코딩을 피함
        String query = request.getQueryString();
        URI uri = URI.create(baseUrl + path + (query == null ? "" : "?" + query));
        try {
            return restClient.get().uri(uri).exchange((req, res) -> {
                HttpHeaders headers = new HttpHeaders();
                if(res.getHeaders().getContentType() != null) headers.setContentType(res.getHeaders().getContentType());
                return ResponseEntity.status(res.getStatusCode()).headers(headers).body(res.getBody().readAllBytes());
            });
        } catch (RestClientException e){
            //연결 실패/타임아웃: 앱이 일시 장애로 보고 재시도하도록 502
            log.warn("업스트림 호출 실패: uri={}", uri, e);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
        }
    }
}
