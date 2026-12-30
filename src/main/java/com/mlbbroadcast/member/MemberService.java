package com.mlbbroadcast.member;

import com.mlbbroadcast.configuration.*;
import com.mlbbroadcast.member.dto.*;
import com.mlbbroadcast.util.RedisUtilities;
import com.mlbbroadcast.util.TokenProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;


import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class MemberService {
    private final GoogleOauthClient googleOauthClient;
    private final TokenProvider tokenProvider;
    private final AuthProperties authProperties;
    private final RedisUtilities redis;
    private final MembersRepository membersRepository;

    //구글 인가 로그인 (state 검증은 GoogleLoginController에서 완료된 상태)
    public TotalLoginResponse googleAuth(String code, String codeVerifier){
        return login(Provider.GOOGLE, googleOauthClient.fetchSub(code, codeVerifier));
    }

    private String registerTokenProvider(){
        return "signUp:"+UUID.randomUUID();
    }

    public TotalLoginResponse login(Provider provider, String sub){

        Optional<Members> member = membersRepository.findByProviderTypeAndProviderId(provider,sub);

        //존재하지 않는다면 -> 회원가입 요구 응답발송
        if(member.isEmpty()){

            String registerToken = registerTokenProvider();
            //중복 키 방지
            for(int count = 0; count < 3; count++) {
                //setIfAbsent는 파이프라인/트랜잭션에서 null을 반환할 수 있어 null도 실패로 처리
                if (Boolean.TRUE.equals(redis.setIfAbsent(registerToken, new RegisterRedisRecord(sub, provider), authProperties.getRegisterTempTokenDuration()))) {
                    break;
                }
                if(count == 2) throw new BusinessException(ErrorCode.AUTH_CONFLICT);
                registerToken = registerTokenProvider();
            }

            return new TotalLoginResponse(true, null, registerToken);


        }
        else {
            String jwtToken = tokenProvider.generateJwtToken(member.get().getId());
            return new TotalLoginResponse(false, new SuccessLoginResponse(jwtToken, member.get().getId()), null);
        }

    }

    public SuccessLoginResponse register(RegisterRequest request){

        RegisterRedisRecord registerCache = redis.load(request.registerToken(), RegisterRedisRecord.class);
        if(registerCache == null) throw new BusinessException(ErrorCode.REGISTER_TIME_OUT);


        if(membersRepository.existsByNickname(request.nickName())){
            throw new BusinessException(ErrorCode.REGISTER_DOUBLED_NAME);
        }

        Long memberId = saveMember(registerCache.sub(), registerCache.provider(), request.nickName());

        //가입은 이미 완료되었으므로 토큰 삭제 실패가 요청 실패로 이어지지 않도록 처리 (남은 토큰은 TTL로 만료)
        try {
            redis.remove(request.registerToken());
        } catch (Exception e) {
            log.warn("회원가입 임시 토큰 삭제 실패: memberId={}", memberId, e);
        }

        //토큰 발급이 실패해도 회원은 저장되어 있으므로 재로그인으로 복구 가능
        String jwtToken = tokenProvider.generateJwtToken(memberId);
        return new SuccessLoginResponse(jwtToken, memberId);
    }


    private Long saveMember(String sub, Provider provider, String nickName){
        Members newMember = Members.builder().providerId(sub).providerType(provider).nickname(nickName).createdAt(LocalDateTime.now()).build();
        try {
            return membersRepository.save(newMember).getId();
        } catch (DataIntegrityViolationException e) {
            if(membersRepository.existsByNickname(newMember.getNickname()))throw new BusinessException(ErrorCode.REGISTER_DOUBLED_NAME);
            else throw new BusinessException(ErrorCode.AUTH_CONFLICT);

        }
    }


}
