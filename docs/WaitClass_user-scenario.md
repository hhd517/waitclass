# 사용자 시나리오 — WaitClass: PostgreSQL 기반 수강신청 정원·대기순번 및 취소 시 자동 승급 관리 시스템

| 항목 | 내용 |
|---|---|
| 팀명 | WaitClass |
| 팀원 (이름/학번) | 한혜담 / 2024112154 (1인 팀) |
| 제출일 | 2026-12-18 |
| 문서 버전 | v2 (로그인·접근 제어 추가, 실행 환경과 테스트 결과 반영) |

관련 문서: `WaitClass_erd.pdf`(ERD), `WaitClass_spec.xlsx`(요구사항·기능·함수·질의·테스트 명세). 이 문서의 테이블 이름, REQ/QRY/TEST ID는 두 문서와 같습니다.

## 1. 프로젝트 개요

수강신청 기간에는 인기 강의의 마지막 자리에 여러 학생이 동시에 신청하고, 수강 취소로 생긴 빈자리를 대기자에게 넘기는 과정에서 정원 초과, 중복 신청, 대기순번 오류, 취소만 반영되고 승급은 누락되는 불일치가 생길 수 있습니다.
WaitClass는 전체 학사 시스템이 아니라 **분반별 수강 정원과 대기열**로 범위를 좁혀, 이 규칙들을 PostgreSQL의 제약조건, 트랜잭션, 격리 수준, 행 잠금으로 보장합니다.
관리하는 데이터는 학과, 학생, 과목, 분반, 확정 수강, 대기열, 처리 이력, 관리자 계정 8개 테이블입니다.
핵심은 "확정 인원은 정원을 넘지 않는다", "학생 학점 합계는 상한을 넘지 않는다", "취소와 승급은 함께 반영되거나 함께 취소된다" 세 가지 불변식을 동시 요청과 장애 상황에서도 지키는 것입니다.

## 2. 사용자

| 사용자 | 설명 | 데이터 접근 범위 |
|---|---|---|
| 학생 | 강의를 검색하고 수강신청·취소, 대기 신청·취소, 분반 변경을 한다. | `section`·`course`·`department` 조회, 본인의 `enrollment`·`waitlist` 등록·삭제와 조회. 다른 학생 데이터는 조회 불가 |
| 관리자(학사 담당) | 분반을 개설하고 정원을 조정하며 수강 현황과 통계를 확인한다. | `section` 등록·정원 변경, 전체 `enrollment`·`waitlist`·`enrollment_log` 조회. 학생 대신 신청·취소는 하지 않음 |

두 사용자 모두 로그인해야 데이터를 바꿀 수 있습니다(SC-08). 학생은 학번, 관리자는 관리자 아이디와 비밀번호로 로그인하고, 비밀번호는 BCrypt 해시로만 저장합니다. 로그인하면 유효 시간(기본 2시간)이 있는 토큰을 받고, 이후 요청에 `Authorization: Bearer <토큰>` 헤더로 보냅니다.

| 기능 | 로그인 없이 | 학생 | 관리자 |
|---|---|---|---|
| 분반 검색 | 가능 | 가능 | 가능 |
| 수강신청·취소, 대기 취소, 분반 변경, 내 현황 | 401 | 본인 학번만 가능 (다른 학번 403) | 403 |
| 분반 등록·정원 변경, 통계, 정합성 점검, 분반 상세(대기자 학번·처리 이력) | 401 | 403 | 가능 |

회원가입, 비밀번호 찾기·변경, 계정 잠금은 범위 밖입니다. 계정은 초기 데이터(`seed.sql`)로 만듭니다.

유스케이스 관계: «include»는 기본 유스케이스 → 포함되는 유스케이스, «extend»는 확장 유스케이스 → 기본 유스케이스 방향입니다.

### 유스케이스 다이어그램

```mermaid
flowchart LR
    student(["👤 학생"])
    admin(["👤 관리자"])

    subgraph WaitClass["WaitClass 시스템"]
        UC1(["강의·분반 검색"])
        UC2(["수강신청"])
        UC3(["대기 등록"])
        UC4(["수강 취소"])
        UC5(["대기자 자동 승급"])
        UC6(["대기 취소"])
        UC7(["내 수강·대기순번 조회"])
        UC8(["분반 변경"])
        UC9(["처리 이력 기록"])
        UC10(["분반 등록·정원 변경"])
        UC11(["통계 조회"])
        UC12(["로그인·로그아웃"])
    end

    student --- UC1
    student --- UC2
    student --- UC4
    student --- UC6
    student --- UC7
    student --- UC8
    admin --- UC1
    admin --- UC10
    admin --- UC11
    student --- UC12
    admin --- UC12

    UC3 -. "«extend» 정원 마감·대기자 존재" .-> UC2
    UC4 -. "«include»" .-> UC5
    UC8 -. "«include»" .-> UC5
    UC5 -. "«extend» 정원 증가" .-> UC10
    UC2 -. "«include»" .-> UC9
    UC4 -. "«include»" .-> UC9
    UC5 -. "«include»" .-> UC9
```

검색(UC1)을 뺀 모든 유스케이스는 로그인(UC12)으로 받은 토큰이 있어야 실행됩니다. 그림이 복잡해지지 않도록 이 선행 조건은 화살표 대신 위 권한 표로 나타냈습니다.

## 3. 시나리오

시연 데이터(`seed.sql`): 학생 3,000명, 과목 301개, 분반 601개, 확정 수강 약 13,000건, 대기 약 400건, 처리 이력 60,000건. 시연용 분반 601(데이터베이스 1분반)은 정원 30명에 28명이 수강 중이고, 학번 2026002930~2026003000은 수강 내역이 없는 시연용 학생입니다.
시연 계정은 학생 2026000001~2026003000(비밀번호 `pass1234`), 관리자 `admin`(비밀번호 `admin1234`)입니다.
아래 실행 예시는 실습 서버 포트 60517 기준이며, 응답은 실제 실행 결과를 줄여 적었습니다. `$T`는 로그인으로 받은 학생 토큰, `$ADMIN_T`는 관리자 토큰입니다(SC-08). 스크립트(`concurrent.sh`)는 두 학생을 먼저 로그인시킨 뒤 요청만 동시에 보냅니다.

### SC-01. 강의 검색 후 정상 수강신청

- **사용자**: 학생 2026002930
- **상황**: 수강신청 기간에 데이터베이스 과목을 찾아 신청한다.
- **목표**: 자리가 있는 분반에 신청해 바로 확정된다.

**진행 흐름**

1. 학생이 학기·학과·키워드·"잔여석 있음" 조건으로 검색한다. → `section`·`course`·`department` JOIN 조회, 대기 인원은 `waitlist` 서브쿼리 (QRY-01, 전체 건수 QRY-02)
2. 로그인한 학생이 분반 601(28/30, 대기 0명)을 선택해 신청한다. 요청의 학번이 로그인한 학번과 같은지 먼저 확인한다(SC-08). → SERIALIZABLE 트랜잭션 시작
3. 분반 행을 잠그고 정원·인원·학점 정보를 읽는다. (QRY-03 `SELECT … FOR UPDATE`)
4. 같은 과목 중복 신청과 같은 분반 중복 대기를 확인한다. 둘 중 하나라도 해당하면 거절한다. (QRY-04)
5. 대기자가 없는지 확인하고(QRY-06), 인원을 조건부로 1 늘린다(QRY-07, 영향 행 1).
6. 즉시 확정이 가능하므로 학생의 현재 학점 합계를 확인한다(0 + 3 ≤ 18, QRY-05). 초과라면 거절하고 5단계까지 전체 롤백한다.
7. `enrollment`에 수강을 등록하고(QRY-08), `enrollment_log`에 ENROLL을 기록한다(QRY-10). → COMMIT

