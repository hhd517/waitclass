#!/usr/bin/env bash
# WaitClass 동시성 시연 스크립트: 각 학생으로 먼저 로그인해 토큰을 받은 뒤, 두 요청을 동시에 보내고 결과를 나란히 출력한다.
#   BASE: 서버 주소 (기본 http://localhost:60517), DEMO_PASSWORD: 시연용 학생 비밀번호 (기본 pass1234)
#
#   ./scripts/concurrent.sh enroll            <분반> <학번1> <학번2>      # SC-02 마지막 자리 동시 신청
#   ./scripts/concurrent.sh enroll-two        <학번> <분반A> <분반B>      # SC-04 같은 학생 동시 신청(학점 write skew)
#   ./scripts/concurrent.sh cancel-and-enroll <분반> <취소학번> <신규학번> # SC-03 취소와 신규 신청 동시
#   ./scripts/concurrent.sh cancel-two        <분반> <학번1> <학번2>      # TEST-11 동시 취소
#   ./scripts/concurrent.sh swap              <분반A> <분반B> <학번X> <학번Y>  # SC-05 X: A→B, Y: B→A
set -u
BASE="${BASE:-http://localhost:60517}"
PW="${DEMO_PASSWORD:-pass1234}"
JSON='Content-Type: application/json'

token() {   # token <학번> → 로그인 토큰
  curl -s -X POST "$BASE/api/auth/login" -H "$JSON" \
       -d "{\"role\":\"STUDENT\",\"loginId\":\"$1\",\"password\":\"$PW\"}" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p'
}
enroll() { curl -s -X POST "$BASE/api/enrollments" -H "$JSON" -H "Authorization: Bearer $3" -d "{\"studentId\":$1,\"sectionId\":$2}"; }
cancel() { curl -s -X DELETE "$BASE/api/enrollments/$2/$1" -H "Authorization: Bearer $3"; }
change() { curl -s -X POST "$BASE/api/enrollments/change" -H "$JSON" -H "Authorization: Bearer $4" \
             -d "{\"studentId\":$1,\"fromSectionId\":$2,\"toSectionId\":$3}"; }

run_pair() {   # run_pair "라벨1" "명령1" "라벨2" "명령2"  (로그인은 미리 끝내고, 업무 요청만 동시에 보낸다)
  local t1 t2; t1=$(mktemp); t2=$(mktemp)
  ( eval "$2" > "$t1" ) &
  ( eval "$4" > "$t2" ) &
  wait
  echo "[$1] $(cat "$t1")"
  echo "[$3] $(cat "$t2")"
  rm -f "$t1" "$t2"
}

need() { if [ -z "$1" ]; then echo "로그인 실패: 학번과 비밀번호(DEMO_PASSWORD)를 확인하세요"; exit 1; fi; }

case "${1:-}" in
  enroll)            A=$(token "$3"); B=$(token "$4"); need "$A"; need "$B"
                     run_pair "$3" "enroll $3 $2 $A" "$4" "enroll $4 $2 $B" ;;
  enroll-two)        A=$(token "$2"); need "$A"
                     run_pair "$3" "enroll $2 $3 $A" "$4" "enroll $2 $4 $A" ;;
  cancel-and-enroll) A=$(token "$3"); B=$(token "$4"); need "$A"; need "$B"
                     run_pair "cancel $3" "cancel $3 $2 $A" "enroll $4" "sleep 0.05; enroll $4 $2 $B" ;;
  cancel-two)        A=$(token "$3"); B=$(token "$4"); need "$A"; need "$B"
                     run_pair "cancel $3" "cancel $3 $2 $A" "cancel $4" "cancel $4 $2 $B" ;;
  swap)              A=$(token "$4"); B=$(token "$5"); need "$A"; need "$B"
                     run_pair "X $4: $2→$3" "change $4 $2 $3 $A" "Y $5: $3→$2" "change $5 $3 $2 $B" ;;
  *) sed -n '2,11p' "$0"; exit 1 ;;
esac
