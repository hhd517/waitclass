package kr.dongguk.waitclass.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** FUNC-14 logAction. 반드시 호출한 업무 트랜잭션 안에서만 실행 (롤백되면 이력도 남지 않음) */
@Repository
public class EnrollmentLogRepository {
    public enum LogAction { ENROLL, WAITLIST, CANCEL, WAIT_CANCEL, PROMOTE, PROMOTE_SKIP, CHANGE }

    private final NamedParameterJdbcTemplate jdbc;

    public EnrollmentLogRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** QRY-10 처리 이력 기록 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void logAction(long studentId, int sectionId, LogAction action, String detail) {
        jdbc.update("""
                INSERT INTO enrollment_log (student_id, section_id, action, detail)
                VALUES (:studentId, :sectionId, :action, :detail)
                """, new MapSqlParameterSource()
                .addValue("studentId", studentId).addValue("sectionId", sectionId)
                .addValue("action", action.name()).addValue("detail", detail));
    }
}
