#!/usr/bin/env bash
# 명세서 Test 시트의 TEST-01~23을 순서대로 실행하고 PASS/FAIL과 실제 결과를 출력한다.
# 설정을 바꿔 가며 별도 포트(기본 60518)에서 서버를 직접 켜고 끈다. 결과는 results/test-results.txt에도 저장된다.
# 사용: set -a; source .env; set +a; ./scripts/run-tests.sh
set -u
cd "$(dirname "$0")/.."
: "${DB_URL:?먼저 접속 정보를 불러오세요: set -a; source .env; set +a}"
PORT2="${DEMO_PORT:-60518}"
B="http://localhost:$PORT2"
PW="${DEMO_PASSWORD:-pass1234}"
LOG="/tmp/waitclass-test-$(id -un).log"
mkdir -p results; OUT="results/test-results.txt"; : > "$OUT"
APP_PID=""; PASS=0; FAIL=0

stop() { if [ -n "$APP_PID" ]; then kill "$APP_PID" 2>/dev/null; wait "$APP_PID" 2>/dev/null; APP_PID=""; fi; }
trap stop EXIT
start() {
  stop
  PORT="$PORT2" env "$@" java -jar waitclass.jar > "$LOG" 2>&1 &
  APP_PID=$!
  for _ in $(seq 1 80); do curl -s -o /dev/null "$B/api/sections?size=1" && return 0; sleep 0.5; done
  echo "서버 시작 실패 (포트 $PORT2 사용 중이면 DEMO_PORT=60519)"; tail -5 "$LOG"; exit 1
}
reset() { ./scripts/reset-db.sh > /dev/null 2>&1 || { echo "DB 초기화 실패"; exit 1; }; }
q() { psql -tA -c "$1"; }
f() { sed -n "s/.*\"$1\":\"\{0,1\}\([^,\"}]*\).*/\1/p" | head -1; }      # JSON 필드 하나 추출
tok() { curl -s -X POST "$B/api/auth/login" -H 'Content-Type: application/json' \
          -d "{\"role\":\"${2:-STUDENT}\",\"loginId\":\"$1\",\"password\":\"${3:-$PW}\"}" | f token; }
# call METHOD PATH TOKEN [BODY] → RES(본문), CODE(HTTP 상태)
call() { local r; r=$(curl -s -w $'\n%{http_code}' -X "$1" "$B$2" -H 'Content-Type: application/json' \
          ${3:+-H "Authorization: Bearer $3"} ${4:+-d "$4"}); RES=$(printf '%s' "$r" | sed '$d'); CODE=$(printf '%s' "$r" | tail -1); }
consistent() { [ -z "$(psql -tA -v ON_ERROR_STOP=1 -f sql/check.sql)" ]; }
result() {  # result ID 조건(0=참) 실제결과
  local id="$1" ok="$2" msg="$3" v
  if [ "$ok" = 0 ]; then v=PASS; PASS=$((PASS+1)); else v=FAIL; FAIL=$((FAIL+1)); fi
  printf '%-8s %-4s %s\n' "$id" "$v" "$msg" | tee -a "$OUT"
}
t() { [ "$@" ] && echo 0 || echo 1; }

echo "WaitClass 테스트 실행: $(date '+%Y-%m-%d %H:%M:%S') / $(psql -tAc 'SELECT version()' | cut -d' ' -f1,2)" | tee -a "$OUT"

# ---------------------------------------------------------------- TEST-01 검색
reset; start APP_FAULT_DELAY_MS=1000
call GET "/api/sections?semester=2026-1&deptId=1&onlyOpen=true&page=0&size=5"
N=$(printf '%s' "$RES" | grep -o '"sectionId"' | wc -l); TOT=$(printf '%s' "$RES" | f total)
EXP=$(q "SELECT COUNT(*) FROM section s JOIN course c ON c.course_id=s.course_id WHERE s.semester='2026-1' AND c.dept_id=1 AND s.enrolled_count<s.capacity")
ZERO=$(printf '%s' "$RES" | grep -o '"remaining":0,' | wc -l)
result TEST-01 "$(t "$N" = 5 -a "$TOT" = "$EXP" -a "$ZERO" = 0)" "5건 반환, 전체 $TOT건 (QRY-02 직접 실행 $EXP건), 잔여석 0인 분반 $ZERO건"

