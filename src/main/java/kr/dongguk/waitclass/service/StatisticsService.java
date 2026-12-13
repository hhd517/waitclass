package kr.dongguk.waitclass.service;

import kr.dongguk.waitclass.dto.Rows.*;
import kr.dongguk.waitclass.error.InvalidInputException;
import kr.dongguk.waitclass.repository.StatsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

/** FUNC-11~13 통계 */
@Service
@Transactional(readOnly = true)
public class StatisticsService {
    private final StatsRepository stats;

    public StatisticsService(StatsRepository stats) {
        this.stats = stats;
    }

    public List<FillRateRow> getFillRateReport(String semester, double minFillRate) {
        return stats.fillRate(semester, minFillRate);                       // QRY-20
    }

    public List<DailyActionCount> getActionCountsByDay(OffsetDateTime from, OffsetDateTime to) {
        if (!from.isBefore(to)) throw new InvalidInputException("from은 to보다 앞서야 합니다.");
        return stats.actionCountsByDay(from, to);                           // QRY-21
    }

    public List<CompetitionRow> getCompetitionRanking(String semester, int limit) {
        return stats.competition(semester, Math.max(1, Math.min(limit, 100)));   // QRY-22
    }
}
