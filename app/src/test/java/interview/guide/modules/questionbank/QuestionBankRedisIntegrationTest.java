package interview.guide.modules.questionbank;
import interview.guide.infrastructure.mapper.QuestionBankMapper;
import interview.guide.infrastructure.redis.RedisService;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Changed;
import interview.guide.modules.questionbank.model.QuestionEntity;
import interview.guide.modules.questionbank.repository.QuestionRepository;
import interview.guide.modules.questionbank.service.QuestionDetailService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mapstruct.factory.Mappers;
import org.redisson.Redisson;
import org.redisson.config.Config;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
@EnabledIfEnvironmentVariable(named = "QUESTION_BANK_TEST_REDIS", matches = ".+")
@DisplayName("真实 Redis TTL、空值和失效验证")
class QuestionBankRedisIntegrationTest {
  @Test @DisplayName("真实缓存命中、发布清除空值、编辑失效及 TTL 范围")
  void realRedis() {
    var config = new Config();
    config.useSingleServer().setAddress(System.getenv("QUESTION_BANK_TEST_REDIS"));
    var client = Redisson.create(config);
    var redis = new RedisService(client);
    Long id = -System.nanoTime();
    var key = QuestionDetailService.key(id);
    try {
      var repository = mock(QuestionRepository.class);
      var service = new QuestionDetailService(redis, repository, new QuestionBankProperties(),
          new ObjectMapper(), Mappers.getMapper(QuestionBankMapper.class));
      when(repository.findByIdAndStatus(id, "PUBLISHED")).thenReturn(Optional.empty());
      assertThatThrownBy(() -> service.detail(id)).hasMessageContaining("未发布");
      assertThatThrownBy(() -> service.detail(id)).hasMessageContaining("未发布");
      verify(repository, times(1)).findByIdAndStatus(id, "PUBLISHED");
      assertThat(redis.getTimeToLive(key)).isBetween(1L, 30_000L);
      when(repository.findByIdAndStatus(id, "PUBLISHED")).thenReturn(Optional.of(
          QuestionEntity.builder().id(id).question("题干").referenceAnswer("新答案").build()));
      service.invalidate(new Changed(List.of(id)));
      assertThat(service.detail(id).referenceAnswer()).isEqualTo("新答案");
      assertThat(service.detail(id).referenceAnswer()).isEqualTo("新答案");
      assertThat(redis.getTimeToLive(key)).isBetween(295_000L, 360_000L);
      verify(repository, times(2)).findByIdAndStatus(id, "PUBLISHED");
      service.invalidate(new Changed(List.of(id)));
      assertThat(redis.exists(key)).isFalse();
    } finally {
      redis.delete(key);
      client.shutdown();
    }
  }
}