**실행 예시**

```bash
$ curl "localhost:60517/api/sections?semester=2026-1&keyword=데이터베이스&onlyOpen=true&page=0&size=5"
{"total":1,"page":0,"size":5,"items":[{"sectionId":601,"courseCode":"ICE4057","title":"데이터베이스","credits":3,
  "deptName":"정보통신공학과","sectionNo":1,"professor":"경민기","capacity":30,"enrolledCount":28,"remaining":2,"waitCount":0}]}

$ curl -X POST localhost:60517/api/enrollments -H 'Content-Type: application/json' \
       -H "Authorization: Bearer $T" -d '{"studentId":2026002930,"sectionId":601}'
{"result":"ENROLLED","sectionId":601,"enrolledCount":29,"capacity":30}
```

**결과**: `section(601).enrolled_count` 28 → 29, `enrollment`에 (2026002930, 601, DIRECT) 1행 추가, `enrollment_log`에 ENROLL 1행 추가.

### SC-02. 마지막 한 자리에 두 학생이 동시에 신청 (동시성 예외)

- **사용자**: 학생 2026002931, 2026002932
- **상황**: 분반 601이 29/30인 상태에서 두 학생이 거의 같은 순간에 신청한다.
- **기대 동작**: 한 명만 확정되고 다른 한 명은 대기 1번으로 등록된다. 확정 인원은 절대 31명이 되지 않는다.

**진행 흐름**

1. 두 요청이 각각 SERIALIZABLE 트랜잭션을 시작하고 분반 601 행을 `FOR UPDATE`로 잠그려 한다. (QRY-03)
2. 먼저 잠금을 얻은 A는 SC-01의 4~7단계를 진행해 인원을 30으로 만들고 COMMIT한다.
3. B는 A가 끝날 때까지 기다린다. A가 같은 행을 수정하고 커밋했으므로 B는 직렬화 실패(SQLSTATE 40001)로 롤백된다.
4. 재시도 실행기(FUNC-08)가 B를 처음부터 다시 실행한다. 이번에는 인원이 30/30이라 조건부 갱신(QRY-07)의 영향 행이 0이다.
5. B는 `waitlist`에 등록되고(QRY-09) WAITLIST 이력이 남는다. → COMMIT
6. 정원 초과를 막는 장치는 세 겹이다: 분반 행 잠금, `enrolled_count < capacity` 조건부 갱신, `CHECK (enrolled_count BETWEEN 0 AND capacity)`.

```mermaid
sequenceDiagram
    autonumber
    actor A as 학생 A
    actor B as 학생 B
    participant App as WaitClass (Spring Boot)
    participant DB as PostgreSQL

    par 동시 요청
        A->>App: POST /api/enrollments (601)
    and
        B->>App: POST /api/enrollments (601)
    end
    App->>DB: [Tx A] BEGIN ISOLATION LEVEL SERIALIZABLE
    App->>DB: [Tx B] BEGIN ISOLATION LEVEL SERIALIZABLE
    App->>DB: [Tx A] SELECT … FROM section WHERE section_id=601 FOR UPDATE (QRY-03)
    DB-->>App: 29/30, 행 잠금 획득
    App->>DB: [Tx B] SELECT … FOR UPDATE (QRY-03)
    Note over DB: Tx B는 A의 잠금 해제까지 대기
    App->>DB: [Tx A] 중복·학점·대기자 확인 (QRY-04~06)
    App->>DB: [Tx A] UPDATE section SET enrolled_count+1 WHERE enrolled_count < capacity (QRY-07)
    DB-->>App: 1 row
    App->>DB: [Tx A] INSERT enrollment, enrollment_log (QRY-08, QRY-10)
    App->>DB: [Tx A] COMMIT
    App-->>A: ENROLLED (30/30)
    DB-->>App: [Tx B] ERROR 40001 serialization failure
    App->>DB: [Tx B] ROLLBACK 후 재시도 (FUNC-08)
    App->>DB: [Tx B'] BEGIN SERIALIZABLE, SELECT … FOR UPDATE
    DB-->>App: 30/30
    App->>DB: [Tx B'] UPDATE … WHERE enrolled_count < capacity
    DB-->>App: 0 rows (마감)
    App->>DB: [Tx B'] INSERT waitlist, enrollment_log (QRY-09, QRY-10)
    App->>DB: [Tx B'] COMMIT
    App-->>B: WAITLISTED (대기 1번)
```

**실행 예시**

```bash
$ ./scripts/concurrent.sh enroll 601 2026002931 2026002932
[2026002931] {"result":"ENROLLED","sectionId":601,"enrolledCount":30,"capacity":30}
[2026002932] {"result":"WAITLISTED","sectionId":601,"position":1,"retries":1}

$ psql -c "SELECT enrolled_count, capacity,
    (SELECT COUNT(*) FROM enrollment WHERE section_id=601) AS enrolled_rows,
    (SELECT COUNT(*) FROM waitlist   WHERE section_id=601) AS waiting
  FROM section WHERE section_id=601;"
 enrolled_count | capacity | enrolled_rows | waiting
----------------+----------+---------------+---------
             30 |       30 |            30 |       1
```

(어느 학생이 확정될지는 잠금을 먼저 얻는 순서에 따라 달라집니다.)

**결과**: 확정 30명, 대기 1명. 정합성 점검 질의(QRY-23) 결과 0행. 실패한 첫 시도의 변경은 롤백되어 흔적이 없고 이력은 ENROLL 1건, WAITLIST 1건만 남는다.

### SC-03. 수강 취소와 대기자 자동 승급, 승급 중 실패 시 롤백 (트랜잭션 중단 예외)

- **사용자**: 학생 2026002901(취소), 대기자 2026002932(승급 대상)
- **상황**: SC-02 직후(30/30, 대기 1명) 수강생 한 명이 취소한다. 같은 순간 새 학생 2026002933이 신청한다. 별도로, 승급 도중 오류나 서버 강제 종료가 일어나는 경우도 확인한다.
- **기대 동작**: 취소와 승급이 하나의 트랜잭션으로 반영된다. 새 학생은 기존 대기자를 앞지르지 못하고 대기열로 간다. 중간에 실패하면 취소까지 모두 롤백된다.

**진행 흐름 (정상)**

1. 취소 트랜잭션(SERIALIZABLE)이 분반 601 행을 잠근다. (QRY-03)
2. 본인 수강을 삭제하고(QRY-11) 인원을 1 줄인다(QRY-14). CANCEL 이력 기록.
3. 빈자리가 생겼는지 확인하고(QRY-25), 대기 1순위 행을 잠그고 읽는다. (QRY-12 `ORDER BY waitlist_id LIMIT 1 FOR UPDATE`)
4. 대기자의 자격을 확인한다: 같은 과목 확정 여부(QRY-04의 `dup_course`만 사용. 승급 대상은 이미 대기 중이라 `dup_wait`는 항상 참), 학점 상한(QRY-05). 자격이 없으면 대기에서 지우고 PROMOTE_SKIP을 남긴 뒤 다음 순위를 확인한다.
5. 자격이 있으면 대기 삭제(QRY-13), 인원 증가(QRY-07), `enrollment`에 PROMOTED로 등록(QRY-08), PROMOTE 이력 기록. → COMMIT
6. 동시에 들어온 새 학생의 신청은 분반 행 잠금에서 기다리다가, 커밋 후 30/30과 대기열을 보고 대기 등록된다(규칙 R3: 대기자가 있으면 빈자리가 있어도 대기).

