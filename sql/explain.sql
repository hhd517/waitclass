-- TEST-15: 인덱스 전후 실행 계획 비교 (QRY-21 기간별 처리 건수)
-- 1) 이력을 50만 건 추가하고 통계를 갱신한다.
INSERT INTO enrollment_log (student_id, section_id, action, created_at)
SELECT 2026000001 + (g % 3000), (g % 600) + 1,
       (ARRAY['ENROLL','ENROLL','ENROLL','WAITLIST','CANCEL','PROMOTE','WAIT_CANCEL'])[(g % 7) + 1],
       timestamptz '2026-02-01 00:00+09' + (g % 2592000) * interval '1 second'
FROM generate_series(1, 500000) g;
ANALYZE enrollment_log;

\echo '===== [인덱스 있음] idx_log_created_action ====='
EXPLAIN (ANALYZE, BUFFERS)
SELECT date_trunc('day', l.created_at AT TIME ZONE 'Asia/Seoul') AS day, l.action, COUNT(*) AS cnt
FROM enrollment_log l
WHERE l.created_at >= '2026-02-11 00:00+09' AND l.created_at < '2026-02-12 00:00+09'
GROUP BY 1, 2 ORDER BY 1, 2;

\echo '===== [인덱스 없음] 트랜잭션 안에서 DROP 후 ROLLBACK으로 복구 ====='
BEGIN;
DROP INDEX idx_log_created_action;
EXPLAIN (ANALYZE, BUFFERS)
SELECT date_trunc('day', l.created_at AT TIME ZONE 'Asia/Seoul') AS day, l.action, COUNT(*) AS cnt
FROM enrollment_log l
WHERE l.created_at >= '2026-02-11 00:00+09' AND l.created_at < '2026-02-12 00:00+09'
GROUP BY 1, 2 ORDER BY 1, 2;
ROLLBACK;

\echo '===== [대기 1순위 조회] QRY-12 idx_waitlist_section_order ====='
EXPLAIN ANALYZE
SELECT waitlist_id, student_id FROM waitlist WHERE section_id = 12 ORDER BY waitlist_id LIMIT 1;
