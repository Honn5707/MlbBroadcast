# JWT 인증/인가 (2026-10-08)



## 목적/범위
- 로그인한 사용자에게 JWT Access Token 발급 및 검증
- 범위 제외: 현재는 뼈대위주로 작성(실질적인 비로그인 제한 x). 추후 비로그인 허용 경로에 대한 범위를 좁힐예정,Refresh 토큰, 로그아웃, 블랙리스트

## 정책
- 토큰 TTL: jwtProperties.expireMs (값: 1h- application.yml)
- 클레임: sub(memberId) 만 사용. role/개인정보 없음
- 보호 경로(로그인 필요): `/api/bets`, `/api/bets/**`, `/api/missions`, `/api/missions/**`, `/api/me` (`SecurityConfig.PROTECTED_PATHS`)
    - `/api/me`는 필터 검증용 임시 경로
- 비로그인 허용 경로: 그 외 모든 경로
- 토큰 없음: 필터는 통과시키고 접근 제어는 SecurityConfig가 판단
- 토큰 무효(만료/위조/형식 오류): SecurityContext 비운 채 진행 → 보호 경로면 401 , 보호 경로가 아닐경우 통과

## 에러 응답
| 상황            | HTTP | ErrorCode                                                       |
|---------------|---|-----------------------------------------------------------------|
| 토큰 없음 (보호경로)  | 401 | AUTHENTICATION_REQUIRED |
| 토큰 만료 (보호경로)  | 401 | EXPIRED_TOKEN | 
| 토큰 위조 (보호 경로) | 401 | INVALID_TOKEN|
| 인증은 됐으나 권한 부족(미사용, 권한 기능 도입 시) | 403 | ACCESS_DENIED |                                                  |
- 응답은 BusinessException/기존 에러 바디 형식과 동일

## 결정 사항 (ADR)
- 보호 경로만 지정하고 나머지를 열어두는 이유: 일정 조회 등은 비로그인도 사용하고, 보호가 필요한 기능(베팅)이 생길 때 추가한다 (2026-11-20 `/api/bets`, 2026-12-31 `/api/missions` 추가)
 - 무효 토큰을 필터에서 거절하지 않는 이유: 만료 토큰 때문에 공개 API까지 막히는 것을 방지하고, 접근 제어 판단을 SecurityConfig 한 곳에 모으기 위해.
- 웹소켓은 핸드셰이크 개방, 인증은 STOMP CONNECT에서 처리
- jwt sub 에는 memberId만 명시. 추후 인증/인가가 필요한 로직은 해당 sub사용
- /error는 Spring Boot가 기본으로 제공하는 에러 처리 경로


## 구글 로그인 보안 (2026-12-30 구현)

| 공격 | 막는 방법 | 비교하는 쪽 |
|---|---|---|
| 공격자의 `code`를 피해자에게 끼워 넣어 공격자 계정으로 로그인시킴 (로그인 CSRF) | `state` | 우리 서버 |
| 유출된 피해자의 `code`를 공격자가 우리 서버에 제출 | PKCE | 구글 |

### 흐름
1. 로그인 버튼 → `GET /api/auth/google/start` (브라우저 주소 이동. fetch/ajax로 호출하지 않는다)
2. 서버: 난수 `state`와 PKCE `code_verifier`를 만들어 쿠키(`oauth_state`, `oauth_verifier`)로 보내고, 구글로 이동시킴. 구글에는 `state`와 `code_challenge`(= verifier의 SHA-256)만 전달
3. 구글: 로그인 후 브라우저를 `code`, `state`가 붙은 복귀 주소로 이동시킴
4. 서버: 주소의 `state` = 쿠키의 `state`인지 비교. 다르거나 하나라도 없으면 거절하고 구글을 호출하지 않음
5. 서버: `code`와 `code_verifier`를 구글에 보내 토큰 발급 → 회원 식별자 조회 → 로그인. 쿠키는 성공/실패와 관계없이 삭제

### 규칙
- `state`, `code_verifier`는 예측할 수 없는 난수(`SecureRandom` 32바이트). 회원 번호나 시각의 해시를 쓰지 않는다
- 서버(DB, Redis)에 저장하지 않는다. 한 요청에 주소의 값과 쿠키가 함께 오므로 그 자리에서 비교한다
- 발급 여부만 확인하지 말고 반드시 쿠키와 비교한다 (공격자의 `state`도 우리가 발급한 값이므로)
- 쿠키: `HttpOnly; Secure; SameSite=Lax; Max-Age=300`. `Secure`는 `GOOGLE_REDIRECT_URI`가 https일 때만 붙는다 (로컬 http 개발용)
- 시작 주소와 복귀 주소의 호스트가 같아야 한다. `127.0.0.1`에서 시작해 `localhost`로 돌아오면 쿠키가 오지 않아 거절된다

