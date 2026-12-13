package kr.dongguk.waitclass.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** 질의 결과와 API 응답에 쓰는 레코드 모음 */
public final class Rows {
    private Rows() {}

    public record SectionRow(int sectionId, int courseId, String semester, int capacity,
                             int enrolledCount, int credits) {}

    public record DupCheck(boolean dupCourse, boolean dupWait) {}

    public record CreditInfo(int maxCredits, int currentCredits) {}

    public record Waiter(long waitlistId, long studentId) {}

    public record SectionView(int sectionId, String courseCode, String title, int credits, String deptName,
                              int sectionNo, String professor, int capacity, int enrolledCount,
                              int remaining, long waitCount) {}

    public record Page<T>(long total, int page, int size, List<T> items) {}

    public record SectionSearchCond(String semester, Integer deptId, Integer credits, String keyword,
                                    Boolean onlyOpen, String sort) {}

    public record MyEnrollment(int sectionId, String courseCode, String title, int credits, int sectionNo, String professor,
                               String enrollType, OffsetDateTime enrolledAt) {}

    public record MyWait(int sectionId, String title, int sectionNo, long position, OffsetDateTime requestedAt) {}

    public record MyStatus(long studentId, String semester, int totalCredits, List<MyEnrollment> enrollments,
                           List<MyWait> waitlist) {}

    public record FillRateRow(int sectionId, String courseCode, String title, int sectionNo, int capacity,
                              int enrolledCount, double fillRate, long waitCount) {}

    public record DailyActionCount(String day, String action, long count) {}

    public record CompetitionRow(long rank, String title, int sectionNo, long applicants, int capacity,
                                 double competition) {}

    public record CountMismatch(int sectionId, int capacity, int enrolledCount, long actualCount) {}

    public record CreditViolation(long studentId, int maxCredits, long totalCredits) {}

    public record WaitEntry(long position, long studentId, OffsetDateTime requestedAt) {}

    public record LogEntry(long logId, String action, long studentId, String detail, OffsetDateTime createdAt) {}

    public record SectionDetail(int sectionId, String courseCode, String title, int credits, int sectionNo,
                                String professor, int capacity, int enrolledCount, long enrolledRows,
                                List<WaitEntry> waitlist, List<LogEntry> recentLogs) {}

    public record ConsistencyReport(boolean ok, List<CountMismatch> countMismatches,
                                    List<CreditViolation> creditViolations) {}
}