**진행 흐름 (예외: 승급 중 실패·중단)**

1. 장애 주입 설정(`app.fault.promote=true`)으로 5단계의 수강 등록 직전에 예외를 발생시킨다. 또는 지연 설정(`app.fault.delay-ms=5000`) 중 서버 프로세스를 강제 종료(`kill -9`)하거나 `pg_terminate_backend()`로 연결을 끊는다.
2. 트랜잭션이 커밋되지 않았으므로 PostgreSQL이 2~5단계를 모두 되돌린다(ROLLBACK).
3. 클라이언트는 오류 응답(예외) 또는 연결 종료(서버 강제 종료)를 받는다. 취소한 학생의 수강, 대기자, 인원, 이력은 모두 요청 이전과 같다.

```mermaid
sequenceDiagram
    autonumber
    actor S as 학생 (취소)
    participant App as WaitClass (Spring Boot)
    participant DB as PostgreSQL

    S->>App: DELETE /api/enrollments/601/2026002901
    App->>DB: BEGIN ISOLATION LEVEL SERIALIZABLE
    App->>DB: SELECT … FROM section WHERE section_id=601 FOR UPDATE (QRY-03)
    App->>DB: DELETE FROM enrollment … RETURNING course_id (QRY-11)
    App->>DB: UPDATE section SET enrolled_count-1 (QRY-14)
    App->>DB: INSERT enrollment_log 'CANCEL' (QRY-10)
    App->>DB: SELECT … FROM waitlist ORDER BY waitlist_id LIMIT 1 FOR UPDATE (QRY-12)
    DB-->>App: 대기 1순위 2026002932
    App->>DB: 자격 확인 (QRY-04, QRY-05)
    App->>DB: DELETE FROM waitlist (QRY-13)
    App->>DB: UPDATE section SET enrolled_count+1 WHERE enrolled_count < capacity (QRY-07)
    alt 정상
        App->>DB: INSERT enrollment (PROMOTED), enrollment_log 'PROMOTE' (QRY-08, QRY-10)
        App->>DB: COMMIT
        App-->>S: CANCELED, promoted=true
    else 승급 중 오류 / 서버 종료 / 연결 끊김
        App--xDB: 예외 발생 또는 연결 종료
        App->>DB: ROLLBACK (연결 끊김 시 서버가 자동 롤백)
        App-->>S: 500 오류 또는 연결 종료, 아무것도 변경되지 않음
    end
```

**실행 예시**

```bash
$ ./scripts/concurrent.sh cancel-and-enroll 601 2026002901 2026002933
[cancel 2026002901] {"result":"CANCELED","sectionId":601,"promoted":true}
[enroll 2026002933] {"result":"WAITLISTED","sectionId":601,"position":1}

# 예외: 승급 직전 강제 오류
$ APP_FAULT_PROMOTE=true java -jar waitclass.jar &
$ curl -X DELETE localhost:60517/api/enrollments/601/2026002902 -H "Authorization: Bearer $T"
{"error":"INTERNAL_ERROR","message":"forced failure during promotion (rolled back)"}

$ psql -c "SELECT COUNT(*) FROM enrollment WHERE student_id=2026002902 AND section_id=601;"
 count
-------
     1
```

**결과**: 정상 흐름에서는 2026002901 수강 삭제, 2026002932 PROMOTED로 추가(취소한 학생의 응답에는 승급 여부만 나오고, 누가 승급됐는지는 DB와 관리자 화면에서 확인), `enrolled_count`는 30 유지, 2026002933은 대기 1번. 예외 흐름에서는 `enrollment`, `waitlist`, `section.enrolled_count`, `enrollment_log` 행 수가 호출 전과 같고 QRY-23 결과 0행이다.

### SC-04. 같은 학생이 두 분반에 동시에 신청해 학점 상한을 넘기려는 경우 (write skew 예외)

- **사용자**: 학생 2026002940 (현재 15학점, 상한 18학점)
- **상황**: 3학점 분반 A와 B에 두 창에서 동시에 신청한다. 두 분반은 서로 다른 행이라 분반 행 잠금으로는 서로를 막지 못한다.
- **기대 동작**: 한 건만 확정되고 다른 한 건은 학점 초과로 거절된다(최종 18학점).

**진행 흐름**

1. 두 트랜잭션이 각자 다른 분반 행을 잠근다(충돌 없음).
2. 둘 다 학점 합계 15를 읽는다(QRY-05). 시연에서는 두 요청이 모두 학점을 읽은 뒤 쓰도록 지연 설정(`APP_FAULT_DELAY_MS`)으로 겹치는 구간을 만든다. 각자 "15 + 3 = 18 ≤ 18"이라 판단하고 서로 다른 `enrollment` 행을 추가한다.
3. READ COMMITTED였다면 둘 다 커밋되어 21학점이 된다. 행 단위 조건이 아니라 여러 행의 합계에 대한 조건이라 생기는 write skew이다.
4. SERIALIZABLE에서는 PostgreSQL이 "서로가 읽은 범위에 쓰기"라는 읽기-쓰기 의존성 순환을 감지해 한쪽을 40001로 실패시킨다.
5. 재시도된 트랜잭션은 18학점을 읽고 CreditLimitExceeded로 거절된다.

**실행 예시**

```bash
# 비교용: 격리 수준을 READ COMMITTED로 낮춘 경우 (이상 현상 재현)
# 서버를 APP_DEMO_ISOLATION=READ_COMMITTED APP_FAULT_DELAY_MS=1000 으로 실행한 뒤
$ ./scripts/concurrent.sh enroll-two 2026002940 14 20
[A] {"result":"ENROLLED"}   [B] {"result":"ENROLLED"}     # 21학점 (규칙 위반)

# 초기화 후 기본 설정 SERIALIZABLE (APP_FAULT_DELAY_MS=1000)
$ ./scripts/concurrent.sh enroll-two 2026002940 14 20
[A] {"result":"ENROLLED"}
[B] {"error":"CREDIT_LIMIT_EXCEEDED","message":"18학점을 초과할 수 없습니다.","retries":1}
```

**결과**: SERIALIZABLE에서는 `enrollment` 1행만 추가되어 18학점. 학점 상한 위반 점검(QRY-24) 결과 0행.

### SC-05. 두 학생의 분반 맞교환과 교착 상태 (동시성 예외)

- **사용자**: 학생 X(1분반 → 2분반), 학생 Y(2분반 → 1분반), 같은 과목
- **상황**: 분반 변경은 두 분반 행을 모두 잠근다. 두 요청이 반대 순서로 잠그면 서로를 기다리는 교착 상태가 된다. 전제 조건: 같은 과목·같은 학기의 두 분반 모두 잔여석이 1 이상이고 대기자가 없다.
- **기대 동작**: 잠금 순서를 `section_id` 오름차순으로 고정해 교착 상태가 생기지 않고, 두 변경 모두 처리된다.

**진행 흐름**

