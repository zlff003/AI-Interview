# RAG 检索质量 A/B 评测

[返回文档索引](README.md) · [返回项目首页](../README.md)

以下命令均从仓库根目录执行。

## 评测集

- 版本：`v2.0`
- 知识片段：16 条
- 人工标注 Query：60 条
- 短查询：18 条
- 上下文追问：18 条
- 长查询：24 条
- 数据文件：`app/src/test/resources/rag-retrieval-evaluation-dataset.json`

每条 Query 均标注一个或多个相关文档 ID。数据集校验测试会检查 Query 去重、分层数量、
上下文完整性以及相关文档标签是否存在。

## A/B 方案

- 基线：原始 Query，固定 `TopK=8`、`minScore=0.28`
- 优化：Query Rewrite + 原 Query 回退 + 动态 TopK/minScore
- 指标：HitRate@5、Recall@5、MRR@5、nDCG@5、候选召回率和 P50 延迟
- 实际链路：DashScope Query Rewrite/Embedding + PostgreSQL 16 + pgvector

## 本次执行状态

执行日期：2026-09-20

60 条真实 A/B 评测已全部完成，Gradle 测试结果为 `BUILD SUCCESSFUL`，2 项测试全部通过。
执行过程中发生两次会话中断，测试均从 checkpoint 继续，未重复调用已完成 Query。

| 范围 | 方案 | HitRate@5 | Recall@5 | MRR@5 | nDCG@5 | 候选召回率 | 平均候选数 | P50 延迟 |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| 全部 | 基线 | 98.3% | 98.3% | 94.2% | 95.1% | 100.0% | 8.0 | 198 ms |
| 全部 | 优化 | 100.0% | 100.0% | 96.4% | 97.1% | 100.0% | 11.1 | 32,825 ms |
| 短查询 | 基线 | 100.0% | 100.0% | 91.7% | 93.8% | 100.0% | 8.0 | 204 ms |
| 短查询 | 优化 | 100.0% | 100.0% | 96.3% | 97.2% | 100.0% | 14.9 | 34,833 ms |
| 上下文追问 | 基线 | 94.4% | 94.4% | 88.9% | 90.3% | 100.0% | 8.0 | 209 ms |
| 上下文追问 | 优化 | 100.0% | 100.0% | 91.7% | 93.8% | 100.0% | 11.6 | 21,310 ms |
| 长查询 | 基线 | 100.0% | 100.0% | 100.0% | 99.5% | 100.0% | 8.0 | 187 ms |
| 长查询 | 优化 | 100.0% | 100.0% | 100.0% | 99.5% | 100.0% | 8.0 | 39,702 ms |

总体质量变化：

- HitRate@5：提升 1.7 个百分点，`98.3% → 100.0%`
- Recall@5：提升 1.7 个百分点，`98.3% → 100.0%`
- MRR@5：提升 2.2 个百分点，`94.2% → 96.4%`
- nDCG@5：提升 2.0 个百分点，`95.1% → 97.1%`
- 上下文追问收益最明显：HitRate@5、Recall@5 均提升 5.6 个百分点
- 短查询排序改善明显：MRR@5 提升 4.6 个百分点，nDCG@5 提升 3.4 个百分点
- 长查询指标基本不变，说明动态策略的主要收益集中在短查询和上下文不完整的追问

质量提升伴随明显延迟成本：优化方案 P50 延迟约为 32.8 秒，而基线约为 198 毫秒。
该延迟主要来自在线 Query Rewrite 调用。生产环境建议只对短查询、上下文追问或首次召回
不足的查询触发 Rewrite，并增加超时回退、缓存和轻量重写模型。

测试支持逐条 checkpoint：每完成基线或优化检索，立即保存排名文档 ID 和延迟；每完成一条
完整 Query，立即刷新阶段性指标报告。

- checkpoint：`app/build/reports/rag-retrieval-evaluation-checkpoint.json`
- 阶段性报告：`app/build/reports/rag-retrieval-evaluation.md`

## 运行方式

真实模型 A/B 评测默认跳过，数据集结构校验仍会运行，避免普通单元测试访问外部服务。准备 PostgreSQL + pgvector，并设置环境变量：

```powershell
$env:RAG_EVAL_ENABLED = "true"
$env:AI_BAILIAN_API_KEY = "<your-api-key>"
$env:RAG_EVAL_DB_URL = "jdbc:postgresql://localhost:5433/interview_guide"
$env:RAG_EVAL_DB_USER = "postgres"
$env:RAG_EVAL_DB_PASSWORD = "<your-password>"
.\gradlew.bat :app:test --tests "*RagRetrievalQualityEvaluationTest"
```

示例端口与 `docker-compose.dev.yml` 对齐；使用完整部署或已有数据库时，请按实际地址调整。

评测使用独立表 `rag_retrieval_eval_vectors`。启动时先清理同一评测知识库 ID 的残留向量，
结束时再按照本次随机生成的文档 ID 清理测试数据。

## 项目亮点表述

> 基于 pgvector 构建 RAG 知识库，设计 Query Rewrite 与按 Query 长度自适应的
> TopK/minScore 检索策略。在 60 条覆盖短查询、上下文追问和长查询的人工标注评测集上，
> 相较固定参数基线，HitRate@5/Recall@5 从 98.3% 提升至 100%，MRR@5 从 94.2%
> 提升至 96.4%，nDCG@5 从 95.1% 提升至 97.1%；其中上下文追问 HitRate@5 提升
> 5.6 个百分点，增强了短查询和模糊追问的召回与排序质量，为 RAG 回答提供更稳定的证据上下文。
