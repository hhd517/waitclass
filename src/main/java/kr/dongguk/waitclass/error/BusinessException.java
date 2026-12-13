package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

/** 업무 규칙 위반. 재시도하지 않고 트랜잭션을 롤백한 뒤 JSON 오류로 응답한다. */
public class BusinessException extends RuntimeException {
    private final String code;
    private final HttpStatus status;

    public BusinessException(String code, String message, HttpStatus status) {
        super(message);
        this.code = code;
        this.status = status;
    }

    public String getCode() { return code; }
    public HttpStatus getStatus() { return status; }
}