# ---------------------------------------------------------------- TEST-02 정상 신청
T30=$(tok 2026002930); call POST /api/enrollments "$T30" '{"studentId":2026002930,"sectionId":601}'
C=$(q "SELECT enrolled_count FROM section WHERE section_id=601"); L=$(q "SELECT action FROM enrollment_log WHERE student_id=2026002930 ORDER BY log_id DESC LIMIT 1")
result TEST-02 "$(t "$(printf '%s' "$RES" | f result)" = ENROLLED -a "$C" = 29 -a "$L" = ENROLL)" "ENROLLED, 인원 28→$C, 이력 $L"

# ---------------------------------------------------------------- TEST-03 마지막 자리 동시 신청
R=$(BASE="$B" ./scripts/concurrent.sh enroll 601 2026002931 2026002932)
E=$(printf '%s' "$R" | grep -c ENROLLED); W=$(printf '%s' "$R" | grep -c WAITLISTED); RT=$(printf '%s' "$R" | grep -o '"retries":[0-9]*' | head -1)
C=$(q "SELECT enrolled_count||'/'||(SELECT count(*) FROM enrollment WHERE section_id=601)||'/'||(SELECT count(*) FROM waitlist WHERE section_id=601) FROM section WHERE section_id=601")
consistent; CK=$?
result TEST-03 "$(t "$E" = 1 -a "$W" = 1 -a "$C" = "30/30/1" -a "$CK" = 0)" "확정 $E건·대기 $W건 (${RT:-재시도 없음}), 인원/수강행/대기행 = $C, 정합성 점검 0행"
FIRSTWAIT=$(q "SELECT student_id FROM waitlist WHERE section_id=601")

# ---------------------------------------------------------------- TEST-04 새치기 방지
R=$(BASE="$B" ./scripts/concurrent.sh cancel-and-enroll 601 2026002901 2026002933)
PR=$(printf '%s' "$R" | grep 'cancel' | f promoted); POS=$(printf '%s' "$R" | grep '2933' | f position)
P=$(q "SELECT student_id FROM enrollment WHERE section_id=601 AND enroll_type='PROMOTED' AND student_id=$FIRSTWAIT")
result TEST-04 "$(t "$PR" = true -a "$P" = "$FIRSTWAIT" -a "$POS" = 1)" "취소 응답 promoted=$PR, DB 확인: 기존 대기자 $P 자동 승급(PROMOTED), 신규 2026002933은 대기 ${POS}번"

# ---------------------------------------------------------------- TEST-05 중복 신청
call POST /api/enrollments "$T30" '{"studentId":2026002930,"sectionId":601}'; D1=$(printf '%s' "$RES" | f error)
read -r S1 OTHER ST <<< "$(q "SELECT e.section_id||' '||s2.section_id||' '||e.student_id FROM enrollment e JOIN section s1 ON s1.section_id=e.section_id JOIN section s2 ON s2.course_id=s1.course_id AND s2.section_id<>s1.section_id WHERE e.student_id < 2026002900 LIMIT 1")"
TS=$(tok "$ST"); call POST /api/enrollments "$TS" "{\"studentId\":$ST,\"sectionId\":$OTHER}"; D2=$(printf '%s' "$RES" | f error)
D3=$(psql -tA -c "INSERT INTO enrollment(student_id,section_id,course_id,semester) SELECT $ST,section_id,course_id,semester FROM section WHERE section_id=$OTHER" 2>&1 | grep -o 'uq_enroll_course' | head -1)
result TEST-05 "$(t "$D1" = DUPLICATE_ENROLLMENT -a "$D2" = DUPLICATE_ENROLLMENT -a "$D3" = uq_enroll_course)" "같은 분반 재신청 $D1, 같은 과목 다른 분반 $D2, psql 직접 INSERT는 23505 $D3 위반"

