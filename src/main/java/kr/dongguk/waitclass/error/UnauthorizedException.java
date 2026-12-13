package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

/** 401: 로그인하지 않았거나, 토큰이 만료됐거나, 아이디·비밀번호가 틀림 */
public class UnauthorizedException extends BusinessException {
    public UnauthorizedException(String code, String message) {
        super(code, message, HttpStatus.UNAUTHORIZED);
    }
}