### 복귀 주소
- 구글 콘솔에 등록된 주소는 `/login/oauth2/code/google`(`GOOGLE_REDIRECT_URI`). 서버가 이 주소와 `/api/auth/google/callback`을 모두 처리한다
- `/api/auth/google/callback`은 콘솔에 등록되어 있지 않다 (2026-12-30 확인: `redirect_uri_mismatch`). 이 주소로 바꾸려면 콘솔 등록이 먼저 필요
- 응답은 JSON(`TotalLoginResponse`). 프런트엔드가 정해지면 결과 전달 방식을 다시 결정한다

### 에러 응답
| 상황 | HTTP | ErrorCode |
|---|---|---|
| `state` 불일치·누락, 쿠키 없음(5분 만료 포함) | 400 | OAUTH_STATE_MISMATCH |
| 사용자가 구글 화면에서 취소 | 400 | OAUTH_CANCELED |
| 구글이 `code`나 `code_verifier`를 거절, 구글 오류 응답 | 502 | OAUTH_NOT_RESPONSE |
| 구글 연결 실패, 시간 초과 | 504 | NETWORK_ERROR |

### 구글 호출 타임아웃
- 연결 3초 / 응답 5초 (`oauth.google-connect-timeout`, `oauth.google-read-timeout`). MLB API 설정(응답 10초)과 별도인 구글 전용 `RestClient` 사용
- 호출 1회당 제한이고 로그인 1회에 2번 호출한다. 사용자가 구글 화면에서 로그인하는 시간은 포함되지 않는다

### 검증
2026-12-30, 자동 테스트(`GoogleLoginControllerTest`, `GoogleOauthClientTest`)와 실제 앱(Docker)

| # | 시나리오 | 기대 | 자동 테스트 | 실제 앱 |
|---|---|---|---|---|
| 1 | 시작 주소 → 구글 로그인 화면 | 302, 쿠키 2개 | ✅ | ✅ |
| 2 | 실제 구글 계정으로 끝까지 로그인 (신규 회원) | 가입 토큰 발급 | - | ✅ |
| 3 | 쿠키 없이 복귀 | OAUTH_STATE_MISMATCH | ✅ | ✅ |
| 4 | 주소의 `state`가 쿠키와 다름 | OAUTH_STATE_MISMATCH | ✅ | ✅ |
| 5 | 우리 서버가 발급한 공격자의 `state`로 복귀 | OAUTH_STATE_MISMATCH | ✅ | - |
| 6 | 구글 화면에서 취소 (`error=access_denied`) | OAUTH_CANCELED | ✅ | ✅ (요청을 직접 만들어 확인) |
| 7 | `state`는 맞지만 가짜 `code` | OAUTH_NOT_RESPONSE (구글 `invalid_grant`) | ✅ | ✅ |
| 8 | 응답 없는 서버 호출 | 약 5초 후 시간 초과 | ✅ | - |

- 2번으로 구글이 웹 서버 방식 클라이언트에서도 PKCE 값을 받아 토큰을 발급하는 것을 확인했다
- 브라우저로 로그인하면 `/favicon.ico` 자동 요청이 `unexpected error`(NoResourceFoundException) ERROR 로그로 남는다. 로그인과 무관하며, 없는 주소를 500으로 응답하는 `GlobalExceptionHandler` 동작 때문이다 (미수정)

## 검증 결과 (2026-10-09, 로컬, Postman 수동)

> 7번의 "Postman으로 `code`만 보내는 방식"은 2026-12-30부터 쿠키가 없어 거절된다. 브라우저에서 `/api/auth/google/start`로 시작한다

| # | 시나리오 | 기대 | 결과 |
|---|---|---|---|
| 1 | 토큰 없이 공개 경로 | 통과 | ✅ |
| 2 | 만료/위조 토큰으로 공개 경로 | 통과(비로그인) | ✅ |
| 3 | 토큰 없이 /api/me | 401 AUTHENTICATION_REQUIRED | ✅ |
| 4 | 만료 토큰으로 /api/me | 401 EXPIRED_TOKEN | ✅ |
| 5 | 위조 토큰으로 /api/me | 401 INVALID_TOKEN | ✅ |
| 6 | 정상 토큰으로 /api/me | 200 | ✅ |
| 7 | 구글 로그인 → 신규 가입(register) → JWT 발급 | JWT 응답 | ✅ |
| 8 | 같은 가입 토큰으로 register 재호출 | REGISTER_TIME_OUT | ✅ |

## 테스트 중 발견한 문제와 해결
- .env 미주입(플레이스홀더가 그대로 전송) → application-local.yml로 이동
- 클라이언트 웹소켓 위조(/topic/..에 대한 방어장칯가 없어서 클라이언트가 임의로 조작된 값을 브로커가 브로드캐스틩함)
  -> 클라이언트가 /app목적지로만 메세지를 보낼 수 있게 변경 