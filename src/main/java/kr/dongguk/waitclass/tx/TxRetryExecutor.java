package kr.dongguk.waitclass.tx;

import kr.dongguk.waitclass.config.AppProperties;
import kr.dongguk.waitclass.error.ConcurrencyRetryExhaustedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * FUNC-08 executeWithRetry.
 * 쓰기 트랜잭션을 SERIALIZABLE(기본)로 실행하고, SQLSTATE 40001(직렬화 실패)·40P01(교착 상태)이면
 * 트랜잭션 전체를 처음부터 다시 실행한다. 업무 예외는 재시도하지 않는다.
 */
@Component
public class TxRetryExecutor {
    private static final Logger log = LoggerFactory.getLogger(TxRetryExecutor.class);
    private static final ThreadLocal<Integer> LAST_RETRIES = ThreadLocal.withInitial(() -> 0);

    private final PlatformTransactionManager txManager;
    private final AppProperties props;

    public TxRetryExecutor(PlatformTransactionManager txManager, AppProperties props) {
        this.txManager = txManager;
        this.props = props;
    }

    public <T> T executeWithRetry(Supplier<T> work) {
        return execute(work, true);
    }

    public <T> T execute(Supplier<T> work, boolean retryEnabled) {
        int maxRetries = retryEnabled ? props.retry().maxAttempts() : 0;
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setIsolationLevel(isolationLevel());

        for (int attempt = 0; ; attempt++) {
            LAST_RETRIES.set(attempt);
            try {
                return template.execute(status -> work.get());
            } catch (RuntimeException e) {
                // SQL 실행 중이든 COMMIT 시점이든, 원인 체인의 SQLSTATE로 재시도 여부를 판단한다
                String state = sqlState(e);
                boolean retryable = "40001".equals(state) || "40P01".equals(state);
                if (!retryable) throw e;
                if (attempt >= maxRetries) {
                    throw new ConcurrencyRetryExhaustedException(state, attempt + 1);
                }
                log.info("SQLSTATE {} → 재시도 {}/{}", state, attempt + 1, maxRetries);
                sleepBackoff(attempt);
            }
        }
    }

    /** 요청 시작 시 이전 요청의 값이 남지 않도록 초기화 */
    public static void resetRetries() {
        LAST_RETRIES.set(0);
    }

    /** 마지막으로 실행한 트랜잭션의 재시도 횟수 (응답의 retries 값) */
    public static int lastRetries() {
        return LAST_RETRIES.get();
    }

    public String isolationName() {
        return props.demo().isolation().toUpperCase();
    }

    private int isolationLevel() {
        return switch (isolationName()) {
            case "READ_COMMITTED" -> TransactionDefinition.ISOLATION_READ_COMMITTED;
            case "REPEATABLE_READ" -> TransactionDefinition.ISOLATION_REPEATABLE_READ;
            default -> TransactionDefinition.ISOLATION_SERIALIZABLE;
        };
    }

    private static void sleepBackoff(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(10, 51) * (attempt + 1));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    public static String sqlState(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof SQLException se && se.getSQLState() != null) return se.getSQLState();
        }
        return null;
    }
}
