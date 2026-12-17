# WaitClass

PostgreSQL 기반 수강신청 정원·대기순번 관리와 취소 시 자동 승급 시스템입니다.
동국대학교 데이터베이스 수업 텀프로젝트(1인)로 만들었습니다.

## 핵심

- **동시 신청에도 정원 초과 없음**: 마지막 한 자리에 두 명이 동시에 신청하면 한 명만 확정되고 한 명은 대기열로 갑니다. 분반 행 잠금(`FOR UPDATE`), 조건부 UPDATE, CHECK 제약조건으로 세 번 막습니다.
- **학점 상한 write skew 방지**: 같은 학생이 두 분반에 동시에 신청하면 READ COMMITTED에서는 21학점까지 들어가지만, SERIALIZABLE에서는 18학점에서 멈춥니다. 직렬화 실패(40001)와 교착 상태(40P01)는 최대 3회 자동 재시도합니다.
- **취소와 승급은 한 트랜잭션**: 수강을 취소하면 대기 1순위가 자동 승급됩니다. 중간에 오류가 나거나 서버가 강제 종료돼도 전체가 롤백됩니다.
- **교착 상태 방지**: 두 학생이 분반을 맞바꿀 때 잠금 순서를 `section_id` 오름차순으로 고정합니다.
- **인덱스 효과 측정**: 처리 이력 56만 행에서 기간별 집계가 Seq Scan 28.5ms에서 Bitmap Index Scan 7.3ms로 줄었습니다.
- **로그인과 접근 제어**: BCrypt 비밀번호 해시, 만료 토큰, 역할별 권한 검사(컨트롤러 단위)를 적용했고 모든 SQL은 매개변수로 실행합니다.
- **자동 테스트 23개**: `scripts/run-tests.sh` 하나로 정상, 동시성, 롤백, 잘못된 입력, 성능, 권한 테스트를 돌리며 23개 모두 통과했습니다 (`results/test-results.txt`).

## 기술 스택

Java 17, Spring Boot 3.3, Spring JDBC(`NamedParameterJdbcTemplate`), PostgreSQL 16, Gradle, HTML·JavaScript

## 시연용 계정

| 역할 | 아이디 | 비밀번호 |
|---|---|---|
| 학생 | 2026000001 ~ 2026003000 (학번) | `pass1234` |
| 관리자 | `admin` | `admin1234` |

시연용 초기 데이터라 모든 학생의 비밀번호가 같다. DB에는 BCrypt 해시만 저장된다.

## 폴더 구조

```
sql/schema.sql        테이블 8개(관리자 계정 포함), 제약조건, 인덱스
sql/seed.sql          학생 3,000 / 관리자 1 / 분반 601 / 수강 약 13,000 / 대기 약 400 / 이력 60,000건 (분반 601은 28/30)
sql/check.sql         정합성 점검 (QRY-23, QRY-24) — 결과 0행이어야 정상
sql/explain.sql       TEST-15 인덱스 전후 실행 계획 비교 (이력 50만 건 추가)
scripts/reset-db.sh   스키마·초기 데이터 다시 넣기
scripts/run-tests.sh  TEST-01~23 전체 자동 실행, PASS/FAIL과 실제 결과를 results/test-results.txt로 저장
scripts/concurrent.sh 동시 요청 시연 (두 학생이 각자 로그인한 뒤 동시에 요청)
scripts/demo-rest.sh  TEST-09~12만 따로 실행
scripts/demo-kill.sh  실행 중 중단 시연: 취소 트랜잭션 도중 시연용 앱(60518)을 kill -9 하고 롤백 확인 (운영 앱은 그대로)
src/main/java/kr/dongguk/waitclass
  ├─ auth/AuthService.java            FUNC-16 로그인, 17 로그아웃, 18 토큰 확인
  ├─ auth/AuthInterceptor.java        역할별 접근 제어 (401/403), auth/Access.java 권한 표시
  ├─ tx/TxRetryExecutor.java          FUNC-08 재시도
  ├─ service/EnrollmentService.java   FUNC-02 신청, 03 취소, 04 자동 승급, 07 분반 변경
  ├─ service/WaitlistService.java     FUNC-05 대기 취소, 06 내 현황
  ├─ service/SectionQueryService.java FUNC-01 검색
  ├─ service/AdminSectionService.java FUNC-09 분반 등록, 10 정원 변경
  ├─ service/StatisticsService.java   FUNC-11~13 통계
  ├─ service/ConsistencyService.java  FUNC-15 정합성 점검
  └─ repository/*.java                QRY-01~28 (SQL 원문)
src/main/resources/static/index.html  웹 화면 (로그인 → 학생 화면 / 관리자 화면)
src/main/resources/static/demo.html   동시성 시연 도구 (관리자로 로그인한 뒤 관리자 화면에서 열기)
src/main/resources/static/api-docs.html  API 문서 (Swagger UI, openapi.yaml을 읽어 표시)
docs/openapi.yaml     OpenAPI 3 API 명세
```

