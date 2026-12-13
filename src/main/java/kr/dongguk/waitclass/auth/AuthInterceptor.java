package kr.dongguk.waitclass.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.dongguk.waitclass.error.ForbiddenException;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 역할별 권한 검사 (FUNC-18).
 * 요청 URL 문자열을 비교하지 않고, Spring이 요청을 연결한 컨트롤러 메서드의 @Access 값으로 판단한다.
 * 그래서 URL 인코딩(%61dmin), 경로 매개변수(;x) 같은 변형으로 관리자 검사를 건너뛸 수 없다.
 * @Access가 없는 API 메서드는 기본으로 거부한다.
 * 학생 본인 학번 검사는 컨트롤러에서 요청의 학번과 로그인한 학번을 비교한다.
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {
    public static final String PRINCIPAL = "waitclass.principal";
    private final AuthService auth;

    public AuthInterceptor(AuthService auth) {
        this.auth = auth;
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        if (!(handler instanceof HandlerMethod hm)) return true;          // 정적 화면 파일(html, css)

        Access access = AnnotatedElementUtils.findMergedAnnotation(hm.getMethod(), Access.class);
        if (access == null) access = AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), Access.class);
        if (access == null) throw new ForbiddenException("접근 권한이 정의되지 않은 기능입니다.");   // 기본 거부
        if (access.value() == Access.Level.PUBLIC) return true;

        Principal p = auth.authenticate(bearer(req));                     // 없거나 만료 → 401
        switch (access.value()) {
            case ADMIN -> { if (!p.isAdmin()) throw new ForbiddenException("관리자만 사용할 수 있는 기능입니다."); }
            case STUDENT -> { if (!p.isStudent()) throw new ForbiddenException("학생만 사용할 수 있는 기능입니다."); }
            default -> { }
        }
        req.setAttribute(PRINCIPAL, p);
        return true;
    }

    public static String bearer(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        return h != null && h.startsWith("Bearer ") ? h.substring(7).trim() : null;
    }
}
