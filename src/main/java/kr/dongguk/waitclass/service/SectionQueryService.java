package kr.dongguk.waitclass.service;

import kr.dongguk.waitclass.dto.Rows.Page;
import kr.dongguk.waitclass.dto.Rows.SectionSearchCond;
import kr.dongguk.waitclass.dto.Rows.SectionView;
import kr.dongguk.waitclass.error.InvalidInputException;
import kr.dongguk.waitclass.repository.SectionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** FUNC-01 searchSections */
@Service
public class SectionQueryService {
    private final SectionRepository sections;

    public SectionQueryService(SectionRepository sections) {
        this.sections = sections;
    }

    @Transactional(readOnly = true)
    public Page<SectionView> searchSections(SectionSearchCond cond, int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new InvalidInputException("page는 0 이상, size는 1~100이어야 합니다.");
        return new Page<>(sections.count(cond), page, size,
                sections.search(cond, size, page * size));
    }
}
