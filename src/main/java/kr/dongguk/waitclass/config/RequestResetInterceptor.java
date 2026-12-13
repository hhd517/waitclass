package kr.dongguk.waitclass.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.dongguk.waitclass.auth.AuthInterceptor;
import kr.dongguk.waitclass.tx.TxRetryExecutor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 요청마다 재시도 횟수(ThreadLocal)를 0으로 초기화해 이전 요청 값이 응답에 섞이지 않게 한다 */
@Configuration
public class RequestResetInterceptor implements HandlerInterceptor, WebMvcConfigurer {
    private final AuthInterceptor authInterceptor;

    public RequestResetInterceptor(AuthInterceptor authInterceptor) {
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**").order(0);
        registry.addInterceptor(authInterceptor).addPathPatterns("/api/**").order(1);   // 인증·역할 검사
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        TxRetryExecutor.resetRetries();
        return true;
    }
}
