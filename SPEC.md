# Course AI Agent — 系统架构与工程规范（SPEC.md）

> **Vibe-Coding 第一原则（Spec-Driven Development）**：在写第一行代码之前，先锁定系统边界、数据模型、接口契约与验收标准。后续所有 AI 辅助编码必须严格遵守本 Spec，严禁随意破坏契约。

---

## 1. 项目定位与目标

将原 Make.com 低代码课程助教原型重构为 **生产级 Java + AI 混合检索智能体后端系统**，服务于香港城市大学 **SYE5006（Operations & Supply Chain Management）** 与 **SYE6601（Introduction to AI）** 两门期末考试课程的真实 24 份英文 PDF 课件。

### 解决原 Make.com 原型的 4 个核心工程缺陷
1. **伪 RAG → 真 Hybrid RAG**：从“全文硬塞上下文”升级为 **PDF 按页解析 → 滑窗分块（Chunk + Overlap）→ 中英跨语言 Query Expansion → BM25 + 向量双路检索 + RRF 融合 → 带 `[课件名 · 页码]` 引用溯源**。
2. **主键并发冲突 → 确定性全局唯一 ID**：废弃秒级时间戳 `problem_id`，改为 **UUID / 雪花算法**。
3. **LLM 判选择题 → 分级判题引擎（确定性逻辑与大模型解耦）**：支持 **四选一单选题（`MCQ`）** 与 **自由文本简答/计算题（`SHORT_ANSWER`）** 双题型。`MCQ` 的对错判定、所有题型的作答次数累加与错题状态流转由 **Java + 数据库事务确定性执行**；`SHORT_ANSWER` 采用 **Rubric-Based LLM-as-a-Judge（基于预设评分要点的低温度结构化判分）**，逐条输出命中点、遗漏点与 0–100 得分，彻底杜绝无依据瞎打分。
4. **单机弱状态 → 企业级高可用工程化**：落地 **MySQL + MyBatis** 持久化、**Redis 缓存 / 多轮会话记忆 / 滑动窗口限流**（支持本地 Caffeine 无缝降级）、**SSE 流式输出**、**JSON Schema 容错重试** 与 **自动化 Eval 评测集**。

---

## 2. 技术栈选型

| 层级 | 技术选型 | 选型理由 |
| :--- | :--- | :--- |
| 运行环境 | Java 17 + Spring Boot 3.2.x + Maven 3.6.3 | 匹配主攻 Java 后端栈，零环境切换成本 |
| 持久层 | MyBatis + MySQL 8（云服务器） / H2（本地 dev 零配置） | 与简历技能栈一致，支持本地开发与云端无缝切换 |
| 缓存与限流 | Redis（Spring Data Redis + Lua 限流） / Caffeine（本地降级） | 真实落地缓存、会话记忆、防刷限流三大高频考点 |
| PDF 解析 | Apache PDFBox 3.x | 逐页提取 24 份课程 PDF 文本并精确记录页码 |
| 检索层（RAG） | 自研 Java BM25 + 向量余弦检索（支持 Embedding API / 本地降级）+ RRF 融合 | 无需重型向量库运维，算法透明、面试可手写原理 |
| 大模型调用 | DeepSeek Chat API（OpenAI 兼容协议，Spring `RestClient` / `WebClient`） | 支持同步 JSON 结构化输出 + SSE 流式输出 |
| 前端演示 | 单页 HTML + Vue 3 CDN（内置于 `static/index.html`） | 无需 Node 打包，打开浏览器即可刷题与演示 |
| 测试与评测 | JUnit 5 + Mockito + 自动化 Eval Runner | 量化输出准确率、Recall@5、P95 延迟与缓存加速比 |

---

## 3. 核心业务流程与 4 路状态机

