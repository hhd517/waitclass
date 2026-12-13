package kr.dongguk.waitclass.auth;

import java.time.Instant;

/** 로그인한 사용자. role이 STUDENT면 studentId, ADMIN이면 adminId를 가진다. */
public record Principal(Role role, Long studentId, Integer adminId, String name, Instant expiresAt) {
    public enum Role { STUDENT, ADMIN }

    public boolean isStudent() { return role == Role.STUDENT; }
    public boolean isAdmin() { return role == Role.ADMIN; }
}