## 실행 방법

PostgreSQL 16과 Java 17 이상이 필요합니다. DB 접속 정보는 환경 변수로만 넘깁니다.

```bash
export PGHOST=127.0.0.1 PGPORT=5432 PGUSER=<DB 사용자> PGDATABASE=<DB 이름> PGPASSWORD='<DB 비밀번호>'
./scripts/reset-db.sh                       # 스키마와 초기 데이터 생성

export DB_URL=jdbc:postgresql://127.0.0.1:5432/<DB 이름> DB_USER=<DB 사용자> DB_PASSWORD="$PGPASSWORD"
./gradlew bootRun                           # http://localhost:60517
```

포트를 바꾸려면 `PORT`, 토큰 유효 시간은 `APP_AUTH_TOKEN_TTL_SECONDS`(기본 7200초)로 설정합니다.

## 전체 테스트 한 번에 실행

```bash
./scripts/run-tests.sh             # 포트 60518에서 설정을 바꿔 가며 서버를 직접 켜고 끈다 (약 2분)
```

TEST-01~23을 순서대로 실행하고 각 항목의 PASS/FAIL과 실제 결과를 출력한다. 끝나면 DB를 초기 상태로 되돌린다.

## 시연 절차 (TEST ID는 명세서 Test 시트)

응답의 `retries`는 직렬화 실패 후 재시도한 횟수다. API를 직접 호출할 때는 먼저 로그인해서 토큰을 받는다.

```bash
B=http://localhost:60517
TOKEN=$(curl -s -X POST $B/api/auth/login -H 'Content-Type: application/json' \
  -d '{"role":"STUDENT","loginId":"2026002930","password":"pass1234"}' | sed 's/.*"token":"\([^"]*\)".*/\1/')
curl -X POST $B/api/enrollments -H 'Content-Type: application/json' -H "Authorization: Bearer $TOKEN" \
  -d '{"studentId":2026002930,"sectionId":601}'
```

- **TEST-02 → TEST-03 → TEST-04는 초기화 없이 이어서 실행한다.** 초기 데이터에서 분반 601은 28/30이라, TEST-02로 29/30을 만든 뒤 TEST-03(마지막 자리), 그 결과(30/30, 대기 1명) 위에서 TEST-04를 한다.
- 나머지 시나리오는 각각 시작 전에 `./scripts/reset-db.sh`로 초기화한다. 초기화가 실패하면 스크립트가 오류로 멈춘다.
- `concurrent.sh`는 두 학생을 먼저 로그인시킨 뒤 요청만 동시에 보낸다 (시연 비밀번호는 `DEMO_PASSWORD`, 기본 `pass1234`).

