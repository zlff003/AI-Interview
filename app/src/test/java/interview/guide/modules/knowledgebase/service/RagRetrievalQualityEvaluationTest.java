package interview.guide.modules.knowledgebase.service;

import io.micrometer.observation.ObservationRegistry;
import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.config.LlmProviderProperties;
import interview.guide.common.config.LlmProviderProperties.ProviderConfig;
import interview.guide.modules.knowledgebase.repository.VectorRepository;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RAG 检索质量离线评测。
 *
 * <p>这是显式启用的外部依赖测试，需要 PostgreSQL + pgvector 和 DashScope API。
 * 设置 {@code RAG_EVAL_ENABLED=true} 后，可单独运行本测试。测试使用独立向量表，
 * 并在结束时按本次生成的文档 ID 清理数据。</p>
 */
@DisplayName("RAG 检索质量 A/B 评测")
class RagRetrievalQualityEvaluationTest {

  private static final String TABLE_NAME = "rag_retrieval_eval_vectors";
  private static final long EVALUATION_KB_ID = 9_876_543_210L;
  private static final int EVALUATION_CUTOFF = 5;
  private static final int BASELINE_TOP_K = 8;
  private static final double BASELINE_MIN_SCORE = 0.28;
  private static final String DATASET_PATH = "rag-retrieval-evaluation-dataset.json";
  private static final String DEFAULT_CHECKPOINT_PATH =
      "build/reports/rag-retrieval-evaluation-checkpoint.json";
  private static final String DEFAULT_REPORT_PATH =
      "build/reports/rag-retrieval-evaluation.md";

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  @DisplayName("评测集结构、分层和相关性标签有效")
  void datasetIsValid() throws Exception {
    EvaluationDataset dataset = loadDataset();
    Set<String> documentIds = dataset.documents().stream()
        .map(FixtureDocument::id)
        .collect(Collectors.toSet());

    assertThat(dataset.version()).isEqualTo("2.0");
    assertThat(dataset.documents()).hasSize(16);
    assertThat(documentIds).hasSize(dataset.documents().size());
    assertThat(dataset.queries()).hasSize(60);
    assertThat(dataset.queries()).extracting(DatasetQuery::query).doesNotHaveDuplicates();
    assertThat(dataset.queries())
        .allSatisfy(query -> assertThat(query.relevantIds())
            .isNotEmpty()
            .allMatch(documentIds::contains));

    assertThat(countQueriesByType(dataset, QueryType.SHORT)).isEqualTo(18);
    assertThat(countQueriesByType(dataset, QueryType.CONTEXTUAL)).isEqualTo(18);
    assertThat(countQueriesByType(dataset, QueryType.LONG)).isEqualTo(24);
    assertThat(dataset.queries())
        .filteredOn(query -> query.type().equals(QueryType.CONTEXTUAL.name()))
        .allSatisfy(query -> {
          assertThat(query.userHistory()).isNotBlank();
          assertThat(query.assistantHistory()).isNotBlank();
        });
  }