# ---------------------------------------------------------------- TEST-06 학점 write skew
prep15() { local tk; tk=$(tok 2026002940); for s in 1 2 7 8 13; do curl -s -o /dev/null -X POST "$B/api/enrollments" -H 'Content-Type: application/json' -H "Authorization: Bearer $tk" -d "{\"studentId\":2026002940,\"sectionId\":$s}"; done; }
credits() { q "SELECT COALESCE(SUM(c.credits),0) FROM enrollment e JOIN course c USING(course_id) WHERE student_id=2026002940"; }
reset; start APP_DEMO_ISOLATION=READ_COMMITTED APP_FAULT_DELAY_MS=1000; prep15; B15=$(credits)
BASE="$B" ./scripts/concurrent.sh enroll-two 2026002940 14 20 > /dev/null; RC=$(credits)
reset; start APP_FAULT_DELAY_MS=1000; prep15
R=$(BASE="$B" ./scripts/concurrent.sh enroll-two 2026002940 14 20); SER=$(credits); REJ=$(printf '%s' "$R" | grep -c CREDIT_LIMIT_EXCEEDED)
V=$(q "SELECT count(*) FROM (SELECT e.student_id FROM enrollment e JOIN course c USING(course_id) JOIN student st USING(student_id) GROUP BY e.student_id, st.max_credits HAVING SUM(c.credits) > st.max_credits) x")
result TEST-06 "$(t "$B15" = 15 -a "$RC" = 21 -a "$SER" = 18 -a "$REJ" = 1 -a "$V" = 0)" "READ COMMITTED: $B15→${RC}학점(이상 현상 재현) / SERIALIZABLE: 1건 확정·1건 학점 초과 거절 → ${SER}학점, QRY-24 0행"

# ---------------------------------------------------------------- TEST-07 취소와 자동 승급, 순번 재계산
reset; start
S=$(q "SELECT section_id FROM section s WHERE enrolled_count=capacity AND (SELECT count(*) FROM waitlist w WHERE w.section_id=s.section_id)>=4 ORDER BY section_id LIMIT 1 OFFSET 1")
M=$(q "SELECT student_id FROM enrollment WHERE section_id=$S ORDER BY student_id LIMIT 1"); BC=$(q "SELECT enrolled_count FROM section WHERE section_id=$S")
call DELETE "/api/enrollments/$S/$M" "$(tok "$M")"; PR=$(printf '%s' "$RES" | f promoted); NOID=$(printf '%s' "$RES" | grep -c '20260')
P=$(q "SELECT student_id FROM enrollment_log WHERE section_id=$S AND action='PROMOTE' AND log_id > 60000 ORDER BY log_id DESC LIMIT 1")
AC=$(q "SELECT enrolled_count FROM section WHERE section_id=$S"); NEXT=$(q "SELECT student_id FROM waitlist WHERE section_id=$S ORDER BY waitlist_id LIMIT 1")
call GET "/api/students/$NEXT/status" "$(tok "$NEXT")"; NP=$(printf '%s' "$RES" | grep -o "\"sectionId\":$S,[^}]*" | f position)
LG=$(q "SELECT string_agg(action, ',' ORDER BY log_id) FROM enrollment_log WHERE section_id=$S AND log_id > 60000")
result TEST-07 "$(t "$PR" = true -a "$NOID" = 0 -a -n "$P" -a "$BC" = "$AC" -a "$NP" = 1)" "분반 $S: $M 취소 → 응답 promoted=$PR(다른 학생 학번 미포함), DB 확인 $P 자동 승급, 인원 $BC 유지, 이력 $LG, 남은 대기 1순위 $NEXT 순번 $NP"

# ---------------------------------------------------------------- TEST-08 자격 없는 대기자 건너뛰기
reset; start
W1=$(q "SELECT student_id FROM waitlist WHERE section_id=$S ORDER BY waitlist_id LIMIT 1")
q "UPDATE student SET max_credits = (SELECT COALESCE(SUM(c.credits),0) FROM enrollment e JOIN course c USING(course_id) WHERE e.student_id=$W1) WHERE student_id=$W1" > /dev/null
call DELETE "/api/enrollments/$S/$M" "$(tok "$M")"
P=$(q "SELECT student_id FROM enrollment_log WHERE section_id=$S AND action='PROMOTE' AND log_id > 60000 ORDER BY log_id DESC LIMIT 1")
SK=$(q "SELECT count(*) FROM enrollment_log WHERE section_id=$S AND action='PROMOTE_SKIP' AND student_id=$W1"); STILL=$(q "SELECT count(*) FROM waitlist WHERE student_id=$W1 AND section_id=$S")
result TEST-08 "$(t "$SK" = 1 -a "$STILL" = 0 -a -n "$P" -a "$P" != "$W1")" "1순위 $W1(학점 상한 도달) PROMOTE_SKIP 후 제외, 다음 순위 $P 승급"