1. (비교, 재시도 끔) 요청 순서대로 잠그는 경우: X는 1분반 → 2분반, Y는 2분반 → 1분반 순으로 잠가 순환 대기가 생기고, PostgreSQL이 한쪽을 `40P01 deadlock detected`로 중단한다. 비교 전후로 seed를 다시 넣어 초기 상태를 맞춘다.
2. (기본) QRY-17 `WHERE section_id IN (…) ORDER BY section_id FOR UPDATE`로 두 요청 모두 1분반 → 2분반 순으로 잠근다. 늦은 쪽은 먼저 온 쪽이 끝날 때까지 기다린다.
3. 먼저 처리된 변경이 커밋되면 늦은 쪽은 40001로 한 번 재시도되어 처리된다.
4. 다른 과목·다른 학기 분반이거나, 대상 분반이 마감이거나 대기자가 있으면(본인이 그 분반에 대기 중인 경우 포함) 변경하지 않고 전체 롤백한다(원래 분반 유지).

**실행 예시**

```bash
# 서버를 APP_DEMO_UNORDERED_LOCK=true APP_FAULT_DELAY_MS=1000 으로 실행한 뒤
$ ./scripts/concurrent.sh swap 4 304 2026002960 2026002961
[X] {"error":"DEADLOCK","message":"deadlock detected (40P01)"}  [Y] {"result":"CHANGED"}

# 초기화 후 기본 설정
$ ./scripts/concurrent.sh swap 4 304 2026002960 2026002961
[X] {"result":"CHANGED"}  [Y] {"result":"CHANGED","retries":1}
```

**결과**: X는 2분반, Y는 1분반 수강. 두 분반의 `enrolled_count`는 변경 전과 같고, `enrollment_log`에 CHANGE 2건이 남는다.

### SC-06. 잘못된 입력과 제약조건 위반 (입력 예외)

- **사용자**: 학생, 관리자
- **상황**: 같은 분반 재신청, 같은 과목 다른 분반 신청, 정원 -1 분반 등록, 현재 인원보다 작은 정원으로 축소, 없는 분반 신청.
- **기대 동작**: 응용 프로그램이 먼저 거절하고, 우회해서 SQL을 직접 실행해도 DB 제약조건이 막는다. 데이터는 바뀌지 않는다.

**진행 흐름**

1. 중복 신청 → QRY-04로 감지해 DuplicateEnrollment 오류. psql로 직접 INSERT하면 `uq_enroll_course` 위반(23505).
2. 정원 -1 → `CHECK (capacity > 0)` 위반(23514).
3. 수강 25명 분반의 정원을 20으로 축소 → `ck_section_count` 위반(23514), 트랜잭션 롤백.
4. 없는 분반 → QRY-03 결과 없음 → 404. 직접 INSERT하면 FK 위반(23503).

**실행 예시**

```bash
$ curl -X POST localhost:60517/api/enrollments -H 'Content-Type: application/json' \
       -H "Authorization: Bearer $T" -d '{"studentId":2026002930,"sectionId":601}'
{"error":"DUPLICATE_ENROLLMENT","message":"이미 신청했거나 대기 중인 과목입니다."}

$ curl -X PATCH localhost:60517/api/admin/sections/1 -H "Authorization: Bearer $ADMIN_T" \
       -H 'Content-Type: application/json' -d '{"capacity":-1}'
{"error":"INVALID_CAPACITY","message":"정원은 1 이상이고 현재 수강 인원 이상이어야 합니다."}

$ psql -c "UPDATE section SET capacity = 1 WHERE section_id = 601;"
ERROR:  new row for relation "section" violates check constraint "ck_section_count"
```

**결과**: 모든 경우 오류만 반환되고 `section`, `enrollment`, `waitlist`, `enrollment_log`에 변화가 없다.

### SC-07. 관리자의 정원 증가와 통계 확인

- **사용자**: 관리자
- **상황**: 대기자가 많은 분반의 정원을 늘리고, 충원율·처리 건수·경쟁률을 확인한다.
- **목표**: 늘어난 자리만큼 대기자가 순서대로 승급되고, 통계가 실제 데이터와 일치한다.

**진행 흐름**

1. 충원율 90% 이상 분반과 대기 인원을 조회한다. (QRY-20, JOIN + GROUP BY + HAVING)
2. 정원을 2명 늘린다. 분반 행을 잠그고(QRY-03) 정원을 바꾼 뒤(QRY-19), 빈자리 수만큼 승급(FUNC-04)을 반복한다. 하나의 트랜잭션이다.
3. 기간별 처리 건수(QRY-21)와 경쟁률 순위(QRY-22, CTE + RANK)를 조회한다.

**실행 예시**

```bash
$ curl "localhost:60517/api/admin/stats/fill-rate?semester=2026-1&minFillRate=90" -H "Authorization: Bearer $ADMIN_T"
[{"sectionId":12,"courseCode":"CSE0012","title":"과목12","sectionNo":1,"capacity":22,"enrolledCount":22,"fillRate":100.0,"waitCount":5}, …]

$ curl -X PATCH localhost:60517/api/admin/sections/12 -H "Authorization: Bearer $ADMIN_T" \
       -H 'Content-Type: application/json' -d '{"capacity":24}'
{"sectionId":12,"capacity":24,"promoted":[2026000467,2026000598]}
```

**결과**: `section(12).capacity` 24, `enrolled_count` 24, 대기 1·2순위가 PROMOTED로 `enrollment`에 추가, 남은 대기자의 순번은 1부터 다시 계산된다(QRY-16).

### SC-08. 로그인과 역할별 접근 제어 (권한 예외)

- **사용자**: 학생 2026002930, 관리자 admin
- **상황**: 학생이 로그인해 수강 기능을 쓰고, 다른 학생의 학번이나 관리자 기능을 쓰려 한다. 로그아웃하거나 시간이 지난 토큰도 다시 써 본다.
- **기대 동작**: 본인 학번의 학생 기능과, 관리자의 관리자 기능만 실행된다. 나머지는 데이터를 바꾸지 않고 401 또는 403으로 거절된다.

**진행 흐름**

1. 학생이 학번과 비밀번호로 로그인한다. 학생 행을 학번으로 조회하고(QRY-26) 저장된 BCrypt 해시와 비밀번호를 비교한다. 관리자는 아이디로 `admin_account`를 조회한다(QRY-27).
2. 일치하면 32바이트 난수 토큰을 만들어 만료 시각과 함께 서버 메모리에 보관하고 돌려준다(FUNC-16). 아이디가 없거나 비밀번호가 틀리면 어느 쪽인지 구분하지 않고 401 INVALID_CREDENTIALS.
3. 이후 요청마다 `Authorization: Bearer` 토큰을 확인한다(FUNC-18). 토큰이 없거나 폐기됐으면 401 UNAUTHORIZED, 만료됐으면 401 TOKEN_EXPIRED.
4. 권한은 요청 URL 문자열이 아니라, 요청을 실제로 처리할 컨트롤러 메서드에 붙인 권한 표시(`@Access`: 공개·로그인·학생·관리자)로 검사한다. 그래서 `/api/%61dmin/…`, `/api/admin;x/…` 같은 경로 변형으로 관리자 검사를 건너뛸 수 없고, 권한 표시가 없는 기능은 기본으로 거부한다. 학생 API는 경로·본문의 학번이 로그인한 학번과 다르면 403 FORBIDDEN. 이 검사는 트랜잭션을 시작하기 전에 끝나므로 거절된 요청은 DB를 건드리지 않는다.
5. 다른 학생의 학번이 들어 있는 정보(분반별 대기자 명단, 처리 이력)는 관리자 API(`/api/admin/sections/{id}/detail`, QRY-28)로만 조회할 수 있다. 공개 검색은 인원·대기 인원 같은 집계만 돌려주고, 수강 취소·분반 변경 응답도 누가 승급됐는지 대신 승급 여부(`promoted`)만 알린다.
6. 로그아웃하면 토큰을 삭제한다(FUNC-17). 같은 토큰으로 다시 요청하면 401이다. 쓰이지 않고 만료된 토큰은 10분마다 메모리에서 정리한다(FUNC-19).

