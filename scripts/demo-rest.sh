#!/usr/bin/env bash
# TEST-09, 10, 11, 12를 한 번에 실행한다. 설정을 바꿔 가며 별도 포트(기본 60518)에서 서버를 직접 켜고 끈다.
# 사용: set -a; source .env; set +a; ./scripts/demo-rest.sh
set -u
cd "$(dirname "$0")/.."
: "${DB_URL:?먼저 접속 정보를 불러오세요: set -a; source .env; set +a}"
PORT2="${DEMO_PORT:-60518}"
export BASE="http://localhost:$PORT2"
LOG="/tmp/waitclass-demo-$(id -un).log"
APP_PID=""

stop() { if [ -n "$APP_PID" ]; then kill "$APP_PID" 2>/dev/null; wait "$APP_PID" 2>/dev/null; APP_PID=""; fi; }
trap stop EXIT
start() {   # start [ENV=VAL ...]
  stop
  PORT="$PORT2" env "$@" java -jar waitclass.jar > "$LOG" 2>&1 &
  APP_PID=$!
  for _ in $(seq 1 80); do curl -s -o /dev/null "$BASE/api/sections?size=1" && return 0; sleep 0.5; done
  echo "서버 시작 실패 (포트 $PORT2 사용 중이면 DEMO_PORT=60519 로 다시 실행)"; tail -5 "$LOG"; exit 1
}
reset() { ./scripts/reset-db.sh > /dev/null 2>&1 || { echo "DB 초기화 실패: .env의 DB 접속 정보를 확인하세요"; exit 1; }; }
q() { psql -tA -c "$1"; }
state() { q "SELECT '인원 ' || (SELECT enrolled_count FROM section WHERE section_id=$1) || ' / 수강행 ' || (SELECT count(*) FROM enrollment WHERE section_id=$1) || ' / 대기행 ' || (SELECT count(*) FROM waitlist WHERE section_id=$1) || ' / 이력행 ' || (SELECT count(*) FROM enrollment_log)"; }
check() { local out; out=$(psql -tA -v ON_ERROR_STOP=1 -f sql/check.sql) || { echo "  정합성 점검 실행 실패"; exit 1; }; local n; n=$(printf "%s" "$out" | grep -c . || true); if [ "$n" = 0 ]; then echo "  정합성 점검(check.sql): 0행 → 정상"; else echo "  정합성 점검: 위반 $n행"; fi; }
title() { echo; echo "================ $1 ================"; }
PW="${DEMO_PASSWORD:-pass1234}"
token() { curl -s -X POST "$BASE/api/auth/login" -H 'Content-Type: application/json' -d "{\"role\":\"STUDENT\",\"loginId\":\"$1\",\"password\":\"$PW\"}" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p'; }
as() { local st="$1"; shift; curl -s -H "Authorization: Bearer $(token "$st")" "$@"; }   # as <학번> <curl 인자...>

# ---------------------------------------------------------------- TEST-09
title "TEST-09 승급 도중 강제 오류 → 전체 롤백"
reset; start APP_FAULT_PROMOTE=true
S=12; M=$(q "SELECT student_id FROM enrollment WHERE section_id=$S ORDER BY student_id LIMIT 1")
B=$(state $S); echo "  취소 전: $B"
echo "  요청: 분반 $S 에서 $M 취소 → $(as "$M" -X DELETE "$BASE/api/enrollments/$S/$M")"
A=$(state $S); echo "  취소 후: $A"
if [ "$B" = "$A" ]; then echo "  → 취소도 승급도 반영되지 않음 (롤백 성공)"; else echo "  → 값이 달라짐 (확인 필요)"; fi

# ---------------------------------------------------------------- TEST-10
title "TEST-10 트랜잭션 도중 서버 강제 종료 → 자동 롤백"
start APP_FAULT_DELAY_MS=5000
B=$(state $S); echo "  취소 전: $B"
TK=$(token "$M"); ( curl -s -X DELETE "$BASE/api/enrollments/$S/$M" -H "Authorization: Bearer $TK" > /dev/null ) &
sleep 2
echo "  취소 처리 중(커밋 전)에 서버 프로세스 강제 종료 (kill -9)"
kill -9 "$APP_PID" 2>/dev/null; wait "$APP_PID" 2>/dev/null; APP_PID=""
sleep 1
A=$(state $S); echo "  종료 후: $A"
if [ "$B" = "$A" ]; then echo "  → 커밋 전 변경이 모두 사라짐 (자동 롤백 성공)"; else echo "  → 값이 달라짐 (확인 필요)"; fi
check

# ---------------------------------------------------------------- TEST-11
title "TEST-11 수강생 2명 동시 취소 → 서로 다른 대기자 승급"
reset; start APP_FAULT_DELAY_MS=500
S=$(q "SELECT section_id FROM section s WHERE enrolled_count = capacity AND (SELECT count(*) FROM waitlist w WHERE w.section_id = s.section_id) >= 4 ORDER BY section_id LIMIT 1 OFFSET 1")
read -r M1 M2 <<< "$(q "SELECT string_agg(student_id::text, ' ') FROM (SELECT student_id FROM enrollment WHERE section_id=$S ORDER BY student_id LIMIT 2) x")"
echo "  분반 $S 대기열: $(q "SELECT string_agg(student_id::text, ', ' ORDER BY waitlist_id) FROM waitlist WHERE section_id=$S")"
./scripts/concurrent.sh cancel-two "$S" "$M1" "$M2" | sed 's/^/  /'
echo "  승급된 학생: $(q "SELECT string_agg(student_id::text, ', ') FROM enrollment WHERE section_id=$S AND enroll_type='PROMOTED'")"
echo "  인원/정원: $(q "SELECT enrolled_count || '/' || capacity FROM section WHERE section_id=$S")"
check

# ---------------------------------------------------------------- TEST-12
title "TEST-12 분반 맞교환: 잠금 순서 미고정(교착 상태) vs 고정"
read -r P1 P2 <<< "$(q "SELECT a.section_id || ' ' || b.section_id FROM section a JOIN section b ON a.course_id = b.course_id AND a.section_id < b.section_id WHERE a.enrolled_count < a.capacity - 1 AND b.enrolled_count < b.capacity - 1 AND NOT EXISTS (SELECT 1 FROM waitlist w WHERE w.section_id IN (a.section_id, b.section_id)) ORDER BY a.section_id LIMIT 1 OFFSET 3")"
X=2026002960; Y=2026002961
prep() {
  reset; start
  as "$X" -o /dev/null -X POST "$BASE/api/enrollments" -H 'Content-Type: application/json' -d "{\"studentId\":$X,\"sectionId\":$P1}"
  as "$Y" -o /dev/null -X POST "$BASE/api/enrollments" -H 'Content-Type: application/json' -d "{\"studentId\":$Y,\"sectionId\":$P2}"
}
where() { q "SELECT string_agg(student_id || '→분반 ' || section_id, ', ' ORDER BY student_id) FROM enrollment WHERE student_id IN ($X, $Y)"; }

prep; echo "  준비: $(where)  (X=$X 는 $P1→$P2, Y=$Y 는 $P2→$P1 로 동시에 변경)"
echo "  [비교] 요청 순서대로 잠금, 재시도 끔"
start APP_DEMO_UNORDERED_LOCK=true APP_FAULT_DELAY_MS=1000
./scripts/concurrent.sh swap "$P1" "$P2" "$X" "$Y" | sed 's/^/    /'
echo "    결과: $(where)"

prep
echo "  [기본] section_id 오름차순으로 잠금 고정(QRY-17), 재시도 켬"
start APP_FAULT_DELAY_MS=1000
./scripts/concurrent.sh swap "$P1" "$P2" "$X" "$Y" | sed 's/^/    /'
echo "    결과: $(where)"
check

stop
reset
echo; echo "모든 시연 완료. DB는 초기 상태로 되돌려 두었습니다."
