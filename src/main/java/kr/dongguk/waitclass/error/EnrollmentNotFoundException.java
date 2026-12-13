package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class EnrollmentNotFoundException extends BusinessException {
    public EnrollmentNotFoundException() {
        super("ENROLLMENT_NOT_FOUND", "해당 분반의 수강 내역이 없습니다.", HttpStatus.NOT_FOUND);
    }

    public EnrollmentNotFoundException(String message) {
        super("ENROLLMENT_NOT_FOUND", message, HttpStatus.NOT_FOUND);
    }
}
