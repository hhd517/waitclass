#!/usr/bin/env bash
# 스키마와 초기 데이터를 다시 넣어 시연 전 상태로 되돌린다. (테이블을 지우고 다시 만들므로 본인 프로젝트 DB에서만 실행)
# 접속 정보는 PGHOST, PGPORT, PGUSER, PGDATABASE, PGPASSWORD 환경변수를 사용한다.
#   사용: set -a; source .env; set +a; ./scripts/reset-db.sh
set -euo pipefail
cd "$(dirname "$0")/.."
PGOPTIONS='-c client_min_messages=warning' psql -q -v ON_ERROR_STOP=1 -f sql/schema.sql -f sql/seed.sql
psql -c "SELECT section_id, enrolled_count, capacity FROM section WHERE section_id = 601;"
echo "초기화 완료"
