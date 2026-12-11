CREATE TABLE IF NOT EXISTS course_document (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    course_code VARCHAR(32) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_hash VARCHAR(64) NOT NULL,
    total_pages INT NOT NULL,
    chunk_count INT NOT NULL,
    created_at DATETIME NOT NULL,
    UNIQUE KEY uk_course_file (course_code, file_name)
);

CREATE TABLE IF NOT EXISTS knowledge_chunk (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    doc_id BIGINT NOT NULL,
    course_code VARCHAR(32) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    page_no INT NOT NULL,
    chunk_index INT NOT NULL,
    content TEXT NOT NULL,
    embedding_json LONGTEXT NULL,
    INDEX idx_chunk_course (course_code),
    INDEX idx_chunk_doc (doc_id)
);

CREATE TABLE IF NOT EXISTS quiz_problem (
    problem_id VARCHAR(36) PRIMARY KEY,
    session_id VARCHAR(64) NOT NULL,
    course_code VARCHAR(32) NOT NULL,
    question_type VARCHAR(16) NOT NULL DEFAULT 'MCQ',
    topic VARCHAR(255) NULL,
    question_text TEXT NOT NULL,
    reference_answer TEXT NOT NULL,
    rubric_json TEXT NULL,
    reference_citation VARCHAR(255) NULL,
    answer_times INT NOT NULL DEFAULT 0,
    last_correct TINYINT(1) NULL,
    last_score INT NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    INDEX idx_quiz_session_course (session_id, course_code)
);

CREATE TABLE IF NOT EXISTS chat_audit_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trace_id VARCHAR(36) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    course_code VARCHAR(32) NULL,
    route_type VARCHAR(32) NOT NULL,
    cache_hit TINYINT(1) NOT NULL DEFAULT 0,
    latency_ms INT NOT NULL,
    prompt_tokens INT NULL,
    completion_tokens INT NULL,
    status_code INT NOT NULL,
    created_at DATETIME NOT NULL,
    INDEX idx_audit_session (session_id),
    INDEX idx_audit_created (created_at)
);