**실행 예시**

```bash
$ curl -X POST localhost:60517/api/auth/login -H 'Content-Type: application/json' \
       -d '{"role":"STUDENT","loginId":"2026002930","password":"pass1234"}'
{"token":"9CKq…(43자)","role":"STUDENT","studentId":2026002930,"name":"학생2930","expiresAt":"2026-12-13T07:16:48Z"}

$ curl -X POST localhost:60517/api/enrollments -H "Authorization: Bearer $T" \
       -H 'Content-Type: application/json' -d '{"studentId":2026002931,"sectionId":601}'
{"error":"FORBIDDEN","message":"본인 학번으로만 처리할 수 있습니다."}

$ curl localhost:60517/api/admin/consistency -H "Authorization: Bearer $T"
{"error":"FORBIDDEN","message":"관리자만 사용할 수 있는 기능입니다."}

$ curl --path-as-is localhost:60517/api/%61dmin/consistency -H "Authorization: Bearer $T"
{"error":"FORBIDDEN","message":"관리자만 사용할 수 있는 기능입니다."}

$ curl -X POST localhost:60517/api/auth/logout -H "Authorization: Bearer $T"
{"result":"LOGGED_OUT"}
$ curl localhost:60517/api/students/2026002930/status -H "Authorization: Bearer $T"
{"error":"UNAUTHORIZED","message":"로그인이 필요합니다. 다시 로그인하세요."}

$ psql -c "SELECT count(*) FROM student WHERE password_hash LIKE '\$2a\$10\$%';"
 count
-------
  3000
```

**결과**: 거절된 요청은 모두 데이터 변화가 없다. DB에는 평문 비밀번호가 없고 BCrypt 해시만 저장된다(TEST-18~23).

## 4. 시스템 구조

### 4.1 구성 요소

```
[학생/관리자 브라우저] ──HTTP(JSON)──▶ [WaitClass 응용 프로그램 (Java 17, Spring Boot 3.3)]
                                          │  AuthInterceptor: 토큰 확인, 컨트롤러 @Access 기준 역할 검사 (401/403)
                                          │  Controller → Service(@Transactional) → Repository
                                          │  TxRetryExecutor: 40001·40P01이면 최대 3회 재시도
                                          │  NamedParameterJdbcTemplate (매개변수화 SQL만 사용)
                                          ▼
                                  [HikariCP 커넥션 풀] ──JDBC(PostgreSQL Driver 42.7)──▶ [PostgreSQL 16]
                                                                                          └─ 개인 DB (실습 서버)
[scripts/concurrent.sh (bash + curl 병렬 요청)] ──▶ 동시성 시연      [psql] ──▶ 결과 검증, EXPLAIN ANALYZE
오류 발생 시: Spring 트랜잭션 ROLLBACK → JSON 오류 응답 / 연결 끊김·프로세스 종료 시: PostgreSQL이 미커밋 트랜잭션 자동 롤백
```

| 구성 요소 | 역할 | 사용 기술 |
|---|---|---|
| 웹 화면 | 로그인, 검색, 신청·취소, 내 현황, 관리자 화면, 동시성 시연 도구 | HTML + JavaScript (fetch), Spring Boot 정적 리소스 |
| API 계층 | 요청 검증, 오류를 JSON으로 변환 | Spring Boot 3.3 Web, Java 17 |
| 인증 | 로그인·로그아웃, 비밀번호 해시 비교, 토큰 확인, 역할·본인 검사 | `spring-security-crypto` BCrypt, Spring MVC 인터셉터 |
| 서비스 계층 | 업무 규칙, 트랜잭션 경계, 재시도 | Spring `@Transactional`, `TransactionTemplate` |
| 데이터 접근 | SQL 직접 작성, 매개변수 바인딩 | Spring JDBC `NamedParameterJdbcTemplate`, PostgreSQL JDBC 42.7, HikariCP |
| DBMS | 데이터 저장, 제약조건, 잠금, 격리 수준 | PostgreSQL 16 |
| 시연 도구 | 동시 요청 생성, 전체 테스트 자동 실행, 결과 확인 | bash, curl, psql (`concurrent.sh`, `run-tests.sh`) |

PostgreSQL을 고른 이유 (SQLite가 아닌 이유)

- **SERIALIZABLE 격리 수준(SSI)**: 학점 상한은 여러 행의 합계 조건이라 행 잠금이나 CHECK로 막을 수 없다. PostgreSQL의 SERIALIZABLE은 write skew를 감지해 한쪽을 40001로 실패시키므로 SC-04(15→21학점 이상 현상 방지)를 DB가 보장한다.
- **행 단위 잠금**: `SELECT … FOR UPDATE`로 분반 행 하나만 잠가 다른 분반 신청은 막지 않는다. SQLite는 쓰기 시 데이터베이스 파일 전체를 잠그므로 분반별 동시 신청과 잠금 순서·교착 상태 실험(SC-02, SC-05) 자체가 성립하지 않는다.
- **교착 상태 감지와 오류 코드**: 교착 상태를 `40P01`, 직렬화 실패를 `40001`로 알려 주어 응용 프로그램이 이 두 경우만 골라 재시도할 수 있다.
- **제약조건과 실행 계획**: CHECK, 복합 UNIQUE·FK를 그대로 강제하고, `EXPLAIN (ANALYZE, BUFFERS)`로 인덱스 전후 성능을 측정할 수 있다.
- **여러 클라이언트의 동시 접속**: 웹 서버와 psql, 시연 스크립트가 같은 DB에 동시에 접속하는 서버형 DBMS가 필요하고, 실습 서버에서 PostgreSQL 16을 제공한다.

API 문서: 전체 요청·응답 형식과 오류 코드는 `docs/openapi.yaml`(OpenAPI 3)에 있고, 실행 중인 앱의 `/api-docs.html`에서 Swagger UI로 볼 수 있다.

주요 API

| 메서드·경로 | 기능 | 함수 |
|---|---|---|
| `POST /api/auth/login`, `POST /api/auth/logout` | 로그인, 로그아웃 | FUNC-16, FUNC-17 |
| `GET /api/sections` | 분반 검색 (공개) | FUNC-01 |
| `POST /api/enrollments` | 수강신청(확정 또는 대기) | FUNC-02 |
| `DELETE /api/enrollments/{sectionId}/{studentId}` | 수강 취소·자동 승급 | FUNC-03, FUNC-04 |
| `POST /api/enrollments/change` | 분반 변경 | FUNC-07 |
| `DELETE /api/waitlist/{sectionId}/{studentId}` | 대기 취소 | FUNC-05 |
| `GET /api/students/{studentId}/status` | 내 수강·대기순번 | FUNC-06 |
| `POST /api/admin/sections`, `PATCH /api/admin/sections/{id}` | 분반 등록, 정원 변경 | FUNC-09, FUNC-10 |
| `GET /api/admin/stats/*` | 충원율, 기간별 건수, 경쟁률 | FUNC-11~13 |
| `GET /api/admin/sections/{id}/detail` | 분반 상세(대기자 학번·처리 이력, 시연 도구용) | FUNC-20 |

