-- WaitClass seed data
INSERT INTO department (dept_name) VALUES
 ('정보통신공학과'),('컴퓨터공학과'),('전자전기공학과'),('경영학과'),('수학과');

-- 학생 3,000명 (학번 2026000001~)
INSERT INTO student (student_id, name, dept_id, password_hash)
SELECT 2026000000 + g, '학생' || g, (g % 5) + 1,
       '$2a$10$isIMi8lF1F1ydOUTDTdXe.f9xMazsXxP2KwhVFASmentoxVQw46YK'   -- 시연용 공통 비밀번호 pass1234의 BCrypt 해시
FROM generate_series(1, 3000) g;

-- 관리자 계정 (아이디 admin, 비밀번호 admin1234의 BCrypt 해시)
INSERT INTO admin_account (login_id, name, password_hash)
VALUES ('admin', '학사 담당자', '$2a$10$CWFxQ.uaWVB88tz/9DQUYeRO45ZY5CLz9QP0jRrYti0nKDpePpnCK');

-- 과목 300개
INSERT INTO course (course_code, title, credits, dept_id)
SELECT 'CSE' || lpad(g::text, 4, '0'), '과목' || g, (g % 3) + 1 + (g % 2), (g % 5) + 1
FROM generate_series(1, 300) g;

-- 분반 600개 (과목당 2개, 정원 20~50)
INSERT INTO section (course_id, semester, section_no, professor, capacity)
SELECT c.course_id, '2026-1', s, '교수' || ((c.course_id * 7 + s) % 80 + 1), 20 + (c.course_id * 13 + s) % 31
FROM course c CROSS JOIN generate_series(1, 2) s;

-- 시연용 분반: 데이터베이스 (정원 30, 28명 수강)
INSERT INTO course (course_code, title, credits, dept_id) VALUES ('ICE4057', '데이터베이스', 3, 1);
INSERT INTO section (course_id, semester, section_no, professor, capacity)
SELECT course_id, '2026-1', 1, '경민기', 30 FROM course WHERE course_code = 'ICE4057';

-- 수강 데이터: 학생마다 최대 5개 분반 (정원 이내만)
WITH pick AS (
  SELECT st.student_id, sec.section_id, sec.course_id, sec.semester, sec.capacity,
         row_number() OVER (PARTITION BY sec.section_id ORDER BY st.student_id) AS rn
  FROM student st
  JOIN LATERAL (
      SELECT DISTINCT ON (s.course_id) s.section_id, s.course_id, s.semester, s.capacity
      FROM section s
      WHERE s.section_id IN (
        ((st.student_id * 37)  % 600) + 1, ((st.student_id * 91)  % 600) + 1,
        ((st.student_id * 113) % 600) + 1, ((st.student_id * 157) % 600) + 1,
        ((st.student_id * 211) % 600) + 1)
      ORDER BY s.course_id, s.section_id
  ) sec ON true
)
INSERT INTO enrollment (student_id, section_id, course_id, semester, enrolled_at)
SELECT student_id, section_id, course_id, semester,
       timestamptz '2026-02-10 10:00+09' + (random() * interval '72 hours')
FROM pick WHERE rn <= capacity;

-- 학점 상한 넘는 학생 정리 (seed 정합성)
DELETE FROM enrollment e
USING (
  SELECT e2.student_id, e2.section_id,
         sum(c.credits) OVER (PARTITION BY e2.student_id ORDER BY e2.section_id) AS acc
  FROM enrollment e2 JOIN course c ON c.course_id = e2.course_id
) x
WHERE e.student_id = x.student_id AND e.section_id = x.section_id AND x.acc > 18;

-- 시연용 학생(2026002901~2026003000)은 기존 수강 없이 시작
DELETE FROM enrollment WHERE student_id BETWEEN 2026002901 AND 2026003000;

UPDATE section s SET enrolled_count = sub.cnt
FROM (SELECT section_id, count(*) cnt FROM enrollment GROUP BY section_id) sub
WHERE s.section_id = sub.section_id;

-- 시연용 분반을 28/30으로 맞춤
WITH db AS (SELECT s.section_id, s.course_id, s.semester FROM section s
            JOIN course c USING (course_id) WHERE c.course_code = 'ICE4057')
INSERT INTO enrollment (student_id, section_id, course_id, semester)
SELECT st.student_id, db.section_id, db.course_id, db.semester
FROM db, student st
WHERE st.student_id BETWEEN 2026002901 AND 2026002928;
UPDATE section SET enrolled_count = 28
WHERE course_id = (SELECT course_id FROM course WHERE course_code = 'ICE4057');

-- 정원이 찬 분반에 대기자 등록 (분반당 최대 5명, 같은 과목 미수강 학생만)
INSERT INTO waitlist (student_id, section_id, requested_at)
SELECT x.student_id, x.section_id, timestamptz '2026-02-12 09:00+09' + x.k * interval '1 minute'
FROM (
  SELECT s.section_id, c.student_id,
         row_number() OVER (PARTITION BY s.section_id ORDER BY c.g) AS k
  FROM section s
  CROSS JOIN LATERAL (
    SELECT g, 2026000001 + ((s.section_id * 17 + g * 131) % 2900) AS student_id
    FROM generate_series(1, 8) g
  ) c
  WHERE s.enrolled_count = s.capacity
    AND NOT EXISTS (SELECT 1 FROM enrollment e
                    WHERE e.student_id = c.student_id AND e.course_id = s.course_id)
) x
WHERE x.k <= 5;

-- 처리 이력 60,000건 (통계·인덱스 실험용)
INSERT INTO enrollment_log (student_id, section_id, action, created_at)
SELECT 2026000001 + (g % 3000), (g % 600) + 1,
       (ARRAY['ENROLL','ENROLL','ENROLL','WAITLIST','CANCEL','PROMOTE','WAIT_CANCEL'])[(g % 7) + 1],
       timestamptz '2026-02-10 10:00+09' + (g % 259200) * interval '1 second'
FROM generate_series(1, 60000) g;

ANALYZE department, student, admin_account, course, section, enrollment, waitlist, enrollment_log;
