package kr.dongguk.waitclass.repository;

import kr.dongguk.waitclass.dto.Rows.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@Repository
public class StatsRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public StatsRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** QRY-20 분반별 충원율·대기 인원 */
    public List<FillRateRow> fillRate(String semester, double minFillRate) {
        return jdbc.query("""
                SELECT s.section_id, c.course_code, c.title, s.section_no,
                       s.capacity, s.enrolled_count,
                       ROUND(100.0 * s.enrolled_count / s.capacity, 1) AS fill_rate,
                       COUNT(w.waitlist_id) AS wait_count
                FROM section s
                JOIN course c        ON c.course_id = s.course_id
                LEFT JOIN waitlist w ON w.section_id = s.section_id
                WHERE s.semester = :semester
                GROUP BY s.section_id, c.course_code, c.title
                HAVING 100.0 * s.enrolled_count / s.capacity >= :minFillRate
                ORDER BY fill_rate DESC, wait_count DESC
                """, Map.of("semester", semester, "minFillRate", minFillRate),
                (rs, i) -> new FillRateRow(rs.getInt("section_id"), rs.getString("course_code"),
                        rs.getString("title"), rs.getInt("section_no"), rs.getInt("capacity"),
                        rs.getInt("enrolled_count"), rs.getDouble("fill_rate"), rs.getLong("wait_count")));
    }

    /** QRY-21 기간별 처리 건수 */
    public List<DailyActionCount> actionCountsByDay(OffsetDateTime from, OffsetDateTime to) {
        return jdbc.query("""
                SELECT date_trunc('day', l.created_at AT TIME ZONE 'Asia/Seoul') AS day,
                       l.action, COUNT(*) AS cnt
                FROM enrollment_log l
                WHERE l.created_at >= :fromTs AND l.created_at < :toTs
                GROUP BY 1, 2
                ORDER BY 1, 2
                """, Map.of("fromTs", from, "toTs", to),
                (rs, i) -> new DailyActionCount(rs.getTimestamp("day").toLocalDateTime().toLocalDate().toString(),
                        rs.getString("action"), rs.getLong("cnt")));
    }

    /** QRY-22 경쟁률 상위 분반 */
    public List<CompetitionRow> competition(String semester, int limit) {
        return jdbc.query("""
                WITH demand AS (
                  SELECT s.section_id, s.capacity,
                         s.enrolled_count + COUNT(w.waitlist_id) AS applicants
                  FROM section s
                  LEFT JOIN waitlist w ON w.section_id = s.section_id
                  WHERE s.semester = :semester
                  GROUP BY s.section_id
                )
                SELECT RANK() OVER (ORDER BY d.applicants::numeric / d.capacity DESC) AS rnk,
                       c.title, s.section_no, d.applicants, d.capacity,
                       ROUND(d.applicants::numeric / d.capacity, 2) AS competition
                FROM demand d
                JOIN section s ON s.section_id = d.section_id
                JOIN course c  ON c.course_id = s.course_id
                ORDER BY rnk
                LIMIT :limit
                """, Map.of("semester", semester, "limit", limit),
                (rs, i) -> new CompetitionRow(rs.getLong("rnk"), rs.getString("title"), rs.getInt("section_no"),
                        rs.getLong("applicants"), rs.getInt("capacity"), rs.getDouble("competition")));
    }

    /** QRY-23 정원·인원 정합성 점검 (0행이면 정상) */
    public List<CountMismatch> countMismatches() {
        return jdbc.query("""
                SELECT s.section_id, s.capacity, s.enrolled_count,
                       COUNT(e.student_id) AS actual_count
                FROM section s
                LEFT JOIN enrollment e ON e.section_id = s.section_id
                GROUP BY s.section_id
                HAVING s.enrolled_count <> COUNT(e.student_id)
                    OR COUNT(e.student_id) > s.capacity
                """, Map.of(),
                (rs, i) -> new CountMismatch(rs.getInt("section_id"), rs.getInt("capacity"),
                        rs.getInt("enrolled_count"), rs.getLong("actual_count")));
    }

    /** QRY-24 학점 상한 위반 점검 (0행이면 정상) */
    public List<CreditViolation> creditViolations(String semester) {
        return jdbc.query("""
                SELECT e.student_id, st.max_credits, SUM(c.credits) AS total_credits
                FROM enrollment e
                JOIN course c   ON c.course_id = e.course_id
                JOIN student st ON st.student_id = e.student_id
                WHERE e.semester = :semester
                GROUP BY e.student_id, st.max_credits
                HAVING SUM(c.credits) > st.max_credits
                """, Map.of("semester", semester),
                (rs, i) -> new CreditViolation(rs.getLong("student_id"), rs.getInt("max_credits"),
                        rs.getLong("total_credits")));
    }
}
