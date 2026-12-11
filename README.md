# Course AI Agent · 生产级 Java + Hybrid RAG 课程智能助教系统

> **Java 17 · Spring Boot 3.2 · MyBatis · MySQL 8 · Redis (Lua) · DeepSeek API · SSE Streaming**

面向真实大学课程课件（24 份 PDF / 1,774 个带页码知识分块）构建的生产级 **Java + AI 工程化智能体后端系统**。完整实现从 PDF 幂等入库、纯 Java 双路混合检索（BM25 + 向量余弦 + RRF）、Fast-Path 路由状态机、双模态出题与分级判题，到 Redis 生产三件套、SSE 流式输出与自动化 Eval 评测的端到端闭环。

---

## 1. 系统架构（Architecture）

```mermaid
flowchart TD
    U["Web UI / REST Client"] --> API["AssistantController (REST & SSE)"]
    API --> RL["Stage 1a: Rate Limiter (Redis ZSET + Lua / Local)"]
    RL --> VAL["Stage 1b: Length Validation (1-1200 chars)"]
    VAL --> FP{"Stage 1c: problemId present?"}
    FP -->|Yes · Fast-Path| SUB["QuizService Hybrid Grading"]
    FP -->|No| CACHE{"Stage 2: Redis Q&A Cache Hit?"}
    CACHE -->|Hit · 0 Token| RET["Return Immediately (<5ms)"]
    CACHE -->|Miss| CLS["Stage 3: DeepSeek Intent Classifier (temp=0.1 JSON)"]
    CLS -->|answer| EXP["Bilingual Query Expansion + Session Memory"]
    EXP --> RAG["Hybrid RAG (BM25 + Subword Vector + RRF)"]
    RAG --> QA["DeepSeek Grounded Q&A (SSE Stream + Page Citations)"]
    CLS -->|quiz| RAGQ["Hybrid RAG"] --> GEN["Dual-Mode Quiz Generator (MCQ / SHORT_ANSWER)"]
    CLS -->|unrelated| ERR["HTTP 400 Structured Rejection"]
    SUB --> MCQ["MCQ: Deterministic Java Grading + LLM Feedback"]
    SUB --> SA["SHORT_ANSWER: Rubric-Based LLM-as-a-Judge (0-100)"]
```

---

## 2. 核心工程亮点

1. **纯 Java 双路 Hybrid RAG 检索引擎（零外部向量库运维）**
   - Apache PDFBox 逐页提取并记录精确页码，支持滑窗分块（Chunk 500 / Overlap 80，带 UTF-16 数学符号代理对边界保护）与 **SHA-256 增量幂等入库**；
   - **BM25 词法召回 + Subword/Word L2 归一化向量余弦召回 + RRF（$k=60$）倒数排名融合**，配合 DeepSeek 中英双语 Query Expansion 解决中文提问检索英文学术课件难题；
   - 采用 `volatile IndexSnapshot` **不可变快照（Copy-on-Write）**，后台重建索引时不阻塞线上并发读。
2. **Fast-Path 确定性快路径 & 分级判题引擎**
   - 携带 `problemId` 的答题提交在 Stage 1 直接绕过意图分类模型（减少 1 次 LLM RTT）；
   - **确定性逻辑与大模型解耦**：单选题（`MCQ`）由 Java 代码确定性判对错、UUID 主键与数据库事务落库；自由文本简答/计算题（`SHORT_ANSWER`）采用 **Rubric-Based LLM-as-a-Judge**（`temperature=0.1`），输出 `0–100` 得分及逐条命中/遗漏要点。
3. **Redis 生产三件套 + SSE 流式输出**
   - **热点问答缓存**：带 0–15% 随机 TTL 抖动防缓存雪崩，Fail-Open 降级保主链路可用，命中即 **0 Token 毫秒级返回**；
   - **多轮会话记忆**：Redis List（`RPUSH + LTRIM + EXPIRE`）自动滚动保留最近 6 轮上下文；
   - **分布式原子限流**：Redis **ZSET + Lua 脚本**实现滑动窗口精确限流，杜绝并发超发；
   - **SSE 逐字流式输出**：基于 Java 17 `HttpClient` + 自定义有界 `ThreadPoolExecutor`（core=4, max=16, queue=64, `CallerRunsPolicy`）实时推送页码引用与 Token，显著降低首字延迟（TTFT）。
