package interview.guide.modules.questionbank;
import interview.guide.infrastructure.mapper.QuestionBankMapper;
import interview.guide.infrastructure.redis.RedisService;
import interview.guide.modules.questionbank.model.QuestionEntity;
import interview.guide.modules.questionbank.repository.QuestionRepository;
import interview.guide.modules.questionbank.service.QuestionDetailService;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
@DisplayName("题目详情缓存")
class QuestionDetailServiceTest {
  RedisService redis;
  QuestionRepository repository;
  QuestionDetailService service;
  @BeforeEach void setup() {
    redis = mock(RedisService.class);
    repository = mock(QuestionRepository.class);
    service = new QuestionDetailService(redis, repository, new QuestionBankProperties(),
        new ObjectMapper(), Mappers.getMapper(QuestionBankMapper.class));
    Map<String, String> cache = new HashMap<>();
    when(redis.get(anyString())).thenAnswer(i -> cache.get(i.getArgument(0)));
    doAnswer(i -> { cache.put(i.getArgument(0), i.getArgument(1)); return null; })
        .when(redis).set(anyString(), anyString(), any(Duration.class));
  }
  @Nested @DisplayName("回填与降级")
  class Loading {
    @Test @DisplayName("正值命中只查一次库且 TTL 位于随机范围")
    void positive() {
      when(repository.findByIdAndStatus(1L, "PUBLISHED")).thenReturn(Optional.of(
          QuestionEntity.builder().id(1L).question("题干").referenceAnswer("解析").build()));
      assertThat(service.detail(1L).referenceAnswer()).isEqualTo("解析");
      assertThat(service.detail(1L).referenceAnswer()).isEqualTo("解析");
      verify(repository, times(1)).findByIdAndStatus(1L, "PUBLISHED");
      var ttl = ArgumentCaptor.forClass(Duration.class);
      verify(redis).set(eq(QuestionDetailService.key(1L)), anyString(), ttl.capture());
      assertThat(ttl.getValue().toSeconds()).isBetween(300L, 360L);
    }
    @Test @DisplayName("空值缓存阻止重复回源且使用短 TTL")
    void negative() {
      when(repository.findByIdAndStatus(2L, "PUBLISHED")).thenReturn(Optional.empty());
      assertThatThrownBy(() -> service.detail(2L)).hasMessageContaining("未发布");
      assertThatThrownBy(() -> service.detail(2L)).hasMessageContaining("未发布");
      verify(repository, times(1)).findByIdAndStatus(2L, "PUBLISHED");
      verify(redis).set(QuestionDetailService.key(2L), "null", Duration.ofSeconds(30));
    }
    @Test @DisplayName("Redis 不可用时详情回源数据库")
    void fallback() {
      when(redis.get(anyString())).thenThrow(new IllegalStateException("offline"));
      when(repository.findByIdAndStatus(1L, "PUBLISHED")).thenReturn(Optional.of(
          QuestionEntity.builder().id(1L).question("题干").build()));
      assertThat(service.detail(1L).question()).isEqualTo("题干");
    }
  }
}
