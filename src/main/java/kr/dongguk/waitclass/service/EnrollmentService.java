package kr.dongguk.waitclass.service;

import kr.dongguk.waitclass.config.AppProperties;
import kr.dongguk.waitclass.config.FaultInjector;
import kr.dongguk.waitclass.dto.Results.CancelResult;
import kr.dongguk.waitclass.dto.Results.ChangeResult;
import kr.dongguk.waitclass.dto.Results.EnrollResult;
import kr.dongguk.waitclass.dto.Rows.CreditInfo;
import kr.dongguk.waitclass.dto.Rows.DupCheck;
import kr.dongguk.waitclass.dto.Rows.SectionRow;
import kr.dongguk.waitclass.dto.Rows.Waiter;
import kr.dongguk.waitclass.error.*;
import kr.dongguk.waitclass.repository.EnrollmentLogRepository;
import kr.dongguk.waitclass.repository.EnrollmentLogRepository.LogAction;
import kr.dongguk.waitclass.repository.EnrollmentRepository;
import kr.dongguk.waitclass.repository.SectionRepository;
import kr.dongguk.waitclass.repository.WaitlistRepository;
import kr.dongguk.waitclass.tx.TxRetryExecutor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static kr.dongguk.waitclass.dto.Results.retriesOrNull;

/** 수강신청(FUNC-02), 취소(FUNC-03), 자동 승급(FUNC-04), 분반 변경(FUNC-07) */
@Service
public class EnrollmentService {
    private final SectionRepository sections;
    private final EnrollmentRepository enrollments;
    private final WaitlistRepository waitlists;
    private final EnrollmentLogRepository logs;
    private final TxRetryExecutor tx;
    private final FaultInjector fault;
    private final AppProperties props;

    public EnrollmentService(SectionRepository sections, EnrollmentRepository enrollments,
                             WaitlistRepository waitlists, EnrollmentLogRepository logs,
                             TxRetryExecutor tx, FaultInjector fault, AppProperties props) {
        this.sections = sections;
        this.enrollments = enrollments;
        this.waitlists = waitlists;
        this.logs = logs;
        this.tx = tx;
        this.fault = fault;
        this.props = props;
    }

    // ---------------------------------------------------------------- FUNC-02
    public EnrollResult enroll(long studentId, int sectionId) {
        EnrollResult r = tx.executeWithRetry(() -> doEnroll(studentId, sectionId));
        return new EnrollResult(r.result(), r.sectionId(), r.enrolledCount(), r.capacity(), r.position(),
                retriesOrNull(TxRetryExecutor.lastRetries()));
    }

    private EnrollResult doEnroll(long studentId, int sectionId) {
        // ① 분반 행 잠금 (QRY-03)
        SectionRow s = sections.lockSection(sectionId).orElseThrow(SectionNotFoundException::new);

        // ② 중복 확인 (QRY-04): 같은 과목 확정 또는 같은 분반 대기 중이면 거절
        DupCheck dup = enrollments.checkDuplicate(studentId, s.courseId(), s.semester(), sectionId);
        if (dup.dupCourse() || dup.dupWait()) throw new DuplicateEnrollmentException();

        // ③ 대기자 여부 (QRY-06) → ④ 대기자가 없고 조건부 인원 증가(QRY-07)가 성공하면 즉시 확정
        if (!sections.hasWaiter(sectionId) && sections.incrementIfAvailable(sectionId)) {
            CreditInfo c = enrollments.credits(studentId, s.semester())          // QRY-05
                    .orElseThrow(StudentNotFoundException::new);
            fault.delay();   // 시연용: 두 트랜잭션이 모두 학점을 읽은 뒤 쓰도록 겹치는 구간을 만든다
            if (c.currentCredits() + s.credits() > c.maxCredits()) {
                throw new CreditLimitExceededException(c.maxCredits());       // 인원 증가까지 전체 롤백
            }
            enrollments.insert(studentId, sectionId, s.courseId(), s.semester(), "DIRECT");   // QRY-08
            logs.logAction(studentId, sectionId, LogAction.ENROLL, null);                  // QRY-10
            return new EnrollResult("ENROLLED", sectionId, s.enrolledCount() + 1, s.capacity(), null, null);
        }

        // ⑤ 마감이거나 대기자가 있으면 학점 확인 없이 대기 등록 (QRY-09). 학점은 승급 시점에 확인
        long waitlistId = waitlists.insert(studentId, sectionId);
        logs.logAction(studentId, sectionId, LogAction.WAITLIST, null);
        return new EnrollResult("WAITLISTED", sectionId, null, null,
                waitlists.positionOf(sectionId, waitlistId), null);
    }

    // ---------------------------------------------------------------- FUNC-03
    public CancelResult cancelEnrollment(long studentId, int sectionId) {
        Optional<Long> promoted = tx.executeWithRetry(() -> doCancel(studentId, sectionId));
        return new CancelResult("CANCELED", sectionId, promoted.isPresent(),
                retriesOrNull(TxRetryExecutor.lastRetries()));
    }

    private Optional<Long> doCancel(long studentId, int sectionId) {
        SectionRow s = sections.lockSection(sectionId).orElseThrow(SectionNotFoundException::new);   // QRY-03
        enrollments.delete(studentId, sectionId).orElseThrow(EnrollmentNotFoundException::new);     // QRY-11
        sections.decrement(sectionId);                                                               // QRY-14
        logs.logAction(studentId, sectionId, LogAction.CANCEL, null);
        fault.delay();   // 시연용: 이 구간에서 서버를 종료하거나 연결을 끊어 롤백을 확인
        return promoteNextWaiter(s);                                                                 // FUNC-04
    }