4. **2GB 公网云服务器 MySQL 生产级排障优化**
   - 将 PDFBox 解析移出数据库事务，仅在落盘阶段开启短事务，并用 MyBatis `<foreach>` **50 条/批多行批量插入**替代循环单条 INSERT（1,774 次公网 RTT 压降至 ~36 次），配合 HikariCP 保活参数与 `AtomicBoolean` 防并发重入锁，彻底消除公网断链与 InnoDB 锁等待。

---

## 3. 自动化评测实测结果（Eval Metrics）

评测脚本见 [`CourseAgentEvalSuiteTest.java`](src/test/java/com/courseagent/eval/CourseAgentEvalSuiteTest.java)，完整逐题明细见 [`docs/EVAL_REPORT.md`](docs/EVAL_REPORT.md)：

| 评测维度 | 核心指标 | 实测结果（24 PDF / 1,774 分块） | 对比基线 / 说明 |
| :--- | :--- | :---: | :--- |
| **Hybrid RAG 召回** | Recall@5（30 道真实课程考点） | **100.0%（30 / 30）** | 覆盖 SYE5006 全 10 章 + SYE6601 全 12 讲 |
| **Hybrid RAG 排序** | MRR@5（平均倒数排名） | **0.925** | 对比纯 BM25 基线 0.861（**+7.4% 相对提升**） |
| **检索性能** | P50 / P95 耗时 | **11.59 ms / 27.68 ms** | 纯 Java 内存不可变快照，并发无锁 |
| **安全护栏与限流** | 边界用例拦截率 | **100%（4 / 4）** | 空/超长 400、未知题号 400、限流 429 |
| **热点问答缓存** | Redis / Caffeine Cache HIT | **0 Token · 毫秒级返回** | 跳过全部 LLM 推理调用 |
| **Fast-Path 判题** | 单选题校验准确率 | **100%（Java 确定性）** | 跳过意图分类模型调用 |

---

## 4. 快速启动（Quick Start）

### 方式一：本地零依赖开发模式（`dev`，内置 H2 + Caffeine）
1. 准备 JDK 17、Maven 3.6+ 与 DeepSeek API Key；
2. 设置环境变量 `DEEPSEEK_API_KEY=sk-xxx`（或在 `application-dev.yml` 配置外部密钥文件路径）；
3. 启动 `CourseAiAgentApplication`，访问 **`http://localhost:8080/`** 即可使用内置流式问答、双模态刷题与错题本页面。

### 方式二：云服务器生产模式（`prod`，MySQL 8 + Redis）
详见 [`docs/CLOUD_DEPLOY.md`](docs/CLOUD_DEPLOY.md)，设置 `SPRING_PROFILES_ACTIVE=prod` 及 MySQL/Redis 环境变量即可一键切换。

### 运行单元测试与自动化 Eval 套件
```bash
mvn test
```

---

## 5. 核心接口一览

| 方法 | 路径 | 说明 |
| :--- | :--- | :--- |
| `GET` | `/api/v1/health` | 健康检查与当前运行模式（`dev` / `prod` / `redisEnabled`） |
| `POST` | `/api/v1/kb/ingest?courseCode=ALL&force=false` | 触发 PDF 幂等增量解析入库并刷新内存快照 |
| `GET` | `/api/v1/kb/stats` | 查询已入库文档数、分块统计与索引状态 |
| `GET` | `/api/v1/kb/search?query=...&courseCode=SYE5006&topK=5` | 调试 Hybrid RAG 双路召回与 RRF 融合打分 |
| `POST` | `/api/v1/assistant/chat` | 统一 4 路路由入口（同步问答、出题、Fast-Path 批改） |
| `POST` | `/api/v1/assistant/chat/stream` | SSE 逐字流式问答接口（推送 `meta`/`delta`/`done`/`error`） |
| `DELETE` | `/api/v1/assistant/session/{sessionId}` | 清空指定会话的多轮记忆 |
| `GET` | `/api/v1/quiz/wrong-book?sessionId=...&courseCode=ALL` | 查询当前会话错题本（含单选错题与简答 `< 60` 分题目） |