# ---------------------------------------------------------------- TEST-09 승급 중 강제 오류 → 롤백
state() { q "SELECT (SELECT enrolled_count FROM section WHERE section_id=$1)||'/'||(SELECT count(*) FROM enrollment WHERE section_id=$1)||'/'||(SELECT count(*) FROM waitlist WHERE section_id=$1)||'/'||(SELECT count(*) FROM enrollment_log)"; }
reset; start APP_FAULT_PROMOTE=true; S=12; M=$(q "SELECT student_id FROM enrollment WHERE section_id=$S ORDER BY student_id LIMIT 1")
BS=$(state $S); call DELETE "/api/enrollments/$S/$M" "$(tok "$M")"; AS=$(state $S)
result TEST-09 "$(t "$CODE" = 500 -a "$BS" = "$AS")" "HTTP $CODE, 인원/수강행/대기행/이력행 호출 전 $BS → 후 $AS (변경 없음)"

# ---------------------------------------------------------------- TEST-10 처리 중 서버 강제 종료
start APP_FAULT_DELAY_MS=5000; BS=$(state $S); TK=$(tok "$M")
( curl -s -o /dev/null -X DELETE "$B/api/enrollments/$S/$M" -H "Authorization: Bearer $TK" ) & sleep 2
kill -9 "$APP_PID" 2>/dev/null; wait "$APP_PID" 2>/dev/null; APP_PID=""; sleep 1; AS=$(state $S); consistent; CK=$?
result TEST-10 "$(t "$BS" = "$AS" -a "$CK" = 0)" "커밋 전 kill -9: $BS → $AS (자동 롤백), 정합성 점검 0행"

# ---------------------------------------------------------------- TEST-11 동시 취소
reset; start APP_FAULT_DELAY_MS=500
S=$(q "SELECT section_id FROM section s WHERE enrolled_count=capacity AND (SELECT count(*) FROM waitlist w WHERE w.section_id=s.section_id)>=4 ORDER BY section_id LIMIT 1 OFFSET 1")
read -r M1 M2 <<< "$(q "SELECT string_agg(student_id::text,' ') FROM (SELECT student_id FROM enrollment WHERE section_id=$S ORDER BY student_id LIMIT 2) x")"
R=$(BASE="$B" ./scripts/concurrent.sh cancel-two "$S" "$M1" "$M2"); NPT=$(printf '%s' "$R" | grep -c '"promoted":true')
PS=$(q "SELECT student_id FROM enrollment_log WHERE section_id=$S AND action='PROMOTE' AND log_id > 60000" | sort -u | tr '\n' ' ')
NPS=$(printf '%s' "$PS" | wc -w); C=$(q "SELECT enrolled_count||'/'||capacity FROM section WHERE section_id=$S"); consistent; CK=$?
result TEST-11 "$(t "$NPT" = 2 -a "$NPS" = 2 -a "$CK" = 0)" "분반 $S 동시 취소 2건 → 서로 다른 대기자 ${PS}승급, 인원 $C"

# ---------------------------------------------------------------- TEST-12 맞교환 교착 상태
read -r P1 P2 <<< "$(q "SELECT a.section_id||' '||b.section_id FROM section a JOIN section b ON a.course_id=b.course_id AND a.section_id<b.section_id WHERE a.enrolled_count<a.capacity-1 AND b.enrolled_count<b.capacity-1 AND NOT EXISTS (SELECT 1 FROM waitlist w WHERE w.section_id IN (a.section_id,b.section_id)) ORDER BY a.section_id LIMIT 1 OFFSET 3")"
prepswap() { reset; start; curl -s -o /dev/null -X POST "$B/api/enrollments" -H 'Content-Type: application/json' -H "Authorization: Bearer $(tok 2026002960)" -d "{\"studentId\":2026002960,\"sectionId\":$P1}"
             curl -s -o /dev/null -X POST "$B/api/enrollments" -H 'Content-Type: application/json' -H "Authorization: Bearer $(tok 2026002961)" -d "{\"studentId\":2026002961,\"sectionId\":$P2}"; }
