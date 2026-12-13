package kr.dongguk.waitclass.service;

import kr.dongguk.waitclass.dto.Rows.ConsistencyReport;
import kr.dongguk.waitclass.dto.Rows.CountMismatch;
import kr.dongguk.waitclass.dto.Rows.CreditViolation;
import kr.dongguk.waitclass.repository.StatsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** FUNC-15 checkConsistency: 시연·테스트 후 불변식 검증 (둘 다 0건이어야 정상) */
@Service
public class ConsistencyService {
    private final StatsRepository stats;

    public ConsistencyService(StatsRepository stats) {
        this.stats = stats;
    }

    @Transactional(readOnly = true)
    public ConsistencyReport checkConsistency(String semester) {
        List<CountMismatch> m = stats.countMismatches();                    // QRY-23
        List<CreditViolation> v = stats.creditViolations(semester);         // QRY-24
        return new ConsistencyReport(m.isEmpty() && v.isEmpty(), m, v);
    }
}
