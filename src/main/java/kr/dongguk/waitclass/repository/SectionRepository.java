package kr.dongguk.waitclass.repository;

import kr.dongguk.waitclass.dto.Rows.LogEntry;
import kr.dongguk.waitclass.dto.Rows.SectionDetail;
import kr.dongguk.waitclass.dto.Rows.SectionRow;
import kr.dongguk.waitclass.dto.Rows.WaitEntry;
import kr.dongguk.waitclass.dto.Rows.SectionSearchCond;
import kr.dongguk.waitclass.dto.Rows.SectionView;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class SectionRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public SectionRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<SectionRow> SECTION_ROW = (rs, i) -> new SectionRow(
            rs.getInt("section_id"), rs.getInt("course_id"), rs.getString("semester"),
            rs.getInt("capacity"), rs.getInt("enrolled_count"), rs.getInt("credits"));

    /** 정렬 기준 화이트리스트: 사용자 입력이 ORDER BY에 직접 들어가지 않게 함 (REQ-16) */
    private static final Map<String, String> SORTS = Map.of(
            "course", "c.course_code, s.section_no",
            "remaining", "remaining DESC, c.course_code, s.section_no",
            "wait", "wait_count DESC, c.course_code, s.section_no");

    private static final String SEARCH_WHERE = """
            WHERE s.semester = :semester
              AND (CAST(:deptId AS INTEGER) IS NULL OR c.dept_id = :deptId)
              AND (CAST(:credits AS SMALLINT) IS NULL OR c.credits = :credits)
              AND (CAST(:keyword AS TEXT) IS NULL OR c.title ILIKE '%' || :keyword || '%')
              AND (CAST(:onlyOpen AS BOOLEAN) IS NOT TRUE OR s.enrolled_count < s.capacity)
            """;

    /** QRY-01 분반 복합 조건 검색 */
    public List<SectionView> search(SectionSearchCond cond, int size, int offset) {
        String orderBy = SORTS.getOrDefault(cond.sort() == null ? "course" : cond.sort(), SORTS.get("course"));
        String sql = """
                SELECT s.section_id, c.course_code, c.title, c.credits, d.dept_name,
                       s.section_no, s.professor, s.capacity, s.enrolled_count,
                       s.capacity - s.enrolled_count AS remaining,
                       (SELECT COUNT(*) FROM waitlist w WHERE w.section_id = s.section_id) AS wait_count
                FROM section s
                JOIN course c     ON c.course_id = s.course_id
                JOIN department d ON d.dept_id = c.dept_id
                """ + SEARCH_WHERE + "ORDER BY " + orderBy + "\nLIMIT :size OFFSET :offset";
        return jdbc.query(sql, searchParams(cond).addValue("size", size).addValue("offset", offset),
                (rs, i) -> new SectionView(rs.getInt("section_id"), rs.getString("course_code"),
                        rs.getString("title"), rs.getInt("credits"), rs.getString("dept_name"),
                        rs.getInt("section_no"), rs.getString("professor"), rs.getInt("capacity"),
                        rs.getInt("enrolled_count"), rs.getInt("remaining"), rs.getLong("wait_count")));
    }

    /** QRY-02 검색 결과 건수 */
    public long count(SectionSearchCond cond) {
        String sql = """
                SELECT COUNT(*)
                FROM section s
                JOIN course c ON c.course_id = s.course_id
                """ + SEARCH_WHERE;
        Long n = jdbc.queryForObject(sql, searchParams(cond), Long.class);
        return n == null ? 0 : n;
    }

    private static MapSqlParameterSource searchParams(SectionSearchCond c) {
        return new MapSqlParameterSource()
                .addValue("semester", c.semester())
                .addValue("deptId", c.deptId())
                .addValue("credits", c.credits())
                .addValue("keyword", c.keyword() == null || c.keyword().isBlank() ? null : c.keyword().trim())
                .addValue("onlyOpen", c.onlyOpen());
    }

    /** QRY-03 분반 잠금 조회 */
    public Optional<SectionRow> lockSection(int sectionId) {
        return jdbc.query("""
                SELECT s.section_id, s.course_id, s.semester, s.capacity,
                       s.enrolled_count, c.credits
                FROM section s
                JOIN course c ON c.course_id = s.course_id
                WHERE s.section_id = :sectionId
                FOR UPDATE OF s
                """, Map.of("sectionId", sectionId), SECTION_ROW).stream().findFirst();
    }

    /** QRY-06 대기자 존재 여부 */
    public boolean hasWaiter(int sectionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM waitlist
                               WHERE section_id = :sectionId) AS has_waiter
                """, Map.of("sectionId", sectionId), Boolean.class));
    }

    /** QRY-25 빈자리 여부 (분반 행은 이미 잠긴 상태에서 호출). 자동 승급 시 대기자 검사 전에 확인 */
    public boolean hasSeat(int sectionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT enrolled_count < capacity FROM section WHERE section_id = :sectionId",
                Map.of("sectionId", sectionId), Boolean.class));
    }

    /** QRY-07 수강 인원 증가(조건부). 영향 행 0이면 마감 */
    public boolean incrementIfAvailable(int sectionId) {
        return jdbc.update("""
                UPDATE section
                SET enrolled_count = enrolled_count + 1
                WHERE section_id = :sectionId
                  AND enrolled_count < capacity
                """, Map.of("sectionId", sectionId)) == 1;
    }

    /** QRY-14 수강 인원 감소 */
    public void decrement(int sectionId) {
        jdbc.update("""
                UPDATE section
                SET enrolled_count = enrolled_count - 1
                WHERE section_id = :sectionId
                """, Map.of("sectionId", sectionId));
    }

    /** QRY-17 두 분반 순서 고정 잠금 (section_id 오름차순) */
    public List<SectionRow> lockTwoOrdered(int fromSectionId, int toSectionId) {
        return jdbc.query("""
                SELECT s.section_id, s.course_id, s.semester, s.capacity, s.enrolled_count, c.credits
                FROM section s
                JOIN course c ON c.course_id = s.course_id
                WHERE s.section_id IN (:fromSectionId, :toSectionId)
                ORDER BY s.section_id
                FOR UPDATE OF s
                """, Map.of("fromSectionId", fromSectionId, "toSectionId", toSectionId), SECTION_ROW);
    }

    /** QRY-18 분반 등록 */
    public int insert(int courseId, String semester, int sectionNo, String professor, int capacity) {
        Integer id = jdbc.queryForObject("""
                INSERT INTO section (course_id, semester, section_no, professor, capacity)
                VALUES (:courseId, :semester, :sectionNo, :professor, :capacity)
                RETURNING section_id
                """, new MapSqlParameterSource()
                .addValue("courseId", courseId).addValue("semester", semester)
                .addValue("sectionNo", sectionNo).addValue("professor", professor)
                .addValue("capacity", capacity), Integer.class);
        return id == null ? 0 : id;
    }

    /** QRY-19 정원 변경 */
    public void updateCapacity(int sectionId, int newCapacity) {
        jdbc.update("""
                UPDATE section
                SET capacity = :newCapacity
                WHERE section_id = :sectionId
                """, Map.of("newCapacity", newCapacity, "sectionId", sectionId));
    }

    /** QRY-28 분반 상세 (관리자 시연 도구용, 잠금 없이 조회: 인원, 실제 수강 행 수, 대기자 학번·순번, 최근 이력 8건) */
    public Optional<SectionDetail> findDetail(int sectionId) {
        Map<String, Object> p = Map.of("sectionId", sectionId);
        List<WaitEntry> waits = jdbc.query("""
                SELECT ROW_NUMBER() OVER (ORDER BY waitlist_id) AS position, student_id, requested_at
                FROM waitlist WHERE section_id = :sectionId ORDER BY waitlist_id
                """, p, (rs, i) -> new WaitEntry(rs.getLong("position"), rs.getLong("student_id"),
                rs.getObject("requested_at", OffsetDateTime.class)));
        List<LogEntry> logs = jdbc.query("""
                SELECT log_id, action, student_id, detail, created_at
                FROM enrollment_log WHERE section_id = :sectionId
                ORDER BY log_id DESC LIMIT 8
                """, p, (rs, i) -> new LogEntry(rs.getLong("log_id"), rs.getString("action"),
                rs.getLong("student_id"), rs.getString("detail"), rs.getObject("created_at", OffsetDateTime.class)));
        return jdbc.query("""
                SELECT s.section_id, c.course_code, c.title, c.credits, s.section_no, s.professor,
                       s.capacity, s.enrolled_count,
                       (SELECT COUNT(*) FROM enrollment e WHERE e.section_id = s.section_id) AS enrolled_rows
                FROM section s JOIN course c ON c.course_id = s.course_id
                WHERE s.section_id = :sectionId
                """, p, (rs, i) -> new SectionDetail(rs.getInt("section_id"), rs.getString("course_code"),
                rs.getString("title"), rs.getInt("credits"), rs.getInt("section_no"), rs.getString("professor"),
                rs.getInt("capacity"), rs.getInt("enrolled_count"), rs.getLong("enrolled_rows"), waits, logs))
                .stream().findFirst();
    }
}
