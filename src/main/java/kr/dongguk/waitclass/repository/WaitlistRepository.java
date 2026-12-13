package kr.dongguk.waitclass.repository;

import kr.dongguk.waitclass.dto.Rows.MyWait;
import kr.dongguk.waitclass.dto.Rows.Waiter;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class WaitlistRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public WaitlistRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** QRY-09 대기 등록. waitlist_id(IDENTITY)가 신청 순서 */
    public long insert(long studentId, int sectionId) {
        Long id = jdbc.queryForObject("""
                INSERT INTO waitlist (student_id, section_id)
                VALUES (:studentId, :sectionId)
                RETURNING waitlist_id
                """, Map.of("studentId", studentId, "sectionId", sectionId), Long.class);
        return id == null ? 0 : id;
    }

    /** 응답 표시용 현재 순번: 같은 분반에서 나보다 먼저 신청한 대기자 수 + 1 (QRY-16과 같은 기준) */
    public long positionOf(int sectionId, long waitlistId) {
        Long n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM waitlist
                WHERE section_id = :sectionId AND waitlist_id <= :waitlistId
                """, Map.of("sectionId", sectionId, "waitlistId", waitlistId), Long.class);
        return n == null ? 0 : n;
    }

    /** QRY-12 대기 1순위 잠금 조회 */
    public Optional<Waiter> lockFirst(int sectionId) {
        return jdbc.query("""
                SELECT waitlist_id, student_id
                FROM waitlist
                WHERE section_id = :sectionId
                ORDER BY waitlist_id
                LIMIT 1
                FOR UPDATE
                """, Map.of("sectionId", sectionId),
                (rs, i) -> new Waiter(rs.getLong("waitlist_id"), rs.getLong("student_id")))
                .stream().findFirst();
    }

    /** QRY-13 대기 삭제 */
    public boolean delete(long studentId, int sectionId) {
        return !jdbc.query("""
                DELETE FROM waitlist
                WHERE student_id = :studentId AND section_id = :sectionId
                RETURNING waitlist_id
                """, Map.of("studentId", studentId, "sectionId", sectionId),
                (rs, i) -> rs.getLong(1)).isEmpty();
    }

    /** QRY-16 내 대기순번 조회 (순번은 저장하지 않고 ROW_NUMBER로 계산) */
    public List<MyWait> findMine(long studentId, String semester) {
        return jdbc.query("""
                WITH ranked AS (
                  SELECT w.section_id, w.student_id, w.requested_at,
                         ROW_NUMBER() OVER (PARTITION BY w.section_id
                                            ORDER BY w.waitlist_id) AS position
                  FROM waitlist w
                  WHERE w.section_id IN (SELECT section_id FROM waitlist
                                         WHERE student_id = :studentId)
                )
                SELECT r.section_id, c.title, s.section_no, r.position, r.requested_at
                FROM ranked r
                JOIN section s ON s.section_id = r.section_id
                JOIN course c  ON c.course_id = s.course_id
                WHERE r.student_id = :studentId
                  AND s.semester = :semester
                ORDER BY r.requested_at
                """, Map.of("studentId", studentId, "semester", semester),
                (rs, i) -> new MyWait(rs.getInt("section_id"), rs.getString("title"), rs.getInt("section_no"),
                        rs.getLong("position"), rs.getObject("requested_at", OffsetDateTime.class)));
    }
}
