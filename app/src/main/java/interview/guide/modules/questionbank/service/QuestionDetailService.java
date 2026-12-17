package interview.guide.modules.questionbank.service;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.infrastructure.redis.RedisService;
import interview.guide.modules.questionbank.QuestionBankProperties;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Changed;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Detail;
import interview.guide.modules.questionbank.repository.QuestionRepository;
import interview.guide.infrastructure.mapper.QuestionBankMapper;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionDetailService {
  private static final String NULL_VALUE = "null";
  private final RedisService redis;
  private final QuestionRepository repository;
  private final QuestionBankProperties properties;
  private final ObjectMapper objectMapper;
  private final QuestionBankMapper mapper;
  public static String key(Long id) { return "questionbank:question:detail:v1:" + id; }
  public Detail detail(Long id) {
    String cached = null;
    try {
      cached = redis.get(key(id));
    } catch (Exception e) {
      log.warn("Question cache read failed: questionId={}", id, e);
    }
    if (NULL_VALUE.equals(cached)) { throw missing(); }
    if (cached != null) {
      try { return objectMapper.readValue(cached, Detail.class); }
      catch (Exception e) { log.warn("Question cache decode failed: questionId={}", id, e); }
    }
    Detail result = repository.findByIdAndStatus(id, "PUBLISHED")
        .map(mapper::detail).orElse(null);
    try {
      Duration ttl = result == null ? properties.nullTtl() : Duration.ofSeconds(
          properties.getDetailTtlSeconds()
              + ThreadLocalRandom.current().nextLong(properties.getJitterSeconds() + 1));
      redis.set(key(id), result == null ? NULL_VALUE : objectMapper.writeValueAsString(result), ttl);
    } catch (Exception e) {
      log.warn("Question cache write failed: questionId={}", id, e);
    }
    if (result == null) { throw missing(); }
    return result;
  }
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void invalidate(Changed event) {
    for (Long id : event.ids()) {
      try { redis.delete(key(id)); }
      catch (Exception e) { log.error("Question cache eviction failed: questionId={}", id, e); }
    }
  }
  private BusinessException missing() {
    return new BusinessException(ErrorCode.NOT_FOUND, "题目不存在或未发布");
  }
}