### 4.2 테이블 구성

| 테이블 | 설명 | 기본키 | 외래키 | 주요 제약조건 (UNIQUE, CHECK, NOT NULL) |
|---|---|---|---|---|
| `department` | 학과 | `dept_id` | - | `dept_name` UNIQUE, NOT NULL |
| `student` | 학생, 학생별 최대 학점, 로그인 비밀번호 해시 | `student_id`(학번) | `dept_id` → department | `CHECK (max_credits BETWEEN 1 AND 24)`, 기본값 18, `password_hash` NOT NULL |
| `admin_account` | 관리자 계정 | `admin_id` | - | `login_id` UNIQUE, `password_hash` NOT NULL |
| `course` | 과목, 학점 | `course_id` | `dept_id` → department | `course_code` UNIQUE, `CHECK (credits BETWEEN 1 AND 4)` |
| `section` | 학기별 분반, 정원, 현재 확정 인원 | `section_id` | `course_id` → course | `CHECK (capacity > 0)`, `CHECK (enrolled_count BETWEEN 0 AND capacity)`, UNIQUE(course_id, semester, section_no), UNIQUE(section_id, course_id, semester)(복합 FK 참조 대상), 학기 형식 CHECK |
| `enrollment` | 확정 수강 | (`student_id`, `section_id`) | `student_id` → student, (`section_id`, `course_id`, `semester`) → section | UNIQUE(student_id, course_id, semester), `CHECK (enroll_type IN ('DIRECT','PROMOTED'))` |
| `waitlist` | 분반별 대기열 | `waitlist_id`(IDENTITY, 신청 순서) | `student_id` → student, `section_id` → section | UNIQUE(student_id, section_id) |
| `enrollment_log` | 처리 이력 | `log_id` | `student_id` → student, `section_id` → section | `CHECK (action IN (7종))`, `created_at` NOT NULL |

- 정규화 수준: 3NF를 기준으로 설계한 뒤, 아래 두 곳만 의도적으로 반정규화했다. 나머지는 비키 속성이 기본키에만 함수적으로 종속한다.
- 반정규화 ① `section.enrolled_count`: `COUNT(enrollment)`로 구할 수 있지만, 정원 판정과 잠금 대상을 분반 행 하나로 모으고 `CHECK`로 정원 초과를 DB가 직접 거부하게 하려고 저장한다. 위험(실제 행 수와 불일치)은 모든 변경을 같은 트랜잭션에서 함께 갱신하고 점검 질의(QRY-23)로 검증하는 방식으로 관리한다.
- 반정규화 ② `enrollment.course_id`, `semester`: `section_id`로 알 수 있는 값이지만 "같은 학기 같은 과목 다른 분반 중복 금지"를 UNIQUE 제약으로 걸기 위해 둔다. 복합 FK `(section_id, course_id, semester) → section`으로 분반 정보와 어긋날 수 없게 하며, 이를 위해 `section`에 UNIQUE(section_id, course_id, semester)를 둔다.
- 로그인 정보: 학생 비밀번호 해시는 학생과 1:1이라 `student`의 컬럼으로 두었다. 관리자는 학과·수강과 관계없는 별도 주체라 독립 테이블 `admin_account`로 분리했다. 로그인 토큰은 DB에 저장하지 않고 서버 메모리에 만료 시각과 함께 보관한다.
- 대기순번은 저장하지 않는다. `waitlist_id` 순서로 조회 시 `ROW_NUMBER()`로 계산하므로(QRY-16) 승급·대기 취소 때 다른 대기자의 순번을 고칠 필요가 없고, 순번 중복·누락이 원천적으로 생기지 않는다.

### 4.3 데이터 사전과 함수 종속

모든 테이블의 컬럼 의미, 자료형, 키, NULL 허용 여부(N = NOT NULL), 기본값입니다. `sql/schema.sql`과 같습니다.

**`department`** — 학과  
함수 종속: dept_id → dept_name, dept_name → dept_id (후보키 2개)

| 컬럼 | 의미 | 자료형 | 키 | NULL | 기본값 | 제약조건 |
|---|---|---|---|---|---|---|
| `dept_id` | 학과 번호 | INTEGER | PK | N | IDENTITY | - |
| `dept_name` | 학과 이름 | VARCHAR(50) | UK | N | - | - |

**`student`** — 학생  
함수 종속: student_id → name, dept_id, max_credits, password_hash

| 컬럼 | 의미 | 자료형 | 키 | NULL | 기본값 | 제약조건 |
|---|---|---|---|---|---|---|
| `student_id` | 학번, 학생 로그인 아이디 | BIGINT | PK | N | - | - |
| `name` | 이름 | VARCHAR(30) | - | N | - | - |
| `dept_id` | 소속 학과 | INTEGER | FK → department | N | - | - |
| `max_credits` | 학기당 최대 수강 학점 | SMALLINT | - | N | 18 | CHECK 1~24 |
| `password_hash` | 로그인 비밀번호의 BCrypt 해시 | VARCHAR(100) | - | N | - | 평문 저장 안 함 |

**`admin_account`** — 관리자 계정  
함수 종속: admin_id → login_id, name, password_hash, login_id → admin_id (후보키 2개)

| 컬럼 | 의미 | 자료형 | 키 | NULL | 기본값 | 제약조건 |
|---|---|---|---|---|---|---|
| `admin_id` | 관리자 번호 | INTEGER | PK | N | IDENTITY | - |
| `login_id` | 관리자 로그인 아이디 | VARCHAR(30) | UK | N | - | - |
| `name` | 이름 | VARCHAR(30) | - | N | - | - |
| `password_hash` | 로그인 비밀번호의 BCrypt 해시 | VARCHAR(100) | - | N | - | 평문 저장 안 함 |

**`course`** — 과목  
함수 종속: course_id → course_code, title, credits, dept_id, course_code → course_id (후보키 2개)

| 컬럼 | 의미 | 자료형 | 키 | NULL | 기본값 | 제약조건 |
|---|---|---|---|---|---|---|
| `course_id` | 과목 번호 | INTEGER | PK | N | IDENTITY | - |
| `course_code` | 학수번호 | VARCHAR(10) | UK | N | - | - |
| `title` | 과목명 | VARCHAR(100) | - | N | - | - |
| `credits` | 학점 | SMALLINT | - | N | - | CHECK 1~4 |
| `dept_id` | 개설 학과 | INTEGER | FK → department | N | - | - |

**`section`** — 분반  
함수 종속: section_id → course_id, semester, section_no, professor, capacity, enrolled_count, (course_id, semester, section_no) → section_id (후보키 2개)

| 컬럼 | 의미 | 자료형 | 키 | NULL | 기본값 | 제약조건 |
|---|---|---|---|---|---|---|
| `section_id` | 분반 번호 | INTEGER | PK | N | IDENTITY | UK(section_id, course_id, semester): 복합 FK 참조 대상 |
| `course_id` | 과목 | INTEGER | FK → course | N | - | UK(course_id, semester, section_no) |
| `semester` | 학기 (예: 2026-1) | CHAR(6) | - | N | - | CHECK 형식 YYYY-1/2 |
| `section_no` | 분반 번호(과목 안에서 1, 2, …) | SMALLINT | - | N | - | CHECK > 0 |
| `professor` | 담당 교수 | VARCHAR(30) | - | N | - | - |
| `capacity` | 정원 | SMALLINT | - | N | - | CHECK > 0 |
| `enrolled_count` | 현재 확정 인원 (반정규화) | SMALLINT | - | N | 0 | CHECK 0 ~ capacity (ck_section_count) |

