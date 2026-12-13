package kr.dongguk.waitclass.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import kr.dongguk.waitclass.dto.Results.CancelResult;
import kr.dongguk.waitclass.dto.Results.ChangeResult;
import kr.dongguk.waitclass.dto.Results.EnrollResult;
import kr.dongguk.waitclass.dto.Rows.MyStatus;
import kr.dongguk.waitclass.dto.Rows.Page;
import kr.dongguk.waitclass.dto.Rows.SectionSearchCond;
import kr.dongguk.waitclass.dto.Rows.SectionView;
import kr.dongguk.waitclass.auth.Access;
import kr.dongguk.waitclass.auth.AuthInterceptor;
import kr.dongguk.waitclass.auth.Principal;
import kr.dongguk.waitclass.config.AppProperties;
import kr.dongguk.waitclass.error.ForbiddenException;
import kr.dongguk.waitclass.service.EnrollmentService;
import kr.dongguk.waitclass.service.SectionQueryService;
import kr.dongguk.waitclass.service.WaitlistService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 학생용 API. 로그인한 학생 본인의 학번으로만 처리한다. */
@RestController
@RequestMapping("/api")
@Access(Access.Level.STUDENT)
public class ApiController {
    private final SectionQueryService sectionQueryService;
    private final EnrollmentService enrollmentService;
    private final WaitlistService waitlistService;
    private final AppProperties props;

    public ApiController(SectionQueryService sectionQueryService, EnrollmentService enrollmentService,
                         WaitlistService waitlistService, AppProperties props) {
        this.sectionQueryService = sectionQueryService;
        this.enrollmentService = enrollmentService;
        this.waitlistService = waitlistService;
        this.props = props;
    }

    public record EnrollRequest(@NotNull Long studentId, @NotNull Integer sectionId) {}

    public record ChangeRequest(@NotNull Long studentId, @NotNull Integer fromSectionId,
                                @NotNull Integer toSectionId) {}

    @Access(Access.Level.PUBLIC)
    @GetMapping("/sections")
    public Page<SectionView> search(@RequestParam(defaultValue = "2026-1") String semester,
                                    @RequestParam(required = false) Integer deptId,
                                    @RequestParam(required = false) Integer credits,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(required = false) Boolean onlyOpen,
                                    @RequestParam(defaultValue = "course") String sort,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size) {
        return sectionQueryService.searchSections(
                new SectionSearchCond(semester, deptId, credits, keyword, onlyOpen, sort), page, size);
    }

    /** 학생 본인 검사: 요청의 학번이 로그인한 학번과 다르면 403 */
    private static void requireSelf(HttpServletRequest http, long studentId) {
        Principal p = (Principal) http.getAttribute(AuthInterceptor.PRINCIPAL);
        if (p == null || p.studentId() == null || p.studentId() != studentId) {
            throw new ForbiddenException("본인 학번으로만 처리할 수 있습니다.");
        }
    }

    @PostMapping("/enrollments")
    public EnrollResult enroll(@Valid @RequestBody EnrollRequest req, HttpServletRequest http) {
        requireSelf(http, req.studentId());
        return enrollmentService.enroll(req.studentId(), req.sectionId());
    }

    @DeleteMapping("/enrollments/{sectionId}/{studentId}")
    public CancelResult cancel(@PathVariable int sectionId, @PathVariable long studentId, HttpServletRequest http) {
        requireSelf(http, studentId);
        return enrollmentService.cancelEnrollment(studentId, sectionId);
    }

    @PostMapping("/enrollments/change")
    public ChangeResult change(@Valid @RequestBody ChangeRequest req, HttpServletRequest http) {
        requireSelf(http, req.studentId());
        return enrollmentService.changeSection(req.studentId(), req.fromSectionId(), req.toSectionId());
    }

    @DeleteMapping("/waitlist/{sectionId}/{studentId}")
    public ResponseEntity<Map<String, Object>> cancelWait(@PathVariable int sectionId, @PathVariable long studentId,
                                                          HttpServletRequest http) {
        requireSelf(http, studentId);
        waitlistService.cancelWaitlist(studentId, sectionId);
        return ResponseEntity.ok(Map.of("result", "WAIT_CANCELED", "sectionId", sectionId));
    }

    @GetMapping("/students/{studentId}/status")
    public MyStatus status(@PathVariable long studentId, @RequestParam(defaultValue = "2026-1") String semester,
                           HttpServletRequest http) {
        requireSelf(http, studentId);
        return waitlistService.getMyStatus(studentId, semester);
    }

    /** 시연 화면용: 현재 서버의 격리 수준·시연 설정 */
    @Access(Access.Level.PUBLIC)
    @GetMapping("/demo/config")
    public Map<String, Object> demoConfig() {
        return Map.of(
                "isolation", props.demo().isolation().toUpperCase(),
                "unorderedLock", props.demo().unorderedLock(),
                "delayMs", props.fault().delayMs(),
                "faultPromote", props.fault().promote(),
                "maxRetries", props.retry().maxAttempts());
    }
}
