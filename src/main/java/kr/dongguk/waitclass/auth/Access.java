package kr.dongguk.waitclass.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 컨트롤러(클래스) 또는 메서드에 붙이는 접근 권한.
 * URL 문자열이 아니라 요청을 실제로 처리할 메서드 기준으로 검사하므로
 * %61dmin, ;x 같은 경로 변형으로 우회할 수 없다. 메서드에 붙은 값이 클래스 값보다 우선한다.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Access {
    Level value();

    enum Level {
        PUBLIC,         // 로그인 없이 호출 가능
        AUTHENTICATED,  // 로그인한 누구나 (로그아웃, 내 정보)
        STUDENT,        // 학생만 (본인 학번 검사는 컨트롤러에서)
        ADMIN           // 관리자만
    }
}
