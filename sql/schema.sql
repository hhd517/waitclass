-- WaitClass schema (PostgreSQL 16)
DROP TABLE IF EXISTS enrollment_log, waitlist, enrollment, section, course, student, admin_account, department CASCADE;

CREATE TABLE department (
    dept_id    INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    dept_name  VARCHAR(50) NOT NULL UNIQUE
);

CREATE TABLE student (
    student_id   BIGINT PRIMARY KEY,                       -- 학번
    name         VARCHAR(30) NOT NULL,
    dept_id      INTEGER NOT NULL REFERENCES department(dept_id),
    max_credits  SMALLINT NOT NULL DEFAULT 18
                 CHECK (max_credits BETWEEN 1 AND 24),
    password_hash VARCHAR(100) NOT NULL                    -- BCrypt 해시 (평문 저장 안 함)
);

CREATE TABLE admin_account (
    admin_id      INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    login_id      VARCHAR(30) NOT NULL UNIQUE,
    name          VARCHAR(30) NOT NULL,
    password_hash VARCHAR(100) NOT NULL
);

CREATE TABLE course (
    course_id    INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    course_code  VARCHAR(10) NOT NULL UNIQUE,
    title        VARCHAR(100) NOT NULL,
    credits      SMALLINT NOT NULL CHECK (credits BETWEEN 1 AND 4),
    dept_id      INTEGER NOT NULL REFERENCES department(dept_id)
);

CREATE TABLE section (
    section_id      INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    course_id       INTEGER NOT NULL REFERENCES course(course_id),
    semester        CHAR(6) NOT NULL CHECK (semester ~ '^[0-9]{4}-[12]$'),
    section_no      SMALLINT NOT NULL CHECK (section_no > 0),
    professor       VARCHAR(30) NOT NULL,
    capacity        SMALLINT NOT NULL CHECK (capacity > 0),
    enrolled_count  SMALLINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_section_count CHECK (enrolled_count BETWEEN 0 AND capacity),
    CONSTRAINT uq_section_no UNIQUE (course_id, semester, section_no),
    CONSTRAINT uq_section_course UNIQUE (section_id, course_id, semester)  -- 복합 FK 대상
);

CREATE TABLE enrollment (
    student_id   BIGINT  NOT NULL REFERENCES student(student_id),
    section_id   INTEGER NOT NULL,
    course_id    INTEGER NOT NULL,
    semester     CHAR(6) NOT NULL,
    enroll_type  VARCHAR(8) NOT NULL DEFAULT 'DIRECT'
                 CHECK (enroll_type IN ('DIRECT', 'PROMOTED')),
    enrolled_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (student_id, section_id),
    CONSTRAINT uq_enroll_course UNIQUE (student_id, course_id, semester),
    CONSTRAINT fk_enroll_section FOREIGN KEY (section_id, course_id, semester)
        REFERENCES section (section_id, course_id, semester)
);

CREATE TABLE waitlist (
    waitlist_id   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,  -- 신청 순서
    student_id    BIGINT  NOT NULL REFERENCES student(student_id),
    section_id    INTEGER NOT NULL REFERENCES section(section_id),
    requested_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_wait_student_section UNIQUE (student_id, section_id)
);

CREATE TABLE enrollment_log (
    log_id      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    student_id  BIGINT  NOT NULL REFERENCES student(student_id),
    section_id  INTEGER NOT NULL REFERENCES section(section_id),
    action      VARCHAR(12) NOT NULL
                CHECK (action IN ('ENROLL','WAITLIST','CANCEL','WAIT_CANCEL',
                                  'PROMOTE','PROMOTE_SKIP','CHANGE')),
    detail      VARCHAR(200),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 인덱스 (PK·UNIQUE 외)
CREATE INDEX idx_waitlist_section_order ON waitlist (section_id, waitlist_id);
CREATE INDEX idx_enrollment_section     ON enrollment (section_id);
CREATE INDEX idx_section_semester_course ON section (semester, course_id);
CREATE INDEX idx_course_dept            ON course (dept_id);
CREATE INDEX idx_log_created_action     ON enrollment_log (created_at, action);
