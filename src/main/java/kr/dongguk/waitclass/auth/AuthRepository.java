package kr.dongguk.waitclass.auth;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Optional;

@Repository
public class AuthRepository {
    public record StudentCredential(long studentId, String name, String passwordHash) {}
    public record AdminCredential(int adminId, String name, String passwordHash) {}

    private final NamedParameterJdbcTemplate jdbc;

    public AuthRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** QRY-26 학생 로그인 정보 조회 */
    public Optional<StudentCredential> findStudent(long studentId) {
        return jdbc.query("""
                SELECT student_id, name, password_hash
                FROM student
                WHERE student_id = :studentId
                """, Map.of("studentId", studentId),
                (rs, i) -> new StudentCredential(rs.getLong("student_id"), rs.getString("name"),
                        rs.getString("password_hash"))).stream().findFirst();
    }

    /** QRY-27 관리자 로그인 정보 조회 */
    public Optional<AdminCredential> findAdmin(String loginId) {
        return jdbc.query("""
                SELECT admin_id, name, password_hash
                FROM admin_account
                WHERE login_id = :loginId
                """, Map.of("loginId", loginId),
                (rs, i) -> new AdminCredential(rs.getInt("admin_id"), rs.getString("name"),
                        rs.getString("password_hash"))).stream().findFirst();
    }
}
