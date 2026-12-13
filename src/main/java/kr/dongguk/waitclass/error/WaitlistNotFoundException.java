package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class WaitlistNotFoundException extends BusinessException {
    public WaitlistNotFoundException() {
        super("WAITLIST_NOT_FOUND", "해당 분반의 대기 내역이 없습니다.", HttpStatus.NOT_FOUND);
    }

    public WaitlistNotFoundException(String message) {
        super("WAITLIST_NOT_FOUND", message, HttpStatus.NOT_FOUND);
    }
}
