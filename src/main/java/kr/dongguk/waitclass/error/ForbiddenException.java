package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

/** 403: 로그인은 했지만 권한이 없음 (다른 학생의 학번, 학생이 관리자 기능 호출 등) */
public class ForbiddenException extends BusinessException {
    public ForbiddenException(String message) {
        super("FORBIDDEN", message, HttpStatus.FORBIDDEN);
    }
}