```text
HTTP Request { sessionId, courseCode, message, problemId, quizType }
   │
   ▼ [Stage 1: 前置防呆与限流（零 Token 消耗）]
   ├── 限流检查（Redis 滑动窗口 / 本地降级）→ 超限返回 HTTP 429
   ├── 长度校验（1 <= message.length <= 1200）→ 非法返回 HTTP 400
   └── 确定性快捷路由（Fast-Path）：若 problemId 非空 → 直接进入 Submit 分支（省一次 LLM 意图分类调用！选择题校验 A–D，简答题直接接收自由文本）
   │
   ▼ [Stage 2: 缓存命中检查（仅问答类）]
   └── 查 Redis 热点问答缓存（key = courseCode + normalizedQuery）→ 命中直接返回
   │
   ▼ [Stage 3: DeepSeek 低温度意图分类（temperature = 0.1，严格 JSON）]
   ├── 失败重试机制（最多 2 次，含 Markdown 代码块清洗与异常降级）
   └── 路由分发：
       ├── [answer]    → Query Expansion → Hybrid RAG (BM25 + Vector + RRF) → 带页码引用问答（支持 SSE 流式）→ 写缓存
       ├── [quiz]      → Hybrid RAG 召回考点 → 按 quizType（MCQ / SHORT_ANSWER）生成题目、参考答案与评分要点（JSON）→ UUID 生成 problemId → MySQL 落库 → 返回题干（不返回答案）
       ├── [submit]    → MySQL 查题（不存在返回 HTTP 400）→ 分级判题：
       │                  • MCQ：Java 代码确定性判对错 + 事务更新状态 + DeepSeek 生成个性化解析
       │                  • SHORT_ANSWER：DeepSeek(temp=0.1) 对照 reference_answer + rubric_json 结构化打分（0-100 + 命中/遗漏要点）+ 事务更新状态
       └── [unrelated] → 返回 HTTP 400 及礼貌拒答原因
```

> **架构亮点（面试必讲）**：① 相比原 Make.com 把答题提交也送去 LLM 做意图分类，本系统在 Stage 1 引入**确定性前置快路径（Fast-Path）**，凡携带 `problemId` 的提交请求直接绕过意图分类模型（节省 ~600–1200ms 延迟与 Token）；② 引入 **分级判题引擎**，确定性规则用代码锁死，开放式简答/计算题用 Rubric 结构化评估约束 LLM 输出。

---

## 4. 数据库表结构设计（MySQL 8 / H2 兼容）

### 4.1 `course_document`（课件元信息表）
| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `course_code` | VARCHAR(32) NOT NULL | 课程代码（`SYE5006` / `SYE6601`） |
| `file_name` | VARCHAR(255) NOT NULL | 课件文件名（如 `SYE_5006_Lec_6.pdf`） |
| `file_hash` | VARCHAR(64) NOT NULL | SHA-256，用于增量解析防重复入库（幂等） |
| `total_pages` | INT NOT NULL | PDF 总页数 |
| `chunk_count` | INT NOT NULL | 切分后的 Chunk 数量 |
| `created_at` | DATETIME NOT NULL | 入库时间 |

### 4.2 `knowledge_chunk`（知识分块表）
| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `doc_id` | BIGINT NOT NULL (INDEX) | 关联 `course_document.id` |
| `course_code` | VARCHAR(32) NOT NULL (INDEX) | 课程代码 |
| `file_name` | VARCHAR(255) NOT NULL | 冗余文件名（避免检索回表） |
| `page_no` | INT NOT NULL | 来源页码（用于 Citation 溯源） |
| `chunk_index` | INT NOT NULL | 页内/文档内分块序号 |
| `content` | TEXT NOT NULL | 分块正文（建议 400–600 字符，重叠 80 字符） |
| `embedding_json` | LONGTEXT NULL | 归一化浮点向量 JSON（可选，支持纯 BM25 降级） |

