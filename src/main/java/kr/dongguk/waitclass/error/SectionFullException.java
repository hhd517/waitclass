package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class SectionFullException extends BusinessException {
    public SectionFullException(String message) {
        super("SECTION_FULL", message, HttpStatus.CONFLICT);
    }
}
