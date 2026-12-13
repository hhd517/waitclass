package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class DuplicateEnrollmentException extends BusinessException {
    public DuplicateEnrollmentException() {
        super("DUPLICATE_ENROLLMENT", "이미 신청했거나 대기 중인 과목입니다.", HttpStatus.CONFLICT);
    }

    public DuplicateEnrollmentException(String message) {
        super("DUPLICATE_ENROLLMENT", message, HttpStatus.CONFLICT);
    }
}