**`enrollment`** — 확정 수강  
함수 종속: (student_id, section_id) → course_id, semester, enroll_type, enrolled_at, (student_id, course_id, semester) → section_id (후보키 2개). section_id → course_id, semester는 반정규화로 둔 종속이며 복합 FK가 section과 항상 같은 값임을 보장

| 컬럼 | 의미 | 자료형 | 키 | NULL | 기본값 | 제약조건 |
|---|---|---|---|---|---|---|
| `student_id` | 수강 학생 | BIGINT | PK, FK → student | N | - | - |
| `section_id` | 수강 분반 | INTEGER | PK, FK → section | N | - | 복합 FK (section_id, course_id, semester) → section |
| `course_id` | 과목 (반정규화) | INTEGER | FK(복합) | N | - | UK(student_id, course_id, semester) |
| `semester` | 학기 (반정규화) | CHAR(6) | FK(복합) | N | - | - |
| `enroll_type` | 확정 방식: 직접 신청 / 대기 승급 | VARCHAR(8) | - | N | 'DIRECT' | CHECK IN ('DIRECT','PROMOTED') |
| `enrolled_at` | 확정 시각 | TIMESTAMPTZ | - | N | now() | - |

**`waitlist`** — 대기열  
함수 종속: waitlist_id → student_id, section_id, requested_at, (student_id, section_id) → waitlist_id (후보키 2개)

| 컬럼 | 의미 | 자료형 | 키 | NULL | 기본값 | 제약조건 |
|---|---|---|---|---|---|---|
| `waitlist_id` | 대기 번호 = 신청 순서 | BIGINT | PK | N | IDENTITY | - |
| `student_id` | 대기 학생 | BIGINT | FK → student | N | - | UK(student_id, section_id) |
| `section_id` | 대기 분반 | INTEGER | FK → section | N | - | - |
| `requested_at` | 대기 신청 시각 | TIMESTAMPTZ | - | N | now() | - |

**`enrollment_log`** — 처리 이력  
함수 종속: log_id → student_id, section_id, action, detail, created_at

| 컬럼 | 의미 | 자료형 | 키 | NULL | 기본값 | 제약조건 |
|---|---|---|---|---|---|---|
| `log_id` | 이력 번호 | BIGINT | PK | N | IDENTITY | - |
| `student_id` | 처리 대상 학생 | BIGINT | FK → student | N | - | - |
| `section_id` | 처리 대상 분반 | INTEGER | FK → section | N | - | - |
| `action` | 처리 유형 | VARCHAR(12) | - | N | - | CHECK IN (ENROLL, WAITLIST, CANCEL, WAIT_CANCEL, PROMOTE, PROMOTE_SKIP, CHANGE) |
| `detail` | 부가 설명 (예: 승급 제외 사유) | VARCHAR(200) | - | Y | - | - |
| `created_at` | 처리 시각 | TIMESTAMPTZ | - | N | now() | - |

3NF 근거: 각 테이블의 모든 비키 속성이 후보키 전체에만 종속하고(부분 종속 없음), 비키 속성끼리의 종속(이행 종속)이 없습니다. 예를 들어 학과 이름은 `student`에 두지 않고 `dept_id`로 `department`를 참조하며, 과목명·학점은 `section`이 아니라 `course`에 둡니다. 예외는 4.2에서 설명한 반정규화 두 곳(`section.enrolled_count`, `enrollment.course_id·semester`)이며, 각각 CHECK·점검 질의와 복합 FK로 불일치 위험을 막습니다.

### 4.4 트랜잭션·동시성 처리

| 작업 | 트랜잭션 범위 (포함되는 질의 ID) | 격리 수준 · 잠금 방식 | 사용 이유 |
|---|---|---|---|
| 수강신청 (FUNC-02) | QRY-03 ~ QRY-09, QRY-10 | SERIALIZABLE + 분반 행 `FOR UPDATE` + 조건부 UPDATE | 마지막 자리 동시 신청에서 정원 초과 방지(SC-02), 같은 학생 동시 신청의 학점 write skew 방지(SC-04) |
| 수강 취소·자동 승급 (FUNC-03, FUNC-04) | QRY-03, QRY-11, QRY-14, QRY-25, QRY-12, QRY-04, QRY-05, QRY-13, QRY-07, QRY-08, QRY-10 | SERIALIZABLE + 분반 행 잠금 → 대기 1순위 행 `FOR UPDATE` | 취소·승급·이력의 원자성(SC-03), 동시 취소 시 같은 대기자 중복 승급 방지, 승급 대상의 학점 확인과 그 학생의 동시 신청 간 write skew 방지 |
| 분반 변경 (FUNC-07) | QRY-17, QRY-06, QRY-11, QRY-14, QRY-07, QRY-08, QRY-10 (+ FUNC-04) | SERIALIZABLE + 두 분반을 `section_id` 오름차순으로 잠금 | 기존 분반 취소와 새 분반 확정의 원자성, 맞교환 교착 상태 방지(SC-05) |
| 대기 취소 (FUNC-05) | QRY-13, QRY-10 | SERIALIZABLE | 대기 삭제와 이력의 원자성 |
| 정원 변경 (FUNC-10) | QRY-03, QRY-19 (+ FUNC-04 반복) | SERIALIZABLE + 분반 행 잠금 | 정원 변경과 늘어난 자리만큼의 승급을 한 번에 반영 |
| 분반 등록 (FUNC-09) | QRY-18 | 기본(READ COMMITTED), 단일 문장 | 단일 INSERT, 제약조건으로 검증 |
| 검색·현황·통계 (FUNC-01, 06, 11~13, 15) | QRY-01, 02, 15, 16, 20~24 | READ COMMITTED, 읽기 전용 | 잠금 없이 커밋된 데이터만 읽음 |
| 로그인 (FUNC-16) | QRY-26 또는 QRY-27 | READ COMMITTED, 단일 조회 | 계정 한 행만 읽음 |

- **왜 SERIALIZABLE인가**: 학점 상한은 "한 학생의 여러 `enrollment` 행 합계"에 대한 조건이라 행 잠금이나 CHECK로 막을 수 없다. 두 트랜잭션이 서로 다른 분반 행을 잠그면 충돌이 없어 READ COMMITTED·REPEATABLE READ에서는 둘 다 커밋된다(write skew). SERIALIZABLE(SSI)은 읽은 범위와 쓴 행 사이의 의존성 순환을 감지해 한쪽을 40001로 실패시킨다. 시연에서는 같은 요청을 READ COMMITTED와 SERIALIZABLE로 각각 실행해 결과를 비교한다(TEST-06: 21학점 대 18학점). 학생 행을 `FOR UPDATE`로 잠그는 방법도 가능하지만, 모든 경로에서 잠금을 빠뜨리지 않아야 하므로 DB가 감지하는 SERIALIZABLE을 택했다.
- **왜 SERIALIZABLE에서도 `FOR UPDATE`를 쓰는가**: 같은 분반에 몰리는 요청을 잠금 대기열로 줄 세워 불필요한 작업을 줄이고, 잠금 순서 규칙(section → waitlist, section_id 오름차순)을 코드로 명확히 하기 위해서다. 격리 수준 설정이 실수로 바뀌어도 조건부 UPDATE와 CHECK가 정원 초과를 막는다.
- **재시도 정책 (FUNC-08)**: SQLSTATE 40001(직렬화 실패), 40P01(교착 상태)만 재시도한다. 커밋 시점에 발생한 40001도 포함해 트랜잭션 전체를 처음부터 다시 실행하며, 최대 3회, 10~50ms × 시도 횟수의 무작위 대기 후 재실행한다. 업무 예외(중복, 학점 초과, 마감)는 재시도하지 않는다.
- **교착 상태 처리**: 여러 행을 잠글 때는 항상 `section`(id 오름차순) → `waitlist` 순서로 잠근다. 그래도 발생하면 PostgreSQL의 교착 상태 감지(`deadlock_timeout` 1s)가 한쪽을 중단시키고 재시도한다.
- **실패 시 롤백**: 예외가 발생하면 Spring이 트랜잭션을 ROLLBACK한다. 처리 이력(FUNC-14)도 같은 트랜잭션(`Propagation.MANDATORY`)이라 롤백된 작업의 이력은 남지 않는다. 연결이 끊기거나 프로세스가 종료되면 PostgreSQL이 커밋되지 않은 트랜잭션을 자동으로 되돌린다.

