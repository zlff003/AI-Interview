package interview.guide.modules.questionbank;

import interview.guide.infrastructure.mapper.QuestionBankMapper;
import interview.guide.infrastructure.redis.RedisService;
import interview.guide.modules.questionbank.model.QuestionBankDTO.ImportRequest;
import interview.guide.modules.questionbank.model.QuestionBankDTO.QuestionInput;
import interview.guide.modules.questionbank.model.QuestionBankDTO.TopicInput;
import interview.guide.modules.questionbank.repository.QuestionRepository;
import interview.guide.modules.questionbank.repository.QuestionTopicRepository;
import interview.guide.modules.questionbank.service.QuestionBankService;
import interview.guide.modules.questionbank.service.QuestionBankWriteService;
import interview.guide.modules.questionbank.service.QuestionDetailService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import jakarta.persistence.EntityManagerFactory;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@SpringJUnitConfig(QuestionBankIntegrationTest.Config.class)
@DisplayName("题库查询、导入与提交后失效")
class QuestionBankIntegrationTest {
  @Configuration
  @EnableTransactionManagement
  @EnableJpaRepositories(basePackageClasses = QuestionRepository.class)
  @Import({QuestionBankWriteService.class, QuestionBankService.class, QuestionDetailService.class})
  static class Config {
    @Bean DataSource dataSource() {
      return new DriverManagerDataSource("jdbc:h2:mem:questionbank;DB_CLOSE_DELAY=-1", "sa", "");
    }
    @Bean LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource source) {
      var factory = new LocalContainerEntityManagerFactoryBean();
      factory.setDataSource(source);
      factory.setPackagesToScan("interview.guide.modules.questionbank.model");
      factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
      factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop"));
      return factory;
    }
    @Bean PlatformTransactionManager transactionManager(
        EntityManagerFactory factory) { return new JpaTransactionManager(factory); }
    @Bean QuestionBankProperties properties() {
      var properties = new QuestionBankProperties();
      properties.setRoles(List.of("java-backend", "test-role"));
      return properties;
    }
    @Bean QuestionBankMapper mapper() { return Mappers.getMapper(QuestionBankMapper.class); }
    @Bean RedisService redis() { return mock(RedisService.class); }
    @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
  }
  @Autowired QuestionBankWriteService writer;
  @Autowired QuestionBankService bank;
  @Autowired QuestionRepository questions;
  @Autowired QuestionTopicRepository topics;
  @Autowired RedisService redis;
  @Autowired PlatformTransactionManager transactions;
  @BeforeEach void reset() {
    questions.deleteAll();
    topics.deleteAll();
    clearInvocations(redis);
  }
  ImportRequest input(String status) {
    return new ImportRequest(List.of(
        new TopicInput("redis", "Redis", null, 0),
        new TopicInput("cache", "缓存一致性", "redis", 1)),
        List.of(new QuestionInput("q1", "缓存问题", "参考答案", "评分依据", "mid", status,
            Set.of("java-backend", "test-role"), Set.of("redis", "cache"))));
  }
  @Nested @DisplayName("查询和导入")
  class Queries {
    @Test @DisplayName("重复导入更新原题，多岗位多标签不重复计数")
    void idempotentAndDistinct() {
      writer.importQuestions(input("PUBLISHED"));
      writer.importQuestions(input("PUBLISHED"));
      assertThat(questions.count()).isEqualTo(1);
      assertThat(bank.topics("java-backend")).hasSize(2);
      Long child = topics.findAll().stream().filter(t -> t.getCode().equals("cache"))
          .findFirst().orElseThrow().getId();
      assertThat(bank.search("java-backend", child, "mid", 0, 1).getTotalElements())
          .isEqualTo(1);
      Long parent = topics.findAll().stream().filter(t -> t.getCode().equals("redis"))
          .findFirst().orElseThrow().getId();
      assertThat(bank.search("java-backend", parent, "mid", 0, 20).getTotalElements()).isEqualTo(1);
      assertThat(bank.search("test-role", parent, "mid", 0, 20).getTotalElements()).isEqualTo(1);
      assertThat(bank.search("java-backend", parent, "senior", 0, 20).getTotalElements()).isZero();
    }
    @Test @DisplayName("随机组卷不重复且父知识点包含子知识点")
    void drawWithinScope() {
      var initial = input("PUBLISHED");
      var rows = IntStream.range(0, 5).mapToObj(i ->
          new QuestionInput("q" + i, "题目" + i, "答案", "要点", "mid", "PUBLISHED",
              Set.of("java-backend"), Set.of("cache"))).toList();
      writer.importQuestions(new ImportRequest(initial.topics(), rows));
      Long parent = topics.findAll().stream().filter(t -> t.getCode().equals("redis"))
          .findFirst().orElseThrow().getId();
      var selected = bank.draw("java-backend", parent, "mid", 5);
      assertThat(selected).hasSize(5);
      assertThat(selected.stream().map(q -> q.getId())).doesNotHaveDuplicates();
      assertThatThrownBy(() -> bank.draw("java-backend", parent, "mid", 6))
          .hasMessageContaining("当前可用 5 题");
    }
    @Test @DisplayName("下架题不参与公开列表与组卷")
    void archivedHidden() {
      writer.importQuestions(input("ARCHIVED"));
      assertThat(bank.search("java-backend", null, null, 0, 20).getTotalElements()).isZero();
      assertThat(questions.findByIdAndStatus(questions.findAll().getFirst().getId(), "PUBLISHED"))
          .isEmpty();
    }
  }
  @Nested @DisplayName("事务事件")
  class Transactions {
    @Test @DisplayName("发布提交后清除缓存，事务内不提前删除")
    void commitEvicts() {
      new TransactionTemplate(transactions).executeWithoutResult(status -> {
        writer.importQuestions(input("PUBLISHED"));
        Long id = questions.findAll().getFirst().getId();
        verify(redis, never()).delete(QuestionDetailService.key(id));
      });
      verify(redis).delete(QuestionDetailService.key(questions.findAll().getFirst().getId()));
    }
    @Test @DisplayName("事务回滚保持原缓存和发布状态")
    void rollbackKeepsCache() {
      writer.importQuestions(input("PUBLISHED"));
      Long id = questions.findAll().getFirst().getId();
      clearInvocations(redis);
      new TransactionTemplate(transactions).executeWithoutResult(status -> {
        writer.importQuestions(input("ARCHIVED"));
        status.setRollbackOnly();
      });
      verify(redis, never()).delete(QuestionDetailService.key(id));
      assertThat(questions.findByIdAndStatus(id, "PUBLISHED")).isPresent();
    }
  }
}
