package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class DuplicateSectionException extends BusinessException {
    public DuplicateSectionException() {
        super("DUPLICATE_SECTION", "같은 학기에 같은 분반 번호가 이미 있습니다.", HttpStatus.CONFLICT);
    }

    public DuplicateSectionException(String message) {
        super("DUPLICATE_SECTION", message, HttpStatus.CONFLICT);
    }
}