    // ---------------------------------------------------------------- FUNC-04
    /**
     * 호출한 트랜잭션 안에서만 실행. 잠금 순서는 section(이미 잠금) → waitlist.
     * 자격(같은 과목 확정 여부, 학점 상한)이 없는 대기자는 제외(PROMOTE_SKIP)하고 다음 순위를 확인한다.
     */
    Optional<Long> promoteNextWaiter(SectionRow s) {
        while (true) {
            // 빈자리가 없으면 대기자를 검사하지 않는다 (자격 없는 대기자를 자리도 없는데 지우지 않도록)
            if (!sections.hasSeat(s.sectionId())) return Optional.empty();
            Optional<Waiter> first = waitlists.lockFirst(s.sectionId());                    // QRY-12
            if (first.isEmpty()) return Optional.empty();
            long st = first.get().studentId();

            // 승급 대상은 이미 대기 중이라 dup_wait는 항상 true → dup_course만 사용 (QRY-04)
            boolean dupCourse = enrollments.checkDuplicate(st, s.courseId(), s.semester(), s.sectionId())
                    .dupCourse();
            CreditInfo c = enrollments.credits(st, s.semester()).orElseThrow(StudentNotFoundException::new); // QRY-05
            boolean overCredit = c.currentCredits() + s.credits() > c.maxCredits();

            if (dupCourse || overCredit) {
                waitlists.delete(st, s.sectionId());                                           // QRY-13
                logs.logAction(st, s.sectionId(), LogAction.PROMOTE_SKIP,
                        dupCourse ? "같은 과목 이미 확정" : "학점 상한 초과");
                continue;
            }
            if (!sections.incrementIfAvailable(s.sectionId())) return Optional.empty();        // QRY-07
            waitlists.delete(st, s.sectionId());                                               // QRY-13
            fault.beforePromoteInsert();   // 시연용 장애 주입: 여기서 예외 → 취소까지 전체 롤백
            enrollments.insert(st, s.sectionId(), s.courseId(), s.semester(), "PROMOTED");     // QRY-08
            logs.logAction(st, s.sectionId(), LogAction.PROMOTE, null);
            return Optional.of(st);
        }
    }

    /** 정원 증가 시 빈자리 수만큼 승급 (FUNC-10에서 사용) */
    List<Long> promoteUntilFull(SectionRow s) {
        List<Long> promoted = new ArrayList<>();
        while (true) {
            Optional<Long> p = promoteNextWaiter(s);
            if (p.isEmpty()) return promoted;
            promoted.add(p.get());
        }
    }

    // ---------------------------------------------------------------- FUNC-07
    public ChangeResult changeSection(long studentId, int fromSectionId, int toSectionId) {
        if (fromSectionId == toSectionId) throw new InvalidChangeException("같은 분반으로는 변경할 수 없습니다.");
        boolean unordered = props.demo().unorderedLock();
        // 비교 시연(잠금 순서 미고정)에서는 재시도를 꺼서 교착 상태 오류를 그대로 보여 준다
        Optional<Long> promoted = tx.execute(
                () -> doChange(studentId, fromSectionId, toSectionId, unordered), !unordered);
        return new ChangeResult("CHANGED", fromSectionId, toSectionId, promoted.isPresent(),
                retriesOrNull(TxRetryExecutor.lastRetries()));
    }

    private Optional<Long> doChange(long studentId, int fromId, int toId, boolean unordered) {
        SectionRow from;
        SectionRow to;
        if (unordered) {
            // 잘못된 방식(비교용): 요청 순서대로 잠금 → 맞교환 시 순환 대기
            from = sections.lockSection(fromId).orElseThrow(SectionNotFoundException::new);
            fault.delay();
            to = sections.lockSection(toId).orElseThrow(SectionNotFoundException::new);
        } else {
            // 기본: 두 분반을 section_id 오름차순으로 한 번에 잠금 (QRY-17)
            List<SectionRow> rows = sections.lockTwoOrdered(fromId, toId);
            if (rows.size() < 2) throw new SectionNotFoundException();
            from = rows.get(0).sectionId() == fromId ? rows.get(0) : rows.get(1);
            to = rows.get(0).sectionId() == toId ? rows.get(0) : rows.get(1);
            fault.delay();
        }

        if (from.courseId() != to.courseId() || !from.semester().equals(to.semester())) {
            throw new InvalidChangeException();
        }
        if (sections.hasWaiter(toId)) {                                                     // QRY-06
            throw new SectionFullException("변경할 분반에 대기자가 있어 변경할 수 없습니다.");
        }
        enrollments.delete(studentId, fromId).orElseThrow(EnrollmentNotFoundException::new); // QRY-11
        sections.decrement(fromId);                                                          // QRY-14
        if (!sections.incrementIfAvailable(toId)) {                                          // QRY-07
            throw new SectionFullException("변경할 분반의 정원이 찼습니다.");
        }
        enrollments.insert(studentId, toId, to.courseId(), to.semester(), "DIRECT");          // QRY-08
        logs.logAction(studentId, toId, LogAction.CHANGE, "from " + fromId);
        return promoteNextWaiter(from);                                                       // FUNC-04
    }
}
