# 限流压测

[返回文档索引](README.md) · [返回项目首页](../README.md)

## wrk 创建专项练习

脚本位于 [scripts/load-test/post.lua](../scripts/load-test/post.lua)，请求现有的
`POST /api/interview/sessions` 接口。使用题库模式创建练习，不调用 AI 出题；
成功请求会写入会话数据，因此请使用隔离的测试环境与已导入的种子题库。

先从 `/api/question-bank/topics?roleKey=java-backend` 获取知识点 ID，确认该范围
至少有 3 道中级题。以下示例以 ID 为 2 演示，需替换为实际 ID。

从仓库根目录在安装了 wrk 的环境中执行：

```bash
wrk -t2 -c10 -d10s --latency -s scripts/load-test/post.lua \
  http://localhost:8080/api/interview/sessions -- 2
```

脚本统计各线程的成功响应、限流响应和其他错误，并使用实际测试时长计算请求速率。
接口使用 HTTP 200 + 业务错误码，不能仅根据 HTTP 状态判断成功。
网络错误和超时需要结合 wrk 自身输出判断；未收到响应的请求不计入业务响应分类。

当前创建接口声明 GLOBAL 与 IP 各 5 次/秒的规则。通过量还受请求耗时、窗口边界、
其他流量及多维度扣减顺序影响，不使用“测试秒数 × 5”作为必然通过数。

## 真实 Redis 集成测试

从仓库根目录在 PowerShell 执行：

```powershell
$env:RATE_LIMIT_TEST_REDIS = 'redis://localhost:6379'
.\gradlew.bat :app:test --tests '*RateLimitIntegrationTest'
```

测试使用 Redis 数据库 1，并清理 `ratelimit:test*` 前缀，仅适用于专用测试实例。
未设置该环境变量时跳过，普通构建无需依赖本机 Redis。
题目详情缓存的真实 Redis 测试使用 `QUESTION_BANK_TEST_REDIS`，见
[题库验证说明](QUESTION_BANK.md#验证)。
