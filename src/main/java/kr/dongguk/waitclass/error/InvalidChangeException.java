package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class InvalidChangeException extends BusinessException {
    public InvalidChangeException() {
        super("INVALID_CHANGE", "같은 학기, 같은 과목의 다른 분반으로만 변경할 수 있습니다.", HttpStatus.BAD_REQUEST);
    }

    public InvalidChangeException(String message) {
        super("INVALID_CHANGE", message, HttpStatus.BAD_REQUEST);
    }
}
