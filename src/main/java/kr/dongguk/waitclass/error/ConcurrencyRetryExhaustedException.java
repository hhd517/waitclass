package kr.dongguk.waitclass.error;

import org.springframework.http.HttpStatus;

/** 직렬화 실패(40001)·교착 상태(40P01)가 재시도 후에도 계속되거나, 재시도를 끈 시연 모드에서 발생한 경우. */
public class ConcurrencyRetryExhaustedException extends BusinessException {
    public ConcurrencyRetryExhaustedException(String sqlState, int attempts) {
        super("40P01".equals(sqlState) ? "DEADLOCK" : "SERIALIZATION_FAILURE",
              ("40P01".equals(sqlState) ? "deadlock detected (40P01)" : "could not serialize access (40001)")
                      + (attempts > 1 ? ", " + attempts + "회 시도 후 실패" : ""),
              HttpStatus.CONFLICT);
    }
}
