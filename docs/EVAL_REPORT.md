# Course AI Agent · 自动化评测报告（EVAL_REPORT）

> 生成时间：2026-12-08T01:04:41 | 评测语料：SYE5006（11 份 PDF）+ SYE6601（13 份 PDF），共 **24 份真实课程 PDF / 1774 个知识分块**

---

## 1. 核心量化指标汇总（可直接用于 README 与简历）

| 评测维度 | 指标项 | 实测结果 | 说明 |
| :--- | :--- | :--- | :--- |
| **Hybrid RAG 检索质量** | Recall@5（30 道真实期末考点） | **100.0%**（30 / 30） | 对比纯 BM25 基线 100.0%（30 / 30） |
| **Hybrid RAG 排序精度** | MRR@5（平均倒数排名） | **0.942** | 对比纯 BM25 基线 0.861 |
| **检索性能（纯 Java 内存快照）** | P50 / P95 检索耗时 | **3.30 ms / 5.94 ms** | 1,774 分块全量双路召回 + RRF 融合 |
| **安全防呆与限流护栏** | 4 类边界用例拦截通过率 | **4 / 4（100%）** | 空输入 400、超长 400、未知题号 400、限流 429 |
| **热点问答缓存效果** | Cache MISS vs HIT 耗时 | **254 ms → 0 ms** | 命中后跳过全部 LLM 调用，实现 0 Token 响应 |
| **Fast-Path 确定性判题** | 单选题校验准确率 | **100%（Java 确定性）** | 携带 problemId 直接跳过意图分类模型，省 1 次 LLM RTT |

---

## 2. 30 道真实期末考点逐题召回明细（SYE5006 & SYE6601）

| # | 课程 | 考点主题 | 纯 BM25 基线 | Hybrid RAG (RRF) | 命中课件与页码 | 检索耗时 |
| :---: | :--- | :--- | :---: | :---: | :--- | :---: |
| 01 | SYE5006 | Topic 1: Strategy | Hit @1 | Hit @1 | SYE_5006_Review.pdf · P6 | 6.98 ms |
| 02 | SYE5006 | Topic 1: BSC | Hit @1 | Hit @1 | SYE_5006_Lec_1.pdf · P48 | 5.56 ms |
| 03 | SYE5006 | Topic 2: Product Design | Hit @1 | Hit @1 | SYE_5006_Review.pdf · P7 | 3.57 ms |
| 04 | SYE5006 | Topic 2: Service & Queuing | Hit @1 | Hit @1 | SYE_5006_Review.pdf · P8 | 4.84 ms |
| 05 | SYE5006 | Topic 3: Capacity | Hit @1 | Hit @1 | SYE_5006_Lec_3.pdf · P8 | 3.65 ms |
| 06 | SYE5006 | Topic 3: Facility Layout | Hit @1 | Hit @1 | SYE_5006_Lec_3.pdf · P40 | 5.94 ms |
| 07 | SYE5006 | Topic 4: Project Mgmt | Hit @1 | Hit @1 | SYE_5006_Lec_4.pdf · P69 | 3.62 ms |
| 08 | SYE5006 | Topic 5: Forecasting | Hit @1 | Hit @1 | SYE_5006_Lec_5.pdf · P5 | 4.61 ms |
| 09 | SYE5006 | Topic 5: Forecast Accuracy | Hit @1 | Hit @1 | SYE_5006_Lec_5.pdf · P69 | 3.73 ms |
| 10 | SYE5006 | Topic 6: Newsvendor | Hit @3 | Hit @2 | SYE_5006_Review.pdf · P16 | 4.34 ms |
| 11 | SYE5006 | Topic 6: EOQ & Q-System | Hit @5 | Hit @4 | SYE_5006_Lec_6.pdf · P60 | 3.46 ms |
| 12 | SYE5006 | Topic 7: P-System | Hit @1 | Hit @1 | SYE_5006_Review.pdf · P17 | 3.41 ms |
| 13 | SYE5006 | Topic 7: Risk Pooling | Hit @1 | Hit @1 | SYE_5006_Lec_7.pdf · P2 | 4.86 ms |
| 14 | SYE5006 | Topic 8: S&OP | Hit @5 | Hit @1 | SYE_5006_Lec_8.pdf · P45 | 3.30 ms |
| 15 | SYE5006 | Topic 9: MRP/CRP/ERP | Hit @1 | Hit @1 | SYE_5006_Review.pdf · P21 | 2.78 ms |
| 16 | SYE5006 | Topic 10: Scheduling & TOC | Hit @1 | Hit @1 | SYE_5006_Review.pdf · P23 | 4.49 ms |
| 17 | SYE6601 | Lec 1: Linear Algebra | Hit @1 | Hit @1 | SYE6601-Lecture1.pdf · P40 | 2.19 ms |
| 18 | SYE6601 | Lec 1: Probability | Hit @1 | Hit @1 | SYE6601-Lecture1.pdf · P43 | 1.87 ms |
| 19 | SYE6601 | Lec 1: Optimization | Hit @3 | Hit @2 | SYE6601-Lecture1.pdf · P48 | 1.92 ms |
| 20 | SYE6601 | Lec 1: SGD & Variants | Hit @1 | Hit @1 | SYE6601-Lecture1.pdf · P58 | 1.45 ms |
| 21 | SYE6601 | Classical ML | Hit @4 | Hit @1 | SYE6601-Lecture2.pdf · P4 | 2.07 ms |
| 22 | SYE6601 | Classical ML / Unsupervised | Hit @1 | Hit @1 | SYE6601-Lecture3.pdf · P43 | 1.75 ms |
| 23 | SYE6601 | Deep Neural Networks | Hit @1 | Hit @1 | SYE6601-Lecture4-2.pdf · P20 | 2.11 ms |
| 24 | SYE6601 | Transformer | Hit @1 | Hit @1 | SYE6601-Lecture6.pdf · P37 | 1.71 ms |
| 25 | SYE6601 | Generative: VAE | Hit @1 | Hit @1 | SYE6601-Lecture7.pdf · P8 | 1.64 ms |
| 26 | SYE6601 | Generative: GAN | Hit @1 | Hit @1 | SYE6601-Lecture7.pdf · P20 | 3.11 ms |
| 27 | SYE6601 | Generative: Diffusion | Hit @1 | Hit @1 | SYE6601-Lecture8.pdf · P3 | 2.63 ms |
| 28 | SYE6601 | Reinforcement Learning | Hit @1 | Hit @1 | SYE6601-Lecture9.pdf · P15 | 2.54 ms |
| 29 | SYE6601 | Foundation Models | Hit @1 | Hit @1 | SYE6601-Lecture11.pdf · P47 | 2.41 ms |
| 30 | SYE6601 | Agentic AI | Hit @2 | Hit @1 | SYE6601-Lecture1.pdf · P11 | 2.11 ms |