  @Test
  @DisplayName("Query Rewrite 与动态召回参数相对固定参数的质量变化")
  void compareEnhancedRetrievalWithFixedBaseline() throws Exception {
    Assumptions.assumeTrue(
        Boolean.parseBoolean(environment("RAG_EVAL_ENABLED", "false")),
        "设置 RAG_EVAL_ENABLED=true 后运行真实 pgvector 评测"
    );

    EvaluationDataset dataset = loadDataset();
    EvaluationRuntime runtime = createRuntime();
    EvaluationCheckpoint checkpoint = loadCheckpoint(dataset);
    Map<String, CheckpointEntry> checkpointEntries =
        new LinkedHashMap<>(checkpoint.entries());
    List<String> storedIds = new ArrayList<>();

    try {
      clearEvaluationDocuments(runtime.jdbcTemplate());
      List<Document> documents = dataset.documents().stream()
          .map(fixture -> toDocument(fixture, storedIds))
          .toList();
      for (int start = 0; start < documents.size(); start += 10) {
        int end = Math.min(start + 10, documents.size());
        runtime.vectorStore().add(documents.subList(start, end));
      }

      List<QueryCase> cases = dataset.queries().stream()
          .map(this::toQueryCase)
          .toList();
      assertThat(cases).hasSizeGreaterThanOrEqualTo(50);
      List<QueryResult> baselineResults = new ArrayList<>();
      List<QueryResult> enhancedResults = new ArrayList<>();

      for (QueryCase queryCase : cases) {
        CheckpointEntry entry = checkpointEntries.getOrDefault(
            queryCase.query(),
            CheckpointEntry.empty()
        );

        QueryResult baseline = restoreResult(
            queryCase,
            entry.baselineRankedIds(),
            entry.baselineLatencyMs()
        );
        if (baseline == null) {
          baseline = runBaseline(runtime.vectorService(), queryCase);
          entry = entry.withBaseline(baseline);
          checkpointEntries.put(queryCase.query(), entry);
          writeCheckpoint(dataset, checkpointEntries);
        }

        QueryResult enhanced = restoreResult(
            queryCase,
            entry.enhancedRankedIds(),
            entry.enhancedLatencyMs()
        );
        if (enhanced == null) {
          enhanced = runEnhanced(runtime.queryService(), queryCase);
          entry = entry.withEnhanced(enhanced);
          checkpointEntries.put(queryCase.query(), entry);
          writeCheckpoint(dataset, checkpointEntries);
        }

        baselineResults.add(baseline);
        enhancedResults.add(enhanced);
        writeEvaluationReport(baselineResults, enhancedResults, cases.size());
      }

      EvaluationReport report = writeEvaluationReport(
          baselineResults,
          enhancedResults,
          cases.size()
      );
      System.out.println(report.markdown());
      assertThat(report.enhanced().evaluatedQueries()).isEqualTo(cases.size());
      assertThat(report.enhanced().hitRateAtFive()).isGreaterThan(0.0);
    } finally {
      if (!storedIds.isEmpty()) {
        runtime.vectorStore().delete(storedIds);
      }
    }
  }

  private EvaluationDataset loadDataset() throws Exception {
    ClassPathResource resource = new ClassPathResource(DATASET_PATH);
    String json = resource.getContentAsString(StandardCharsets.UTF_8);
    return objectMapper.readValue(json, EvaluationDataset.class);
  }

  private EvaluationCheckpoint loadCheckpoint(EvaluationDataset dataset) throws Exception {
    Path path = checkpointPath();
    String signature = evaluationSignature(dataset);
    if (!Files.exists(path)) {
      return new EvaluationCheckpoint(signature, Map.of());
    }

    EvaluationCheckpoint checkpoint = objectMapper.readValue(
        Files.readString(path, StandardCharsets.UTF_8),
        EvaluationCheckpoint.class
    );
    if (!signature.equals(checkpoint.signature())) {
      return new EvaluationCheckpoint(signature, Map.of());
    }
    return checkpoint;
  }

  private void writeCheckpoint(
      EvaluationDataset dataset,
      Map<String, CheckpointEntry> entries
  ) throws Exception {
    EvaluationCheckpoint checkpoint = new EvaluationCheckpoint(
        evaluationSignature(dataset),
        new LinkedHashMap<>(entries)
    );
    Path target = checkpointPath();
    Files.createDirectories(target.getParent());
    Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
    String json = objectMapper.writerWithDefaultPrettyPrinter()
        .writeValueAsString(checkpoint);
    Files.writeString(temporary, json, StandardCharsets.UTF_8);
    moveAtomicallyOrReplace(temporary, target);
  }

