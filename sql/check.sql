-- WaitClass 정합성 점검 (두 결과 모두 0행이어야 정상)
-- QRY-23 정원·인원 정합성
SELECT s.section_id, s.capacity, s.enrolled_count, COUNT(e.student_id) AS actual_count
FROM section s LEFT JOIN enrollment e ON e.section_id = s.section_id
GROUP BY s.section_id
HAVING s.enrolled_count <> COUNT(e.student_id) OR COUNT(e.student_id) > s.capacity;
-- QRY-24 학점 상한 위반
SELECT e.student_id, st.max_credits, SUM(c.credits) AS total_credits
FROM enrollment e JOIN course c ON c.course_id = e.course_id JOIN student st ON st.student_id = e.student_id
WHERE e.semester = '2026-1'
GROUP BY e.student_id, st.max_credits
HAVING SUM(c.credits) > st.max_credits;
