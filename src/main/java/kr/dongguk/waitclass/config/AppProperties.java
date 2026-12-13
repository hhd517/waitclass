package kr.dongguk.waitclass.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** application.yml의 app.* 설정. 시연용 값은 환경변수(APP_DEMO_ISOLATION 등)로 바꾼다. */
@ConfigurationProperties("app")
public record AppProperties(Auth auth, Retry retry, Demo demo, Fault fault) {

    /** tokenTtlSeconds: 로그인 토큰 유효 시간 (기본 2시간), cleanupIntervalMs: 만료 토큰 정리 주기 (기본 10분) */
    public record Auth(long tokenTtlSeconds, long cleanupIntervalMs) {}

    public record Retry(int maxAttempts) {}

    /** isolation: SERIALIZABLE(기본) / READ_COMMITTED(SC-04 비교) / REPEATABLE_READ */
    public record Demo(String isolation, boolean unorderedLock) {}

    /** promote: 승급 직전 강제 예외(SC-03), delayMs: 트랜잭션 중간 지연(동시성 시연) */
    public record Fault(boolean promote, long delayMs) {}
}
