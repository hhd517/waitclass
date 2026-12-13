package kr.dongguk.waitclass.config;

import kr.dongguk.waitclass.tx.TxRetryExecutor;
import org.springframework.stereotype.Component;

/** 시연용 장애 주입. 기본값에서는 아무 일도 하지 않는다. */
@Component
public class FaultInjector {
    private final AppProperties props;

    public FaultInjector(AppProperties props) {
        this.props = props;
    }

    /** 두 트랜잭션이 겹치는 구간을 만들기 위한 지연 (APP_FAULT_DELAY_MS). 첫 시도에서만 지연하고 재시도 때는 바로 진행 */
    public void delay() {
        long ms = props.fault().delayMs();
        if (ms <= 0 || TxRetryExecutor.lastRetries() > 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 자동 승급 중 강제 오류 (APP_FAULT_PROMOTE=true) */
    public void beforePromoteInsert() {
        if (props.fault().promote()) {
            throw new IllegalStateException("forced failure during promotion (rolled back)");
        }
    }
}
