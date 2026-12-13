package kr.dongguk.waitclass.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** 쓰기 API 응답 */
public final class Results {
    private Results() {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record EnrollResult(String result, int sectionId, Integer enrolledCount, Integer capacity,
                               Long position, Integer retries) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    /** promoted: 대기자가 자동 승급됐는지 여부만 알린다 (승급된 학생의 학번은 다른 학생 정보라 응답에 넣지 않음) */
    public record CancelResult(String result, int sectionId, boolean promoted, Integer retries) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChangeResult(String result, int fromSectionId, int toSectionId, boolean promoted,
                               Integer retries) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CapacityResult(int sectionId, int capacity, List<Long> promoted, Integer retries) {}

    public static Integer retriesOrNull(int retries) {
        return retries > 0 ? retries : null;
    }
}
