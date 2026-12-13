package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

public class CreditLimitExceededException extends BusinessException {
    public CreditLimitExceededException(int maxCredits) {
        super("CREDIT_LIMIT_EXCEEDED", maxCredits + "학점을 초과할 수 없습니다.", HttpStatus.CONFLICT);
    }
}