prepswap; start APP_DEMO_UNORDERED_LOCK=true APP_FAULT_DELAY_MS=1000
R1=$(BASE="$B" ./scripts/concurrent.sh swap "$P1" "$P2" 2026002960 2026002961); DL=$(printf '%s' "$R1" | grep -c DEADLOCK)
prepswap; start APP_FAULT_DELAY_MS=1000
R2=$(BASE="$B" ./scripts/concurrent.sh swap "$P1" "$P2" 2026002960 2026002961); CH=$(printf '%s' "$R2" | grep -c CHANGED)
W=$(q "SELECT string_agg(student_id||'@'||section_id, ',' ORDER BY student_id) FROM enrollment WHERE student_id IN (2026002960,2026002961)")
result TEST-12 "$(t "$DL" = 1 -a "$CH" = 2 -a "$W" = "2026002960@$P2,2026002961@$P1")" "잠금 순서 미고정: DEADLOCK(40P01) ${DL}건 / 순서 고정(QRY-17): CHANGED ${CH}건, 최종 $W"

# ---------------------------------------------------------------- TEST-13 잘못된 입력
reset; start; TA=$(tok admin ADMIN admin1234)
call POST /api/admin/sections "$TA" '{"courseId":1,"semester":"2026-1","sectionNo":9,"professor":"x","capacity":-1}'; E1="$CODE $(printf '%s' "$RES" | f error)"
S25=$(q "SELECT section_id FROM section WHERE enrolled_count=25 LIMIT 1")
call PATCH "/api/admin/sections/$S25" "$TA" '{"capacity":20}'; E2="$CODE $(printf '%s' "$RES" | f error)"
call POST /api/enrollments "$T30" '{"studentId":2026002930,"sectionId":99999}'; T30=$(tok 2026002930); call POST /api/enrollments "$T30" '{"studentId":2026002930,"sectionId":99999}'; E3="$CODE $(printf '%s' "$RES" | f error)"
E4=$(psql -tA -c "UPDATE section SET capacity = 1 WHERE section_id = 601" 2>&1 | grep -o ck_section_count | head -1)
SEC=$(q "SELECT count(*) FROM section")
result TEST-13 "$(t "$E1" = "400 CHECK_VIOLATION" -a "$E2" = "400 INVALID_CAPACITY" -a "$E3" = "404 SECTION_NOT_FOUND" -a "$E4" = ck_section_count -a "$SEC" = 601)" "정원 -1: $E1 / 정원 축소: $E2 / 없는 분반: $E3 / psql 직접 UPDATE: $E4 위반, 분반 수 $SEC 그대로"

# ---------------------------------------------------------------- TEST-14 정원 증가 시 승급
S=$(q "SELECT section_id FROM section s WHERE enrolled_count=capacity AND (SELECT count(*) FROM waitlist w WHERE w.section_id=s.section_id)>=3 ORDER BY section_id LIMIT 1 OFFSET 2")
CAP=$(q "SELECT capacity FROM section WHERE section_id=$S")
call PATCH "/api/admin/sections/$S" "$TA" "{\"capacity\":$((CAP+2))}"; NPR=$(printf '%s' "$RES" | grep -o '"promoted":\[[^]]*\]')
C=$(q "SELECT enrolled_count||'/'||capacity FROM section WHERE section_id=$S")
result TEST-14 "$(t "$C" = "$((CAP+2))/$((CAP+2))")" "분반 $S 정원 $CAP→$((CAP+2)), $NPR, 인원 $C"

# ---------------------------------------------------------------- TEST-15 실행 계획 비교
EX=$(psql -f sql/explain.sql 2>&1)
WITH=$(printf '%s' "$EX" | sed -n '/인덱스 있음/,/인덱스 없음/p' | grep -oE 'Index Only Scan|Index Scan|Bitmap Index Scan' | head -1)
WITHOUT=$(printf '%s' "$EX" | sed -n '/인덱스 없음/,/대기 1순위/p' | grep -oE 'Seq Scan' | head -1)
T1=$(printf '%s' "$EX" | grep 'Execution Time' | sed -n 1p | grep -oE '[0-9.]+ ms'); T2=$(printf '%s' "$EX" | grep 'Execution Time' | sed -n 2p | grep -oE '[0-9.]+ ms')
ROWS=$(q "SELECT count(*) FROM enrollment_log")
result TEST-15 "$(t -n "$WITH" -a -n "$WITHOUT")" "이력 ${ROWS}행: 인덱스 있음 $WITH $T1 / 인덱스 없음 $WITHOUT $T2"

