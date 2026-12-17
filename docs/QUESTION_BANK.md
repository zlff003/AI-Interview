# 岗位题库与专项练习

[返回文档索引](README.md) · [返回项目首页](../README.md)

以下命令均从仓库根目录执行。

## 功能说明

- PostgreSQL/JPA 题库，岗位关联与知识点关联均支持一题多用；关联表有组合唯一约束与反向查询索引。
- 仅公开 PUBLISHED 题目。岗位、知识点、难度组合查询使用 EXISTS，避免多标签造成重复及总数错误；父知识点包含直属子节点，分页固定按 ID 倒序，最多 100 条。
- 3～20 题随机组卷，数据库查询统一复用列表过滤条件；不读取详情缓存，题量不足返回当前可用数。
- 专项会话与参考答案/评分要点快照在一个事务内持久化，提交成功后写会话缓存。异步评估与直接生成报告共享快照评分入口，按批次传入完整评分依据，报告参考答案使用原快照。
- 旧请求省略 questionSource 仍走 AI；题库会话不进入 AI 历史去重范围。
- 前端 `/question-bank` 提供筛选、分页、解析及创建练习；跳转 `/interview?sessionId=...`，刷新恢复原会话。
- 按访问缓存公开单题详情，重复访问的热门题受益；没有另外维护热度排行榜。

## 启动与导入

确保已有 PostgreSQL、Redis 及项目其他依赖可用，使用仓库现有 `.env`。

```powershell
.\gradlew.bat :app:bootRun --args="--app.question-bank.import-file=classpath:questionbank/seed.json"
```

首次提供 Java、MySQL、Redis、Spring 四个大类、四个子知识点，共 20 道中级题，每个子知识点 5 题。初级和高级筛选已支持，首批数据未填充这两个难度。

导入参数仅在明确执行时生效。随后正常启动时不带该参数。题目通过稳定 `code` 更新，重复导入不会新增副本。编辑答案、发布与下架均修改 JSON 后重跑相同导入入口；状态分别为 DRAFT、PUBLISHED、ARCHIVED。导入整批事务回滚，不开放匿名写接口。

外部文件示例：

```powershell
.\gradlew.bat :app:bootRun --args="--app.question-bank.import-file=file:D:/data/questions.json"
```

数据结构见 [种子数据](../app/src/main/resources/questionbank/seed.json)。`topics` 的 parentCode 指向已有或同批知识点，仅支持两级；题目的 roles、topics 都是稳定标识数组。扩大岗位时配置 `app.question-bank.roles` 为现有 Skill ID，然后导入关联到该岗位的题。首版默认仅开放 java-backend。

## 接口

| 请求 | 用途 |
|---|---|
| GET /api/question-bank/roles | 已开放岗位 |
| GET /api/question-bank/topics?roleKey=java-backend | 有已发布题目的知识点及父节点，平面 parentId 树数据 |
| GET /api/question-bank/questions?roleKey=java-backend&topicId=ID&difficulty=mid&page=0&size=20 | 摘要分页与总数 |
| GET /api/question-bank/questions/ID | 已发布详情及解析 |
| POST /api/interview/sessions | 创建专项练习 |

创建请求：

```json
{
  "questionSource": "QUESTION_BANK",
  "skillId": "java-backend",
  "topicId": 2,
  "difficulty": "mid",
  "questionCount": 5
}
```

topicId 请从知识点接口读取。练习不关联简历；响应不携带评分快照。错误保持项目 HTTP 200 + Result.error 约定。

## 缓存约定

键：`questionbank:question:detail:v1:<id>`。值为详情 JSON 或字符串 `null`（已确认不存在/不可公开），与 Redis 键不存在不同。

可在 application.yml 或启动参数配置：

```yaml
app:
  question-bank:
    detail-ttl-seconds: 300
    jitter-seconds: 60
    null-ttl-seconds: 30
    roles: [java-backend]
```

正值 TTL 为 300～360 秒，空值 30 秒。编辑、发布、下架及批量导入提交后删除详情缓存；回滚不删除。读、写、删除 Redis 失败均记录包含题目 ID 的完整异常。详情读取失败时直接查数据库；删除失败依赖 TTL 收敛。

这是最终一致性：旧查询可能在失效后回填旧值，TTL 限制其驻留时间。组卷始终使用数据库发布状态。详情端点未套用现有 Redis 强依赖限流切面，以保证运行期间 Redis 故障可回源；列表仍使用 @RateLimit。整个应用冷启动仍依赖原有 Redis 基础设施，不代表全应用可离线启动。

## 验证

2026-12-17 提交前检查：题库 Mockito/H2 测试 13 项通过；本次未配置
`QUESTION_BANK_TEST_REDIS`，真实 Redis 测试跳过。前端类型检查和生产构建通过，
仍有现有 CSS 压缩和大 chunk 提示。下方 2026-12-15 联调结果为历史记录，
本次没有重新运行真实 PostgreSQL、Redis 或模型接口联调。

```powershell
.\gradlew.bat :app:test --tests '*questionbank*'
npm --prefix frontend run build
```

2026-12-15 联调结果：14 个测试全部通过（包含真实 Redis），无跳过；前端 TypeScript + Vite 构建通过。构建仍有项目现有的 CSS 压缩警告与大 chunk 提示。

自动化测试包括：幂等导入、多岗位与多标签分页、父子知识点、难度、随机抽题不重复、题量不足、下架隐藏、提交后失效、回滚保留缓存、正值/空值命中与 TTL、Redis 降级、旧 AI 请求兼容、持久化顺序及冻结评分。

真实 Redis 验证使用独立的随机负数题目 ID，只删除自身创建的键：

```powershell
$env:QUESTION_BANK_TEST_REDIS = 'redis://localhost:6379'
.\gradlew.bat :app:test --tests '*QuestionBankRedisIntegrationTest' --rerun-tasks
```

未配置该环境变量时真实 Redis 测试明确跳过；Mockito/H2 结果不能替代真实 Redis/PostgreSQL 验证。真实 PostgreSQL + Redis 接口联调已通过：20 道种子题导入，父子知识点筛选、分页、5 道不重复组卷、会话恢复、暂存、提交答案、异步 AI 评估与持久化报告。测试会话 `d087c55bcf734228` 已完成评估，5 道题的报告参考答案与原快照一致。真实详情 TTL 观测为 350851 ms，空值 TTL 观测约 29881 ms；典型组合查询 EXPLAIN 实际执行约 0.168 ms（仅 20 道题，不代表压测性能）。证据保存在 `app/build/questionbank-verification/`。浏览器交互验收、真实数据库上的改题/下架事务演示和同并发接口 P95 对比仍待完成，不得据此填写延迟提升百分比或 QPS 数据。

可复现演示：导入种子 → 打开 Redis/缓存一致性/中级 → 连续查看同一道题详情 → 抽取 5 题 → 修改该题解析并重新导入 → 新详情显示新版 → 原练习答题交卷，报告保留开练时版本。

生产规模前需在真实 PostgreSQL 上用 EXPLAIN (ANALYZE, BUFFERS) 核对组合查询；当前 ORDER BY random() 适用于首版小题库，数据增长后应按实测优化抽样。压测需在隔离环境对同一批题、相同并发和请求数分别测直接查库与预热缓存，记录数据库调用数、P95、错误率以及运行配置。
