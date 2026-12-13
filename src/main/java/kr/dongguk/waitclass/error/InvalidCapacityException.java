package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class InvalidCapacityException extends BusinessException {
    public InvalidCapacityException() {
        super("INVALID_CAPACITY", "정원은 1 이상이고 현재 수강 인원 이상이어야 합니다.", HttpStatus.BAD_REQUEST);
    }

    public InvalidCapacityException(String message) {
        super("INVALID_CAPACITY", message, HttpStatus.BAD_REQUEST);
    }
}