### 4.3 `quiz_problem`（自动生成题库与作答状态表）
| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `problem_id` | VARCHAR(36) PK | UUID 主键（替代原 10 位时间戳） |
| `session_id` | VARCHAR(64) NOT NULL (INDEX) | 用户/会话标识 |
| `course_code` | VARCHAR(32) NOT NULL | 所属课程 |
| `question_type` | VARCHAR(16) NOT NULL DEFAULT 'MCQ' | 题型：`MCQ`（单选）/ `SHORT_ANSWER`（简答/计算） |
| `topic` | VARCHAR(255) NULL | 出题知识点 |
| `question_text` | TEXT NOT NULL | 题干（`MCQ` 含 A/B/C/D 选项，`SHORT_ANSWER` 为开放题干） |
| `reference_answer` | TEXT NOT NULL | 标准答案（`MCQ` 存 `A`–`D`；`SHORT_ANSWER` 存标准答案与推导步骤） |
| `rubric_json` | TEXT NULL | `SHORT_ANSWER` 结构化评分要点 JSON 数组（如 `["核心定义","缓解策略"]`） |
| `reference_citation` | VARCHAR(255) NULL | 考点来源（如 `SYE_5006_Lec_6.pdf · P14`） |
| `answer_times` | INT NOT NULL DEFAULT 0 | 累计作答次数 |
| `last_correct` | TINYINT(1) NULL | 最近一次是否通过（`MCQ` 对=1 错=0；`SHORT_ANSWER` 分数≥60 为 1） |
| `last_score` | INT NULL | 最近一次得分（0–100，`MCQ` 为 100 或 0） |
| `created_at` | DATETIME NOT NULL | 创建时间 |
| `updated_at` | DATETIME NOT NULL | 更新时间 |

### 4.4 `chat_audit_log`（请求链路与性能审计表）
| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `trace_id` | VARCHAR(36) NOT NULL | 链路追踪 ID |
| `session_id` | VARCHAR(64) NOT NULL | 会话 ID |
| `course_code` | VARCHAR(32) NULL | 课程过滤条件 |
| `route_type` | VARCHAR(32) NOT NULL | `answer`/`quiz`/`submit`/`unrelated`/`fast_submit` |
| `cache_hit` | TINYINT(1) NOT NULL DEFAULT 0 | 是否命中缓存 |
| `latency_ms` | INT NOT NULL | 端到端响应耗时（毫秒） |
| `prompt_tokens` | INT NULL | 输入 Token 数 |
| `completion_tokens` | INT NULL | 输出 Token 数 |
| `status_code` | INT NOT NULL | HTTP 状态码（200/400/429/500） |
| `created_at` | DATETIME NOT NULL | 记录时间 |

---

## 5. REST API 接口契约

### 5.1 统一对话与路由入口（同步版）
- `POST /api/v1/assistant/chat`
- **Request**:
```json
{
  "sessionId": "stu-001",
  "courseCode": "SYE5006",
  "message": "给我出一道牛鞭效应的简答题",
  "problemId": "",
  "quizType": "AUTO"
}
```
> `quizType` 可选：`AUTO`（默认，由用户语句或意图自动判断，未明确指定简答/计算时默认 `MCQ`）、`MCQ`、`SHORT_ANSWER`。
- **Response (HTTP 200)**:
```json
{
  "traceId": "9f2a...",
  "route": "answer",
  "cacheHit": false,
  "latencyMs": 1420,
  "response": "牛鞭效应（Bullwhip Effect）是指...",
  "citations": [
    { "fileName": "SYE_5006_Review.pdf", "pageNo": 13, "snippet": "Bullwhip Effect: Upstream amplification..." }
  ],
  "problem": null,
  "grading": null
}
```
- **Response (Quiz 分支 HTTP 200)**: `problem` 返回 `{ "problemId": "...", "questionType": "SHORT_ANSWER", "questionText": "...", "citation": "..." }`（**严禁透出 `referenceAnswer` 与 `rubric`**）。
- **Response (Submit 分支 HTTP 200)**: `grading` 返回：
```json
{
  "problemId": "...",
  "questionType": "SHORT_ANSWER",
  "correct": true,
  "score": 85,
  "referenceAnswer": "...",
  "matchedPoints": ["指出需求波动沿上游逐级放大"],
  "missingPoints": ["未提及信息共享或持续补货机制"],
  "answerTimes": 1,
  "previousCorrect": null
}
```
> 若为 `MCQ`，`score` 为 `100` 或 `0`，`matchedPoints`/`missingPoints` 为空数组，`response` 为结合历史作答表现的解析与鼓励。
- **Error Response (HTTP 400 / 429)**:
```json
{
  "traceId": "a1b2...",
  "errorCode": "INVALID_LENGTH",
  "message": "Message must contain 1 to 1200 characters."
}
```