# ---------------------------------------------------------------- TEST-16 SQL 인젝션
reset; start
R=$(curl -s -G "$B/api/sections" --data-urlencode "keyword=' OR 1=1 --"); TOT=$(printf '%s' "$R" | f total)
call POST /api/auth/login "" '{"role":"ADMIN","loginId":"admin'"'"' --","password":"x"}'; LI="$CODE $(printf '%s' "$RES" | f error)"
result TEST-16 "$(t "$TOT" = 0 -a "$LI" = "401 INVALID_CREDENTIALS")" "검색어 인젝션 문자열 → $TOT건(문자열로 처리) / 로그인 아이디 인젝션 → $LI"

# ---------------------------------------------------------------- TEST-17 대기 취소와 순번 재계산
S=$(q "SELECT section_id FROM section s WHERE (SELECT count(*) FROM waitlist w WHERE w.section_id=s.section_id)>=3 ORDER BY section_id LIMIT 1 OFFSET 4")
read -r A1 A2 A3 <<< "$(q "SELECT string_agg(student_id::text,' ' ORDER BY waitlist_id) FROM (SELECT * FROM waitlist WHERE section_id=$S ORDER BY waitlist_id LIMIT 3) x")"
call DELETE "/api/waitlist/$S/$A2" "$(tok "$A2")"; R1=$(printf '%s' "$RES" | f result)
call GET "/api/students/$A3/status" "$(tok "$A3")"; P3=$(printf '%s' "$RES" | grep -o "\"sectionId\":$S,[^}]*" | f position)
LG=$(q "SELECT action FROM enrollment_log WHERE student_id=$A2 ORDER BY log_id DESC LIMIT 1")
result TEST-17 "$(t "$R1" = WAIT_CANCELED -a "$P3" = 2 -a "$LG" = WAIT_CANCEL)" "분반 $S 대기 2순위 $A2 취소 → $R1, 이력 $LG, 3순위였던 $A3 순번 $P3"

# ---------------------------------------------------------------- TEST-18 로그인과 비밀번호 해시
call POST /api/auth/login "" '{"role":"STUDENT","loginId":"2026002930","password":"wrong"}'; L1="$CODE $(printf '%s' "$RES" | f error)"
call POST /api/auth/login "" '{"role":"STUDENT","loginId":"2026002930","password":"'"$PW"'"}'; L2="$CODE $(printf '%s' "$RES" | f role)"
HS=$(q "SELECT count(*) FROM student WHERE password_hash LIKE '\$2a\$10\$%'"); PL=$(q "SELECT count(*) FROM student WHERE password_hash = '$PW'")
result TEST-18 "$(t "$L1" = "401 INVALID_CREDENTIALS" -a "$L2" = "200 STUDENT" -a "$HS" = 3000 -a "$PL" = 0)" "틀린 비밀번호 $L1 / 올바른 비밀번호 $L2 / 학생 3000명 모두 BCrypt 해시 저장, 평문 일치 $PL건"

# ---------------------------------------------------------------- TEST-19 다른 학생 학번 사용
T30=$(tok 2026002930)
call POST /api/enrollments "$T30" '{"studentId":2026002931,"sectionId":601}'; F1="$CODE $(printf '%s' "$RES" | f error)"
call GET /api/students/2026002931/status "$T30"; F2="$CODE"
call POST /api/enrollments "" '{"studentId":2026002930,"sectionId":601}'; F3="$CODE $(printf '%s' "$RES" | f error)"
result TEST-19 "$(t "$F1" = "403 FORBIDDEN" -a "$F2" = 403 -a "$F3" = "401 UNAUTHORIZED")" "남의 학번으로 신청 $F1 / 남의 현황 조회 $F2 / 토큰 없이 신청 $F3"