| 시나리오 | 서버 실행 설정 | 명령 | 기대 결과 |
|---|---|---|---|
| TEST-02 정상 신청 | 기본 | 위 curl 예시 | ENROLLED, 29/30 |
| TEST-03 마지막 자리 동시 신청 | `APP_FAULT_DELAY_MS=1000` | `./scripts/concurrent.sh enroll 601 2026002931 2026002932` | 한 명 ENROLLED, 한 명 WAITLISTED(retries 1), 30/30 |
| TEST-04 새치기 방지 | 기본 | `./scripts/concurrent.sh cancel-and-enroll 601 2026002901 2026002933` | 대기자 승급, 신규 학생은 대기 |
| TEST-06 학점 write skew (비교) | `APP_DEMO_ISOLATION=READ_COMMITTED APP_FAULT_DELAY_MS=1000` | 15학점 학생으로 `./scripts/concurrent.sh enroll-two 2026002940 14 20` | 둘 다 성공 → 21학점 (이상 현상) |
| TEST-06 학점 write skew | `APP_FAULT_DELAY_MS=1000` | 위와 같음 | 1건 성공, 1건 CREDIT_LIMIT_EXCEEDED(retries 1) → 18학점 |
| TEST-09 승급 중 오류 | `APP_FAULT_PROMOTE=true` | 마감·대기 분반에서 취소 | 500 오류, 모든 행 수 그대로 |
| TEST-10 실행 중 중단 | `APP_FAULT_DELAY_MS=5000` | 취소 요청 후 서버 강제 종료 | 변경 없음, `check.sql` 0행 |
| TEST-11 동시 취소 | 기본 | `./scripts/concurrent.sh cancel-two <분반> <학번1> <학번2>` | 서로 다른 대기자 2명 승급 |
| TEST-12 교착 상태 (비교) | `APP_DEMO_UNORDERED_LOCK=true APP_FAULT_DELAY_MS=1000` | `./scripts/concurrent.sh swap 4 304 2026002960 2026002961` | 한쪽 DEADLOCK(40P01) |
| TEST-12 잠금 순서 고정 | `APP_FAULT_DELAY_MS=1000` | 위와 같음 | 둘 다 CHANGED(한쪽 retries 1) |
| TEST-15 실행 계획 | - | `psql -f sql/explain.sql` | 인덱스 있음: Index/Bitmap Scan, 없음: Seq Scan |
| TEST-18~23 로그인·권한 | 기본 | `./scripts/run-tests.sh` | 401/403 응답, 해시 저장, 경로 변형 우회 차단, 만료 토큰 정리 |

설정 예: `APP_FAULT_DELAY_MS=1000 java -jar waitclass.jar`

TEST-06은 학생 2026002940이 먼저 분반 1, 2, 7, 8, 13(모두 3학점)에 신청해 15학점을 만든 뒤 실행한다 (시연 도구의 "15학점 준비" 버튼과 같음).
TEST-12는 학생 2026002960이 분반 4, 2026002961이 분반 304에 먼저 신청한 뒤 실행한다.

## API

전체 명세(요청·응답 형식, 오류 코드)는 OpenAPI 3 문서 `docs/openapi.yaml`에 있고, 실행 중인 서버의 `/api-docs.html`에서 Swagger UI로 볼 수 있다.

인증 열의 "공개"는 토큰 없이 호출 가능, "학생"·"관리자"는 `Authorization: Bearer <토큰>`이 필요하다.

| 메서드·경로 | 인증 | 기능 |
|---|---|---|
| `POST /api/auth/login` `{role: STUDENT\|ADMIN, loginId, password}` | 공개 | 로그인, 토큰 발급 |
| `POST /api/auth/logout`, `GET /api/auth/me` | 로그인 | 로그아웃(토큰 폐기), 내 정보 |
| `GET /api/sections?semester=&deptId=&credits=&keyword=&onlyOpen=&sort=course\|remaining\|wait&page=&size=` | 공개 | 분반 검색 |
| `POST /api/enrollments` `{studentId, sectionId}` | 학생(본인) | 수강신청 |
| `DELETE /api/enrollments/{sectionId}/{studentId}` | 학생(본인) | 수강 취소·자동 승급 |
| `POST /api/enrollments/change` `{studentId, fromSectionId, toSectionId}` | 학생(본인) | 분반 변경 |
| `DELETE /api/waitlist/{sectionId}/{studentId}` | 학생(본인) | 대기 취소 |
| `GET /api/students/{studentId}/status?semester=` | 학생(본인) | 내 수강·대기순번 |
| `POST /api/admin/sections`, `PATCH /api/admin/sections/{id}` `{capacity}` | 관리자 | 분반 등록, 정원 변경 |
| `GET /api/admin/stats/fill-rate`, `/stats/daily?from=&to=`, `/stats/competition`, `/api/admin/consistency` | 관리자 | 통계, 정합성 점검 |
| `GET /api/admin/sections/{id}/detail` | 관리자 | 분반 상세 (대기자 학번·처리 이력, 시연 도구용) |

오류 응답: 로그인 안 함·토큰 만료 401(`UNAUTHORIZED`, `TOKEN_EXPIRED`), 아이디·비밀번호 불일치 401(`INVALID_CREDENTIALS`), 다른 학생 학번 사용·역할 불일치 403(`FORBIDDEN`).

## 발표 자료
- 발표 슬라이드: [docs/presentation/WaitClass_slides.pdf](docs/presentation/WaitClass_slides.pdf)
- 시연 영상 (2분 15초): [docs/presentation/WaitClass_demo.mp4](docs/presentation/WaitClass_demo.mp4)
