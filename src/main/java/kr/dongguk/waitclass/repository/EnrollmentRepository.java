package kr.dongguk.waitclass.repository;

import kr.dongguk.waitclass.dto.Rows.CreditInfo;
import kr.dongguk.waitclass.dto.Rows.DupCheck;
import kr.dongguk.waitclass.dto.Rows.MyEnrollment;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class EnrollmentRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public EnrollmentRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** QRY-04 중복 신청 확인 */
    public DupCheck checkDuplicate(long studentId, int courseId, String semester, int sectionId) {
        return jdbc.queryForObject("""
                SELECT
                  EXISTS (SELECT 1 FROM enrollment
                          WHERE student_id = :studentId AND course_id = :courseId
                            AND semester = :semester) AS dup_course,
                  EXISTS (SELECT 1 FROM waitlist
                          WHERE student_id = :studentId AND section_id = :sectionId) AS dup_wait
                """, new MapSqlParameterSource()
                        .addValue("studentId", studentId).addValue("courseId", courseId)
                        .addValue("semester", semester).addValue("sectionId", sectionId),
                (rs, i) -> new DupCheck(rs.getBoolean("dup_course"), rs.getBoolean("dup_wait")));
    }

    /** QRY-05 학생 현재 학점 합계. 학생이 없으면 empty */
    public Optional<CreditInfo> credits(long studentId, String semester) {
        return jdbc.query("""
                SELECT st.max_credits, COALESCE(SUM(c.credits), 0) AS current_credits
                FROM student st
                LEFT JOIN enrollment e ON e.student_id = st.student_id
                                      AND e.semester = :semester
                LEFT JOIN course c     ON c.course_id = e.course_id
                WHERE st.student_id = :studentId
                GROUP BY st.max_credits
                """, Map.of("semester", semester, "studentId", studentId),
                (rs, i) -> new CreditInfo(rs.getInt("max_credits"), rs.getInt("current_credits")))
                .stream().findFirst();
    }

    /** QRY-08 수강 등록 */
    public void insert(long studentId, int sectionId, int courseId, String semester, String enrollType) {
        jdbc.update("""
                INSERT INTO enrollment (student_id, section_id, course_id, semester, enroll_type)
                VALUES (:studentId, :sectionId, :courseId, :semester, :enrollType)
                """, new MapSqlParameterSource()
                .addValue("studentId", studentId).addValue("sectionId", sectionId)
                .addValue("courseId", courseId).addValue("semester", semester)
                .addValue("enrollType", enrollType));
    }

    /** QRY-11 수강 삭제. 반환 행이 없으면 empty */
    public Optional<Integer> delete(long studentId, int sectionId) {
        return jdbc.query("""
                DELETE FROM enrollment
                WHERE student_id = :studentId AND section_id = :sectionId
                RETURNING course_id
                """, Map.of("studentId", studentId, "sectionId", sectionId),
                (rs, i) -> rs.getInt("course_id")).stream().findFirst();
    }

    /** QRY-15 내 수강 목록 */
    public List<MyEnrollment> findMine(long studentId, String semester) {
        return jdbc.query("""
                SELECT e.section_id, c.course_code, c.title, c.credits, s.section_no, s.professor,
                       e.enroll_type, e.enrolled_at
                FROM enrollment e
                JOIN section s ON s.section_id = e.section_id
                JOIN course c  ON c.course_id = e.course_id
                WHERE e.student_id = :studentId AND e.semester = :semester
                ORDER BY c.course_code
                """, Map.of("studentId", studentId, "semester", semester),
                (rs, i) -> new MyEnrollment(rs.getInt("section_id"), rs.getString("course_code"), rs.getString("title"),
                        rs.getInt("credits"), rs.getInt("section_no"), rs.getString("professor"),
                        rs.getString("enroll_type"), rs.getObject("enrolled_at", OffsetDateTime.class)));
    }
}