# ---------------------------------------------------------------- TEST-20 역할별 권한
call GET /api/admin/consistency "$T30"; R1="$CODE"
TA=$(tok admin ADMIN admin1234); call GET /api/admin/consistency "$TA"; R2="$CODE"
call POST /api/enrollments "$TA" '{"studentId":2026002930,"sectionId":601}'; R3="$CODE"
result TEST-20 "$(t "$R1" = 403 -a "$R2" = 200 -a "$R3" = 403)" "학생이 관리자 API $R1 / 관리자가 관리자 API $R2 / 관리자가 학생 API $R3"

# ---------------------------------------------------------------- TEST-21 로그아웃과 토큰 만료
call POST /api/auth/logout "$T30"; call GET /api/students/2026002930/status "$T30"; X1="$CODE $(printf '%s' "$RES" | f error)"
start APP_AUTH_TOKEN_TTL_SECONDS=2; TX=$(tok 2026002930); sleep 3
call GET /api/students/2026002930/status "$TX"; X2="$CODE $(printf '%s' "$RES" | f error)"
result TEST-21 "$(t "$X1" = "401 UNAUTHORIZED" -a "$X2" = "401 TOKEN_EXPIRED")" "로그아웃한 토큰 $X1 / 유효 시간(2초) 지난 토큰 $X2"

# ---------------------------------------------------------------- TEST-22 경로 변형 우회·분반 상세 권한
start; T30=$(tok 2026002930); TA=$(tok admin ADMIN admin1234); BY=""; BAD=0
for u in /api/admin/consistency /api/%61dmin/consistency "/api/admin;x/consistency" /api//admin/consistency /API/admin/consistency /api/./admin/consistency /api/sections/../admin/consistency /api/admin/consistency/; do
  c=$(curl -s --path-as-is -o /dev/null -w '%{http_code}' "$B$u" -H "Authorization: Bearer $T30"); BY="$BY $c"; [ "$c" = 200 ] && BAD=$((BAD+1))
done
c=$(curl -s --path-as-is -o /dev/null -w '%{http_code}' -X PATCH "$B/api/%61dmin/sections/601" -H 'Content-Type: application/json' -H "Authorization: Bearer $T30" -d '{"capacity":40}')
CAP=$(q "SELECT capacity FROM section WHERE section_id=601")
call GET /api/admin/sections/601/detail ""; D1=$CODE
call GET /api/admin/sections/601/detail "$T30"; D2=$CODE
call GET /api/admin/sections/601/detail "$TA"; D3=$CODE
call GET /api/sections/601/detail ""; D4=$CODE
LEAK=$(curl -s "$B/api/sections?semester=2026-1&size=50" | grep -c '"studentId"')
result TEST-22 "$(t "$BAD" = 0 -a "$c" = 403 -a "$CAP" = 30 -a "$D1" = 401 -a "$D2" = 403 -a "$D3" = 200 -a "$D4" = 404 -a "$LEAK" = 0)" "학생 토큰으로 관리자 API 경로 변형 8종 →$BY (200 없음), 인코딩 경로로 정원 변경 $c·정원 $CAP 유지 / 분반 상세: 토큰 없음 $D1, 학생 $D2, 관리자 $D3, 예전 공개 주소 $D4 / 공개 검색 응답의 학번 $LEAK건"

# ---------------------------------------------------------------- TEST-23 만료 토큰 메모리 정리
start APP_AUTH_TOKEN_TTL_SECONDS=1 APP_AUTH_CLEANUP_INTERVAL_MS=1000
tok 2026002930 > /dev/null; tok 2026002931 > /dev/null; tok admin ADMIN admin1234 > /dev/null; sleep 4
DEL=$(grep -o '만료 토큰 정리: [0-9]*개 삭제' "$LOG" | grep -o '[0-9]*' | awk '{s+=$1} END {print s+0}'); LEFT=$(grep -o '남은 토큰 [0-9]*개' "$LOG" | tail -1)
result TEST-23 "$(t "${DEL:-0}" = 3 -a "$LEFT" = "남은 토큰 0개")" "유효 시간 1초 토큰 3개 발급, 사용하지 않고 4초 대기 → 서버가 만료 토큰 ${DEL:-0}개 자동 삭제, $LEFT"

stop; reset
echo "합계: PASS $PASS / FAIL $FAIL  (결과 파일: $OUT)" | tee -a "$OUT"
