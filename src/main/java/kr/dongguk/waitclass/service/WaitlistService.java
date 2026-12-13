package kr.dongguk.waitclass.service;

import kr.dongguk.waitclass.dto.Rows.MyEnrollment;
import kr.dongguk.waitclass.dto.Rows.MyStatus;
import kr.dongguk.waitclass.dto.Rows.MyWait;
import kr.dongguk.waitclass.error.WaitlistNotFoundException;
import kr.dongguk.waitclass.repository.EnrollmentLogRepository;
import kr.dongguk.waitclass.repository.EnrollmentLogRepository.LogAction;
import kr.dongguk.waitclass.repository.EnrollmentRepository;
import kr.dongguk.waitclass.repository.WaitlistRepository;
import kr.dongguk.waitclass.tx.TxRetryExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 대기 취소(FUNC-05), 내 수강·대기 현황(FUNC-06) */
@Service
public class WaitlistService {
    private final WaitlistRepository waitlists;
    private final EnrollmentRepository enrollments;
    private final EnrollmentLogRepository logs;
    private final TxRetryExecutor tx;

    public WaitlistService(WaitlistRepository waitlists, EnrollmentRepository enrollments,
                           EnrollmentLogRepository logs, TxRetryExecutor tx) {
        this.waitlists = waitlists;
        this.enrollments = enrollments;
        this.logs = logs;
        this.tx = tx;
    }

    /** FUNC-05: 다른 대기자의 순번은 조회 시 계산하므로 갱신할 필요가 없다 */
    public void cancelWaitlist(long studentId, int sectionId) {
        tx.executeWithRetry(() -> {
            if (!waitlists.delete(studentId, sectionId)) throw new WaitlistNotFoundException();   // QRY-13
            logs.logAction(studentId, sectionId, LogAction.WAIT_CANCEL, null);                   // QRY-10
            return null;
        });
    }

    /** FUNC-06 */
    @Transactional(readOnly = true)
    public MyStatus getMyStatus(long studentId, String semester) {
        List<MyEnrollment> mine = enrollments.findMine(studentId, semester);   // QRY-15
        List<MyWait> waits = waitlists.findMine(studentId, semester);           // QRY-16
        int total = mine.stream().mapToInt(MyEnrollment::credits).sum();
        return new MyStatus(studentId, semester, total, mine, waits);
    }
}
