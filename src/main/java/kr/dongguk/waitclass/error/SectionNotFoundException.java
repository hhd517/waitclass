package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class SectionNotFoundException extends BusinessException {
    public SectionNotFoundException() {
        super("SECTION_NOT_FOUND", "존재하지 않는 분반입니다.", HttpStatus.NOT_FOUND);
    }

    public SectionNotFoundException(String message) {
        super("SECTION_NOT_FOUND", message, HttpStatus.NOT_FOUND);
    }
}
