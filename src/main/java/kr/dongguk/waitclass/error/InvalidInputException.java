package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class InvalidInputException extends BusinessException {
    public InvalidInputException() {
        super("INVALID_INPUT", "입력값이 올바르지 않습니다.", HttpStatus.BAD_REQUEST);
    }

    public InvalidInputException(String message) {
        super("INVALID_INPUT", message, HttpStatus.BAD_REQUEST);
    }
}
