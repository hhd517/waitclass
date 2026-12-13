package kr.dongguk.waitclass.web;

import kr.dongguk.waitclass.auth.Access;
import kr.dongguk.waitclass.error.SectionNotFoundException;
import kr.dongguk.waitclass.repository.SectionRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import kr.dongguk.waitclass.dto.Results.CapacityResult;
import kr.dongguk.waitclass.dto.Rows.*;
import kr.dongguk.waitclass.service.AdminSectionService;
import kr.dongguk.waitclass.service.ConsistencyService;
import kr.dongguk.waitclass.service.StatisticsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** 관리자 API. 관리자 로그인 토큰 필요 (AuthInterceptor) */
@RestController
@RequestMapping("/api/admin")
@Access(Access.Level.ADMIN)
public class AdminController {
    private final AdminSectionService adminSectionService;
    private final StatisticsService statisticsService;
    private final ConsistencyService consistencyService;
    private final SectionRepository sectionRepository;

    public AdminController(AdminSectionService adminSectionService, StatisticsService statisticsService,
                           ConsistencyService consistencyService, SectionRepository sectionRepository) {
        this.adminSectionService = adminSectionService;
        this.statisticsService = statisticsService;
        this.consistencyService = consistencyService;
        this.sectionRepository = sectionRepository;
    }

    /** FUNC-20 시연 도구용 분반 상세 (QRY-28): 대기자 학번·순번, 최근 이력이 들어 있어 관리자만 조회 */
    @GetMapping("/sections/{sectionId}/detail")
    public SectionDetail detail(@PathVariable int sectionId) {
        return sectionRepository.findDetail(sectionId).orElseThrow(SectionNotFoundException::new);
    }

    public record SectionCreateRequest(@NotNull Integer courseId, @NotBlank String semester,
                                       @NotNull Integer sectionNo, @NotBlank String professor,
                                       @NotNull Integer capacity) {}

    public record CapacityRequest(@NotNull Integer capacity) {}

    @PostMapping("/sections")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@Valid @RequestBody SectionCreateRequest req) {
        int id = adminSectionService.createSection(req.courseId(), req.semester(), req.sectionNo(),
                req.professor(), req.capacity());
        return Map.of("sectionId", id);
    }

    @PatchMapping("/sections/{sectionId}")
    public CapacityResult updateCapacity(@PathVariable int sectionId, @Valid @RequestBody CapacityRequest req) {
        return adminSectionService.updateCapacity(sectionId, req.capacity());
    }

    @GetMapping("/stats/fill-rate")
    public List<FillRateRow> fillRate(@RequestParam(defaultValue = "2026-1") String semester,
                                      @RequestParam(defaultValue = "90") double minFillRate) {
        return statisticsService.getFillRateReport(semester, minFillRate);
    }

    @GetMapping("/stats/daily")
    public List<DailyActionCount> daily(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return statisticsService.getActionCountsByDay(from, to);
    }

    @GetMapping("/stats/competition")
    public List<CompetitionRow> competition(@RequestParam(defaultValue = "2026-1") String semester,
                                            @RequestParam(defaultValue = "10") int limit) {
        return statisticsService.getCompetitionRanking(semester, limit);
    }

    @GetMapping("/consistency")
    public ConsistencyReport consistency(@RequestParam(defaultValue = "2026-1") String semester) {
        return consistencyService.checkConsistency(semester);
    }
}
