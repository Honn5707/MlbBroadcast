# JWT 인증/인가 (2026-10-08)



## 목적/범위
- 로그인한 사용자에게 JWT Access Token 발급 및 검증
- 범위 제외: 현재는 뼈대위주로 작성(실질적인 비로그인 제한 x). 추후 비로그인 허용 경로에 대한 범위를 좁힐예정,Refresh 토큰, 로그아웃, 블랙리스트

## 정책
- 토큰 TTL: jwtProperties.expireMs (값: 1h- application.yml)
- 클레임: sub(memberId) 만 사용. role/개인정보 없음
- 보호 경로(로그인 필요): `/api/bets`, `/api/bets/**`, `/api/me` (`SecurityConfig.PROTECTED_PATHS`)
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
- 보호 경로만 지정하고 나머지를 열어두는 이유: 일정 조회 등은 비로그인도 사용하고, 보호가 필요한 기능(베팅)이 생길 때 추가한다 (2026-11-20 `/api/bets` 추가)
 - 무효 토큰을 필터에서 거절하지 않는 이유: 만료 토큰 때문에 공개 API까지 막히는 것을 방지하고, 접근 제어 판단을 SecurityConfig 한 곳에 모으기 위해.
- 웹소켓은 핸드셰이크 개방, 인증은 STOMP CONNECT에서 처리
- jwt sub 에는 memberId만 명시. 추후 인증/인가가 필요한 로직은 해당 sub사용
- /error는 Spring Boot가 기본으로 제공하는 에러 처리 경로


## 구글 로그인 보안 (미구현, 서비스 공개 전 필수)

> 2026-12-30 방향 결정. 현재 `/api/auth/google/callback`은 `code`만 받고 아래 검증을 하지 않는다.

| 공격 | 막는 방법 | 비교하는 쪽 |
|---|---|---|
| 공격자의 `code`를 피해자에게 끼워 넣어 공격자 계정으로 로그인시킴 (로그인 CSRF) | `state` | 우리 서버 |
| 유출된 피해자의 `code`를 공격자가 우리 서버에 제출 | PKCE | 구글 |

### 흐름
1. 로그인 버튼 → 우리 서버의 시작 주소(예: `/api/auth/google/start`)
2. 서버: 난수 `state`와 PKCE `code_verifier`를 만들어 쿠키로 보내고, 구글로 이동시킴. 구글에는 `state`와 `code_challenge`(= verifier의 SHA-256)만 전달
3. 구글: 로그인 후 브라우저를 `code`, `state`가 붙은 콜백 주소로 이동시킴
4. 서버: 주소의 `state` = 쿠키의 `state`인지 비교. 다르거나 하나라도 없으면 거절
5. 서버: `code`와 `code_verifier`를 구글에 보내 토큰 발급. 쿠키는 삭제

### 규칙
- `state`, `code_verifier`는 예측할 수 없는 난수(`SecureRandom` 32바이트). 회원 번호나 시각의 해시를 쓰지 않는다
- 서버(DB, Redis)에 저장하지 않는다. 한 요청에 주소의 값과 쿠키가 함께 오므로 그 자리에서 비교한다
- 발급 여부만 확인하지 말고 반드시 쿠키와 비교한다 (공격자의 `state`도 우리가 발급한 값이므로)
- 쿠키: `HttpOnly; Secure; SameSite=Lax; Max-Age=300`, 한 번 쓰면 삭제

### 구현 전에 확인할 것
- 구글 복귀 주소(`.env.example`: `/login/oauth2/code/google`)와 서버 처리 주소(`/api/auth/google/callback`)가 다르다. 서버로 바로 돌아오도록 맞춰야 쿠키 비교가 간단하다. 프런트엔드 구조에 따라 결정
- 구글이 웹 서버 방식 클라이언트에서 PKCE를 지원하는지 공식 문서와 실제 호출로 확인

### 구글 호출 타임아웃 (미구현)
- `MemberService`의 `RestClient.create()`에는 시간 제한이 없어, 구글이 응답하지 않으면 로그인 요청이 멈춘다. 연결 3초 / 응답 5초 예정 (사용자가 구글 화면에서 로그인하는 시간은 포함되지 않음)

## 검증 결과 (2026-10-09, 로컬, Postman 수동)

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