### 5.2 流式问答接口（SSE）
- `POST /api/v1/assistant/chat/stream`（`Accept: text/event-stream`）
- 按事件流返回：`event: meta`（traceId + citations）→ 多个 `event: delta`（逐 token 文本）→ `event: done`（latencyMs + tokenUsage）。

### 5.3 知识库管理与错题本接口
- `POST /api/v1/kb/ingest`：触发扫描并幂等解析 `course-ppt` 目录下指定课程或全部 PDF。
- `GET /api/v1/kb/stats`：查看已入库课件数、Chunk 总数、索引状态。
- `GET /api/v1/quiz/wrong-book?sessionId=stu-001&courseCode=SYE5006`：查询历史错题本，便于考前集中复习。

---

## 6. 工程目录结构

```text
D:\projects\course-ai-agent\
├── course-ppt\                    # 真实课程 PDF（已就位，不提交 Git）
├── SPEC.md                        # 本架构契约文档
├── pom.xml                        # Spring Boot 3.2 + MyBatis + PDFBox + Redis/Caffeine
├── src\main\resources\
│   ├── application.yml            # 通用配置 + 环境变量占位
│   ├── application-dev.yml        # 本地 H2 + Caffeine 零依赖启动
│   ├── application-prod.yml       # 云服务器 MySQL + Redis 生产配置
│   ├── schema.sql                 # 建表 DDL
│   └── static\index.html          # Vue 3 极简复习与刷题前端
├── src\main\java\com\courseagent\
│   ├── CourseAiAgentApplication.java
│   ├── config\                    # RestClient, Cache/Redis, AppProperties
│   ├── controller\                # AssistantController, KbController, QuizController, GlobalExceptionHandler
│   ├── domain\                    # Entity & DTO & Enum
│   ├── mapper\                    # MyBatis Mapper 接口
│   ├── rag\                       # PdfIngestService, ChunkingService, Bm25Retriever, VectorRetriever, HybridRagService
│   ├── llm\                       # DeepSeekClient, PromptTemplates, JsonRepairParser
│   ├── service\                   # AssistantOrchestratorService, QuizService, CacheService, RateLimiterService
│   └── eval\                      # EvalRunner（离线自动化评测脚本）
└── src\test\java\com\courseagent\ # JUnit 5 + Mockito 核心单测
```

---

## 7. 5 天落地验收标准（DoD）

- [ ] **Day 0（12/06）**：`SPEC.md` 锁定 + Spring Boot 骨架 `mvn test` 编译通过并能健康检查启动。
- [ ] **Day 1（12/07）**：24 份 SYE5006 / SYE6601 课件全部解析入库，Hybrid RAG 检索返回准确页码片段。
- [ ] **Day 2（12/08）**：4 路意图路由 + Fast-Path 确定性判题 + 错题状态持久化全链路跑通。
- [ ] **Day 3（12/09）**：云服务器 MySQL + Redis 接通（缓存/限流/会话记忆生效）+ SSE 流式 + 浏览器前端可用。
- [ ] **Day 4（12/10）**：Code Review 排雷 + JUnit/Mockito 单测通过 + 30–50 道真实期末考点 Eval 报告出炉。
- [ ] **Day 5（12/11）**：推送 GitHub + 用实测量化数据升级简历项目四 + 打印 12/12 招聘会终版一页简历。