  private void moveAtomicallyOrReplace(Path source, Path target) throws Exception {
    try {
      Files.move(
          source,
          target,
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING
      );
    } catch (AtomicMoveNotSupportedException e) {
      Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  private String evaluationSignature(EvaluationDataset dataset) {
    return String.join(
        "|",
        dataset.version(),
        environment("RAG_EVAL_CHAT_MODEL", "qwen3.5-flash"),
        environment("RAG_EVAL_EMBEDDING_MODEL", "text-embedding-v3"),
        "baselineTopK=" + BASELINE_TOP_K,
        "baselineMinScore=" + BASELINE_MIN_SCORE
    );
  }

  private Path checkpointPath() {
    return Path.of(environment("RAG_EVAL_CHECKPOINT_PATH", DEFAULT_CHECKPOINT_PATH));
  }

  private QueryResult restoreResult(
      QueryCase queryCase,
      List<String> rankedIds,
      Long latencyMs
  ) {
    if (rankedIds == null || latencyMs == null) {
      return null;
    }
    return new QueryResult(queryCase, rankedIds, latencyMs);
  }

  private EvaluationReport writeEvaluationReport(
      List<QueryResult> baselineResults,
      List<QueryResult> enhancedResults,
      int totalQueries
  ) throws Exception {
    EvaluationReport report = buildReport(
        baselineResults,
        enhancedResults,
        totalQueries
    );
    Path reportPath = Path.of(environment("RAG_EVAL_REPORT_PATH", DEFAULT_REPORT_PATH));
    Files.createDirectories(reportPath.getParent());
    Files.writeString(reportPath, report.markdown(), StandardCharsets.UTF_8);
    return report;
  }

  private long countQueriesByType(EvaluationDataset dataset, QueryType type) {
    return dataset.queries().stream()
        .filter(query -> query.type().equals(type.name()))
        .count();
  }

  private QueryCase toQueryCase(DatasetQuery datasetQuery) {
    List<Message> history = List.of();
    if (datasetQuery.userHistory() != null && !datasetQuery.userHistory().isBlank()) {
      history = List.of(
          new UserMessage(datasetQuery.userHistory()),
          new AssistantMessage(datasetQuery.assistantHistory())
      );
    }
    return new QueryCase(
        datasetQuery.query(),
        history,
        Set.copyOf(datasetQuery.relevantIds()),
        QueryType.valueOf(datasetQuery.type())
    );
  }

  private EvaluationRuntime createRuntime() throws Exception {
    String apiKey = requiredEnvironment("AI_BAILIAN_API_KEY");
    String baseUrl = environment(
        "RAG_EVAL_AI_BASE_URL",
        "https://dashscope.aliyuncs.com/compatible-mode/v1"
    );

    LlmProviderProperties providerProperties = new LlmProviderProperties();
    providerProperties.setDefaultProvider("dashscope");
    providerProperties.setDefaultEmbeddingProvider("dashscope");
    providerProperties.setEmbeddingDimensions(1024);
    providerProperties.getAdvisors().setEnabled(false);

    ProviderConfig dashscope = new ProviderConfig();
    dashscope.setBaseUrl(baseUrl);
    dashscope.setApiKey(apiKey);
    dashscope.setModel(environment("RAG_EVAL_CHAT_MODEL", "qwen3.5-flash"));
    dashscope.setEmbeddingModel(
        environment("RAG_EVAL_EMBEDDING_MODEL", "text-embedding-v3")
    );
    dashscope.setEmbeddingDimensions(1024);
    dashscope.setSupportsEmbedding(true);
    dashscope.setTemperature(0.0);
    providerProperties.setProviders(Map.of("dashscope", dashscope));

    LlmProviderRegistry registry = new LlmProviderRegistry(
        providerProperties,
        DefaultToolCallingManager.builder().build(),
        ObservationRegistry.NOOP,
        null
    );
    EmbeddingModel embeddingModel = registry.getDefaultEmbeddingModel();

    DriverManagerDataSource dataSource = new DriverManagerDataSource();
    dataSource.setDriverClassName("org.postgresql.Driver");
    dataSource.setUrl(environment(
        "RAG_EVAL_DB_URL",
        "jdbc:postgresql://localhost:5432/interview_guide"
    ));
    dataSource.setUsername(environment("RAG_EVAL_DB_USER", "postgres"));
    dataSource.setPassword(environment("RAG_EVAL_DB_PASSWORD", "password"));

    JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
    PgVectorStore vectorStore = PgVectorStore.builder(jdbcTemplate, embeddingModel)
        .vectorTableName(TABLE_NAME)
        .dimensions(1024)
        .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
        .indexType(PgVectorStore.PgIndexType.HNSW)
        .initializeSchema(true)
        .build();
    vectorStore.afterPropertiesSet();

    KnowledgeBaseVectorService vectorService = new KnowledgeBaseVectorService(
        vectorStore,
        new VectorRepository(jdbcTemplate)
    );

    KnowledgeBaseQueryProperties queryProperties = new KnowledgeBaseQueryProperties();
    queryProperties.getRewrite().setEnabled(true);
    queryProperties.getSearch().setShortQueryLength(4);
    queryProperties.getSearch().setTopkShort(20);
    queryProperties.getSearch().setTopkMedium(12);
    queryProperties.getSearch().setTopkLong(8);
    queryProperties.getSearch().setMinScoreShort(0.18);
    queryProperties.getSearch().setMinScoreDefault(0.28);

    KnowledgeBaseQueryService queryService = new KnowledgeBaseQueryService(
        registry,
        vectorService,
        null,
        null,
        queryProperties,
        new DefaultResourceLoader()
    );

    return new EvaluationRuntime(jdbcTemplate, vectorStore, vectorService, queryService);
  }

  private void clearEvaluationDocuments(JdbcTemplate jdbcTemplate) {
    jdbcTemplate.update(
        "DELETE FROM " + TABLE_NAME + " WHERE metadata->>'kb_id' = ?",
        String.valueOf(EVALUATION_KB_ID)
    );
  }

  private Document toDocument(FixtureDocument fixture, List<String> storedIds) {
    String id = UUID.randomUUID().toString();
    storedIds.add(id);
    Map<String, Object> metadata = new HashMap<>();
    metadata.put("kb_id", String.valueOf(EVALUATION_KB_ID));
    metadata.put("eval_doc_id", fixture.id());
    metadata.put("topic", fixture.topic());
    return new Document(id, fixture.text(), metadata);
  }

  private QueryResult runBaseline(
      KnowledgeBaseVectorService vectorService,
      QueryCase queryCase
  ) {
    long startedAt = System.nanoTime();
    List<Document> documents = vectorService.similaritySearch(
        queryCase.query(),
        List.of(EVALUATION_KB_ID),
        BASELINE_TOP_K,
        BASELINE_MIN_SCORE
    );
    return toResult(queryCase, documents, elapsedMillis(startedAt));
  }

  private QueryResult runEnhanced(
      KnowledgeBaseQueryService queryService,
      QueryCase queryCase
  ) {
    long startedAt = System.nanoTime();
    List<Document> documents = invokeProductionRetrieval(queryService, queryCase);
    return toResult(queryCase, documents, elapsedMillis(startedAt));
  }

  /**
   * 通过反射复用生产代码中的 Query Rewrite、动态参数和回退链路，避免为评测修改业务类。
   */
  @SuppressWarnings("unchecked")
  private List<Document> invokeProductionRetrieval(
      KnowledgeBaseQueryService queryService,
      QueryCase queryCase
  ) {
    try {
      Method buildContext = KnowledgeBaseQueryService.class.getDeclaredMethod(
          "buildQueryContext",
          String.class,
          List.class
      );
      buildContext.setAccessible(true);
      Object queryContext = buildContext.invoke(
          queryService,
          queryCase.query(),
          queryCase.history()
      );

      Method retrieve = List.of(KnowledgeBaseQueryService.class.getDeclaredMethods()).stream()
          .filter(method -> method.getName().equals("retrieveRelevantDocs"))
          .findFirst()
          .orElseThrow();
      retrieve.setAccessible(true);
      return (List<Document>) retrieve.invoke(
          queryService,
          queryContext,
          List.of(EVALUATION_KB_ID)
      );
    } catch (InvocationTargetException e) {
      if (e.getCause() instanceof RuntimeException runtimeException) {
        throw runtimeException;
      }
      throw new AssertionError("生产检索链路执行失败", e.getCause());
    } catch (ReflectiveOperationException e) {
      throw new AssertionError("无法调用生产检索链路", e);
    }
  }

  private QueryResult toResult(QueryCase queryCase, List<Document> documents, long latencyMs) {
    List<String> rankedIds = documents.stream()
        .map(document -> String.valueOf(document.getMetadata().get("eval_doc_id")))
        .toList();
    return new QueryResult(queryCase, rankedIds, latencyMs);
  }

  private EvaluationReport buildReport(
      List<QueryResult> baselineResults,
      List<QueryResult> enhancedResults,
      int totalQueries
  ) {
    Metrics baseline = calculateMetrics(baselineResults);
    Metrics enhanced = calculateMetrics(enhancedResults);

    Map<QueryType, MetricsPair> byType = new LinkedHashMap<>();
    for (QueryType type : QueryType.values()) {
      List<QueryResult> baselineSubset = filterByType(baselineResults, type);
      List<QueryResult> enhancedSubset = filterByType(enhancedResults, type);
      byType.put(type, new MetricsPair(
          calculateMetrics(baselineSubset),
          calculateMetrics(enhancedSubset)
      ));
    }

    String markdown = renderMarkdown(
        baseline,
        enhanced,
        byType,
        baselineResults,
        enhancedResults,
        totalQueries
    );
    return new EvaluationReport(baseline, enhanced, markdown);
  }

  private List<QueryResult> filterByType(List<QueryResult> results, QueryType type) {
    return results.stream()
        .filter(result -> result.queryCase().type() == type)
        .toList();
  }

  private Metrics calculateMetrics(List<QueryResult> results) {
    if (results.isEmpty()) {
      return new Metrics(0, 0, 0, 0, 0, 0, 0);
    }

    double hitRate = results.stream().mapToDouble(this::hitAtFive).average().orElse(0);
    double recall = results.stream().mapToDouble(this::recallAtFive).average().orElse(0);
    double reciprocalRank = results.stream().mapToDouble(this::reciprocalRankAtFive)
        .average().orElse(0);
    double ndcg = results.stream().mapToDouble(this::ndcgAtFive).average().orElse(0);
    double candidateRecall = results.stream().mapToDouble(this::candidateRecall)
        .average().orElse(0);
    double averageCandidates = results.stream().mapToInt(result -> result.rankedIds().size())
        .average().orElse(0);
    double medianLatency = medianLatency(results);

    return new Metrics(
        results.size(),
        hitRate,
        recall,
        reciprocalRank,
        ndcg,
        candidateRecall,
        averageCandidates,
        medianLatency
    );
  }

  private double hitAtFive(QueryResult result) {
    return topIds(result).stream().anyMatch(result.queryCase().relevantIds()::contains)
        ? 1.0 : 0.0;
  }

  private double recallAtFive(QueryResult result) {
    long relevantHits = topIds(result).stream()
        .filter(result.queryCase().relevantIds()::contains)
        .distinct()
        .count();
    return (double) relevantHits / result.queryCase().relevantIds().size();
  }

  private double reciprocalRankAtFive(QueryResult result) {
    List<String> ids = topIds(result);
    for (int index = 0; index < ids.size(); index++) {
      if (result.queryCase().relevantIds().contains(ids.get(index))) {
        return 1.0 / (index + 1);
      }
    }
    return 0.0;
  }

  private double ndcgAtFive(QueryResult result) {
    List<String> ids = topIds(result);
    double dcg = 0;
    for (int index = 0; index < ids.size(); index++) {
      if (result.queryCase().relevantIds().contains(ids.get(index))) {
        dcg += 1.0 / log2(index + 2);
      }
    }

    int idealHits = Math.min(result.queryCase().relevantIds().size(), EVALUATION_CUTOFF);
    double idealDcg = 0;
    for (int index = 0; index < idealHits; index++) {
      idealDcg += 1.0 / log2(index + 2);
    }
    return idealDcg == 0 ? 0 : dcg / idealDcg;
  }

  private double candidateRecall(QueryResult result) {
    long relevantHits = result.rankedIds().stream()
        .filter(result.queryCase().relevantIds()::contains)
        .distinct()
        .count();
    return (double) relevantHits / result.queryCase().relevantIds().size();
  }

  private List<String> topIds(QueryResult result) {
    return result.rankedIds().stream().limit(EVALUATION_CUTOFF).toList();
  }

  private double medianLatency(List<QueryResult> results) {
    List<Long> latencies = results.stream()
        .map(QueryResult::latencyMs)
        .sorted(Comparator.naturalOrder())
        .toList();
    int middle = latencies.size() / 2;
    if (latencies.size() % 2 == 1) {
      return latencies.get(middle);
    }
    return (latencies.get(middle - 1) + latencies.get(middle)) / 2.0;
  }

  private String renderMarkdown(
      Metrics baseline,
      Metrics enhanced,
      Map<QueryType, MetricsPair> byType,
      List<QueryResult> baselineResults,
      List<QueryResult> enhancedResults,
      int totalQueries
  ) {
    StringBuilder report = new StringBuilder();
    report.append("# RAG 检索质量 A/B 评测\n\n");
    report.append("- 基线：原始 Query，固定 TopK=8、minScore=0.28\n");
    report.append("- 优化：Query Rewrite + 原 Query 回退 + 动态 TopK/minScore\n");
    report.append("- 评测进度：已完成 ").append(baseline.evaluatedQueries())
        .append("/").append(totalQueries)
        .append(" 条人工标注查询，检索截断 K=5\n\n");
    report.append("| 范围 | 方案 | HitRate@5 | Recall@5 | MRR@5 | nDCG@5 | ")
        .append("候选召回率 | 平均候选数 | P50 延迟 |\n");
    report.append("|---|---|---:|---:|---:|---:|---:|---:|---:|\n");
    appendMetricsRow(report, "全部", "基线", baseline);
    appendMetricsRow(report, "全部", "优化", enhanced);
    for (Map.Entry<QueryType, MetricsPair> entry : byType.entrySet()) {
      appendMetricsRow(report, entry.getKey().displayName(), "基线", entry.getValue().baseline());
      appendMetricsRow(report, entry.getKey().displayName(), "优化", entry.getValue().enhanced());
    }

    report.append("\n## 逐查询首个相关结果排名\n\n");
    report.append("| 类型 | Query | 基线排名 | 优化排名 |\n");
    report.append("|---|---|---:|---:|\n");
    for (int index = 0; index < baselineResults.size(); index++) {
      QueryResult baselineResult = baselineResults.get(index);
      QueryResult enhancedResult = enhancedResults.get(index);
      report.append("| ").append(baselineResult.queryCase().type().displayName())
          .append(" | ").append(escapeMarkdown(baselineResult.queryCase().query()))
          .append(" | ").append(firstRelevantRank(baselineResult))
          .append(" | ").append(firstRelevantRank(enhancedResult)).append(" |\n");
    }

    report.append("\n> 指标提升为：优化值 - 基线值。HitRate/Recall/MRR/nDCG 越高越好；")
        .append("延迟仅用于观察 Query Rewrite 的额外成本。\n");
    return report.toString();
  }

  private void appendMetricsRow(
      StringBuilder report,
      String scope,
      String strategy,
      Metrics metrics
  ) {
    report.append(String.format(
        Locale.ROOT,
        "| %s | %s | %.3f | %.3f | %.3f | %.3f | %.3f | %.1f | %.0f ms |%n",
        scope,
        strategy,
        metrics.hitRateAtFive(),
        metrics.recallAtFive(),
        metrics.mrrAtFive(),
        metrics.ndcgAtFive(),
        metrics.candidateRecall(),
        metrics.averageCandidates(),
        metrics.medianLatencyMs()
    ));
  }

  private String firstRelevantRank(QueryResult result) {
    for (int index = 0; index < result.rankedIds().size(); index++) {
      if (result.queryCase().relevantIds().contains(result.rankedIds().get(index))) {
        return String.valueOf(index + 1);
      }
    }
    return "未命中";
  }

  private String escapeMarkdown(String value) {
    return value.replace("|", "\\|").replace("\n", " ");
  }

  private long elapsedMillis(long startedAt) {
    return Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
  }

  private double log2(double value) {
    return Math.log(value) / Math.log(2);
  }

  private String requiredEnvironment(String key) {
    String value = System.getenv(key);
    if (value == null || value.isBlank()) {
      throw new IllegalStateException("缺少评测环境变量: " + key);
    }
    return value;
  }

  private String environment(String key, String defaultValue) {
    String value = System.getenv(key);
    return value == null || value.isBlank() ? defaultValue : value;
  }

  private record EvaluationRuntime(
      JdbcTemplate jdbcTemplate,
      VectorStore vectorStore,
      KnowledgeBaseVectorService vectorService,
      KnowledgeBaseQueryService queryService
  ) {
  }

  private record FixtureDocument(String id, String topic, String text) {
  }

  private record DatasetQuery(
      String query,
      String type,
      List<String> relevantIds,
      String userHistory,
      String assistantHistory
  ) {
  }

  private record EvaluationDataset(
      String version,
      String description,
      List<FixtureDocument> documents,
      List<DatasetQuery> queries
  ) {
  }

  private record EvaluationCheckpoint(
      String signature,
      Map<String, CheckpointEntry> entries
  ) {
  }

  private record CheckpointEntry(
      List<String> baselineRankedIds,
      Long baselineLatencyMs,
      List<String> enhancedRankedIds,
      Long enhancedLatencyMs
  ) {
    private static CheckpointEntry empty() {
      return new CheckpointEntry(null, null, null, null);
    }

    private CheckpointEntry withBaseline(QueryResult result) {
      return new CheckpointEntry(
          result.rankedIds(),
          result.latencyMs(),
          enhancedRankedIds,
          enhancedLatencyMs
      );
    }

    private CheckpointEntry withEnhanced(QueryResult result) {
      return new CheckpointEntry(
          baselineRankedIds,
          baselineLatencyMs,
          result.rankedIds(),
          result.latencyMs()
      );
    }
  }

  private record QueryCase(
      String query,
      List<Message> history,
      Set<String> relevantIds,
      QueryType type
  ) {
  }

  private record QueryResult(QueryCase queryCase, List<String> rankedIds, long latencyMs) {
  }

  private record Metrics(
      int evaluatedQueries,
      double hitRateAtFive,
      double recallAtFive,
      double mrrAtFive,
      double ndcgAtFive,
      double candidateRecall,
      double averageCandidates,
      double medianLatencyMs
  ) {
    private Metrics(
        int evaluatedQueries,
        double hitRateAtFive,
        double recallAtFive,
        double mrrAtFive,
        double ndcgAtFive,
        double candidateRecall,
        double averageCandidates
    ) {
      this(
          evaluatedQueries,
          hitRateAtFive,
          recallAtFive,
          mrrAtFive,
          ndcgAtFive,
          candidateRecall,
          averageCandidates,
          0
      );
    }
  }

  private record MetricsPair(Metrics baseline, Metrics enhanced) {
  }

  private record EvaluationReport(Metrics baseline, Metrics enhanced, String markdown) {
  }

  private enum QueryType {
    SHORT("短查询"),
    CONTEXTUAL("上下文追问"),
    LONG("长查询");

    private final String displayName;

    QueryType(String displayName) {
      this.displayName = displayName;
    }

    String displayName() {
      return displayName;
    }
  }
}
