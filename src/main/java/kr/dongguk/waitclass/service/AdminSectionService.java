package kr.dongguk.waitclass.service;

import kr.dongguk.waitclass.dto.Results.CapacityResult;
import kr.dongguk.waitclass.dto.Rows.SectionRow;
import kr.dongguk.waitclass.error.InvalidCapacityException;
import kr.dongguk.waitclass.error.SectionNotFoundException;
import kr.dongguk.waitclass.repository.SectionRepository;
import kr.dongguk.waitclass.tx.TxRetryExecutor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.List;

import static kr.dongguk.waitclass.dto.Results.retriesOrNull;

/** 분반 등록(FUNC-09), 정원 변경(FUNC-10) */
@Service
public class AdminSectionService {
    private final SectionRepository sections;
    private final EnrollmentService enrollmentService;
    private final TxRetryExecutor tx;

    public AdminSectionService(SectionRepository sections, EnrollmentService enrollmentService, TxRetryExecutor tx) {
        this.sections = sections;
        this.enrollmentService = enrollmentService;
        this.tx = tx;
    }

    /** FUNC-09: CHECK·UNIQUE·FK 위반은 GlobalExceptionHandler가 SQLSTATE로 변환 */
    public int createSection(int courseId, String semester, int sectionNo, String professor, int capacity) {
        return sections.insert(courseId, semester, sectionNo, professor, capacity);    // QRY-18
    }

    /** FUNC-10: 정원 변경 + 늘어난 자리만큼 대기자 승급을 하나의 트랜잭션으로 */
    public CapacityResult updateCapacity(int sectionId, int newCapacity) {
        List<Long> promoted = tx.executeWithRetry(() -> {
            SectionRow s = sections.lockSection(sectionId).orElseThrow(SectionNotFoundException::new); // QRY-03
            if (newCapacity < 1 || newCapacity < s.enrolledCount()) throw new InvalidCapacityException();
            try {
                sections.updateCapacity(sectionId, newCapacity);                                     // QRY-19
            } catch (DataIntegrityViolationException e) {
                throw new InvalidCapacityException();   // ck_section_count / capacity > 0 위반
            }
            SectionRow updated = new SectionRow(s.sectionId(), s.courseId(), s.semester(), newCapacity,
                    s.enrolledCount(), s.credits());
            return enrollmentService.promoteUntilFull(updated);                                      // FUNC-04 반복
        });
        return new CapacityResult(sectionId, newCapacity, promoted, retriesOrNull(TxRetryExecutor.lastRetries()));
    }
}
