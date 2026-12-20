#!/usr/bin/env bash
# 실행 중 중단 시연: 취소 처리 도중 서버를 kill -9로 강제 종료하고, 커밋 전 변경이 모두 롤백되는지 확인한다.
# 운영 중인 앱(60517)은 건드리지 않고, 시연용 포트(기본 60518)에 앱을 하나 더 띄워서 그 앱만 종료한다.
#   사용: set -a; source .env; set +a; ./scripts/demo-kill.sh
set -u
cd "$(dirname "$0")/.."
: "${DB_URL:?먼저 접속 정보를 불러오세요: set -a; source .env; set +a}"
PORT2="${DEMO_PORT:-60518}"
B="http://localhost:$PORT2"
LOG="/tmp/waitclass-demo-kill-$(id -un).log"
q() { psql -tA -c "$1"; }
line() { printf '%s\n' "------------------------------------------------------------"; }

# 정원이 찬 분반 중 대기자가 있는 분반과, 그 분반의 수강생 한 명을 고른다
S=$(q "SELECT s.section_id FROM section s WHERE s.enrolled_count = s.capacity AND EXISTS (SELECT 1 FROM waitlist w WHERE w.section_id = s.section_id) ORDER BY s.section_id LIMIT 1")
[ -z "$S" ] && { echo "정원이 찬 분반이 없습니다. ./scripts/reset-db.sh 후 다시 실행하세요"; exit 1; }
M=$(q "SELECT student_id FROM enrollment WHERE section_id = $S ORDER BY student_id LIMIT 1")
state() { q "SELECT '신청 ' || enrolled_count || '/' || capacity || ', 대기 ' || (SELECT count(*) FROM waitlist WHERE section_id = $S) || '명, 학생 $M 수강 ' || (SELECT count(*) FROM enrollment WHERE section_id = $S AND student_id = $M) || '건' FROM section WHERE section_id = $S"; }

if [ -z "${DEMO_PW:-}" ]; then read -rsp "시연 학생 비밀번호: " DEMO_PW; echo; fi

echo "[1] 시연용 앱 실행 (포트 $PORT2, 취소 처리 중 5초 지연)"
PORT="$PORT2" APP_FAULT_DELAY_MS=5000 java -jar waitclass.jar > "$LOG" 2>&1 &
APP_PID=$!
for _ in $(seq 1 80); do curl -s -o /dev/null "$B/api/sections?size=1" && break; sleep 0.5; done
echo "    PID $APP_PID 실행 완료"
line
echo "[2] 취소 전 DB 상태 (분반 $S)"
BEFORE=$(state); echo "    $BEFORE"
line
TK=$(curl -s -X POST "$B/api/auth/login" -H 'Content-Type: application/json' \
      -d "{\"role\":\"STUDENT\",\"loginId\":\"$M\",\"password\":\"$DEMO_PW\"}" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
[ -z "$TK" ] && { echo "로그인 실패: 비밀번호를 확인하세요"; kill "$APP_PID"; exit 1; }
echo "[3] 학생 $M 수강 취소 요청 전송 → 삭제, 인원 감소, 대기자 승급이 한 트랜잭션에서 진행 중"
( curl -s -o /dev/null -X DELETE "$B/api/enrollments/$S/$M" -H "Authorization: Bearer $TK" ) &
sleep 2
TXS=$(q "SELECT state FROM pg_stat_activity WHERE datname = current_database() AND usename = current_user AND state = 'idle in transaction' LIMIT 1")
echo "    DB에서 본 앱 연결 상태: ${TXS:-확인 안 됨} (아직 커밋 전)"
echo "    커밋 전 서버 강제 종료: kill -9 $APP_PID"
kill -9 "$APP_PID"; wait "$APP_PID" 2>/dev/null; sleep 1
line
echo "[4] 강제 종료 후 DB 상태 (분반 $S)"
AFTER=$(state); echo "    $AFTER"
BAD=$(psql -tA -f sql/check.sql | grep -c .)
echo "    정합성 점검 (sql/check.sql): ${BAD}행"
line
if [ "$BEFORE" = "$AFTER" ] && [ "$BAD" = 0 ]; then
  echo "결과: 취소, 인원 감소, 승급 모두 반영되지 않음 → 트랜잭션 전체 롤백 확인"
else
  echo "결과: 상태가 달라졌습니다. 로그를 확인하세요 ($LOG)"
fi
