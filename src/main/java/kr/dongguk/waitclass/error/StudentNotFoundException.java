package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class StudentNotFoundException extends BusinessException {
    public StudentNotFoundException() {
        super("STUDENT_NOT_FOUND", "존재하지 않는 학생입니다.", HttpStatus.NOT_FOUND);
    }

    public StudentNotFoundException(String message) {
        super("STUDENT_NOT_FOUND", message, HttpStatus.NOT_FOUND);
    }
}