### 4.5 인덱스

| 인덱스 | 테이블(컬럼) | 사용하는 질의 ID | 이유 |
|---|---|---|---|
| `idx_waitlist_section_order` | `waitlist(section_id, waitlist_id)` | QRY-01, QRY-06, QRY-12, QRY-16, QRY-20, QRY-22 | 승급 시 분반의 대기 1순위를 정렬 없이 첫 행만 읽고, 분반별 대기 인원·순번 계산을 빠르게 함 |
| `idx_enrollment_section` | `enrollment(section_id)` | QRY-23 | PK가 (student_id, section_id)라 분반 기준 조회에는 쓰이지 않음. 분반별 수강생 집계·점검용 |
| `idx_section_semester_course` | `section(semester, course_id)` | QRY-01, QRY-02, QRY-20, QRY-22 | 학기 조건 검색과 통계에서 분반 범위를 좁힘 |
| `idx_course_dept` | `course(dept_id)` | QRY-01, QRY-02 | 학과 조건 검색 |
| `idx_log_created_action` | `enrollment_log(created_at, action)` | QRY-21 | 기간 범위 조건 + 처리 유형 집계를 인덱스만으로 처리(Index Only Scan). 인덱스 전후 EXPLAIN ANALYZE 비교 대상 |

UNIQUE 제약이 만드는 인덱스(`uq_enroll_course`, `uq_wait_student_section`, `uq_section_no`)는 중복 확인 질의 QRY-04에서 그대로 사용한다.
이력을 56만 건으로 늘려 QRY-21을 측정한 결과(TEST-15, `sql/explain.sql`), 인덱스가 있을 때 Bitmap Index Scan으로 약 7.3ms, 인덱스를 지웠을 때 Seq Scan으로 약 28.5ms였다(실습 서버). 플래너는 데이터 분포와 통계에 따라 다른 계획을 고를 수 있어, 실행할 때마다 실제 계획과 시간을 그대로 기록한다.

### 4.6 실행 환경과 초기화 절차

- PostgreSQL 16 (실습 서버), Java 17, Spring Boot 3.3, 빌드 도구 Gradle(`./gradlew`)
- 스키마·초기 데이터: `./scripts/reset-db.sh` (`sql/schema.sql` + `sql/seed.sql`. 학생 3,000, 관리자 1, 분반 601, 수강 약 13,000, 대기 약 400, 이력 60,000건. 시연 분반 601은 28/30). 실패하면 오류로 멈춘다
- 접속 정보: 환경변수 `DB_URL=jdbc:postgresql://<호스트>:<포트>/<DB 이름>`, `DB_USER`, `DB_PASSWORD` (소스와 저장소에 비밀값을 두지 않음, `.env.example` 참고)
- 프로그램 실행: `java -jar waitclass.jar` 또는 `./gradlew bootRun`, `PORT=60517` → `http://<서버 주소>:60517`
- 토큰 유효 시간: `APP_AUTH_TOKEN_TTL_SECONDS` (기본 7200초), 만료 토큰 정리 주기: `APP_AUTH_CLEANUP_INTERVAL_MS` (기본 600000ms)
- 시연용 설정(기본값 꺼짐): `APP_DEMO_ISOLATION=READ_COMMITTED`(SC-04 비교), `APP_DEMO_UNORDERED_LOCK=true`(SC-05 비교, 재시도 끔), `APP_FAULT_PROMOTE=true`(SC-03 승급 중 오류), `APP_FAULT_DELAY_MS`(첫 시도에만 지연을 넣어 동시 요청이 겹치게 함)
- 전체 테스트: `./scripts/run-tests.sh` → TEST-01~23을 설정을 바꿔 가며 자동 실행하고 PASS/FAIL과 실제 결과를 `results/test-results.txt`에 저장
- 검증: 시연 후 `psql -f sql/check.sql`로 QRY-23, QRY-24 실행 → 둘 다 0행이어야 정상

## 5. 역할 분담

| 팀원 | 담당 |
|---|---|
| 한혜담 (2024112154) | 1인 팀으로 전 과정 담당: 요구사항 분석(REQ-01~17), ERD·스키마 설계, SQL 작성(QRY-01~28), 응용 프로그램 구현(FEAT-01~12, FUNC-01~20), 동시성·롤백·권한 테스트(TEST-01~23), 문서 작성 |

## 6. 기타 메모

- 범위에서 제외: 회원가입·비밀번호 찾기·계정 잠금, 성적, 출석, 시간표 충돌 검사, 선수과목, 결제. 시간표 충돌 검사는 여유가 있으면 확장 기능으로 추가한다(`tstzrange` + `EXCLUDE USING gist`).
- 수강신청 처리 순서: 분반 잠금 → 중복 확인 → 대기자·잔여석 확인 → (즉시 확정 가능할 때만) 학점 확인 후 등록, (마감이거나 대기자가 있으면) 학점 확인 없이 대기 등록.
- 대기 등록 시점에는 학점 상한을 검사하지 않는다. 대기 중에 다른 과목을 신청할 수 있으므로 승급 시점에 검사하고, 자격이 없으면 대기에서 제외(PROMOTE_SKIP)한 뒤 다음 순위를 승급한다.
- 분반 변경은 대상 분반에 즉시 자리가 있을 때만 가능하다. 대상 분반이 마감이거나 대기자가 있으면 변경하지 않고 원래 분반을 유지한다(대기열 새치기 방지).
- 문서의 질의(QRY-01~28)와 시나리오(SC-01~SC-08)는 실습 서버(PostgreSQL 16.14)에서 `scripts/run-tests.sh`로 실행해 TEST-01~23이 모두 통과했다. 각 테스트의 실제 결과는 명세서 Test 시트에 적었다.
- v1 대비 변경: 로그인·역할별 접근 제어 추가(REQ-17, `admin_account` 테이블, `student.password_hash` 컬럼, QRY-26·27, FUNC-16~20, TEST-18~23. 권한은 컨트롤러 단위로 검사하고, 다른 학생 정보가 담긴 분반 상세는 관리자 전용 QRY-28로 분리), 데이터 사전과 함수 종속(4.3) 추가, 자동 승급 전 빈자리 확인(QRY-25), 실습 서버 기준 실행 환경(Java 17, 포트 60517)으로 수정.
