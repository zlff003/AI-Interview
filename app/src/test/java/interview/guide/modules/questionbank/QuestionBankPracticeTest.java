package interview.guide.modules.questionbank;
import interview.guide.common.evaluation.EvaluationReport;
import interview.guide.common.evaluation.UnifiedEvaluationService;
import interview.guide.infrastructure.redis.InterviewSessionCache;
import interview.guide.modules.interview.model.CreateInterviewRequest;
import interview.guide.modules.interview.model.InterviewQuestionDTO;
import interview.guide.modules.interview.model.InterviewSessionEntity;
import interview.guide.modules.interview.repository.InterviewSessionRepository;
import interview.guide.modules.interview.service.AnswerEvaluationService;
import interview.guide.modules.interview.service.InterviewPersistenceService;
import interview.guide.modules.interview.service.InterviewQuestionService;
import interview.guide.modules.interview.service.InterviewSessionService;
import interview.guide.modules.interview.skill.InterviewSkillService;
import interview.guide.modules.questionbank.model.QuestionEntity;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Snapshot;
import interview.guide.modules.questionbank.service.QuestionBankPracticeService;
import interview.guide.modules.questionbank.service.QuestionBankService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
@DisplayName("专项练习快照与题源分支")
class QuestionBankPracticeTest {
  CreateInterviewRequest request(String source) {
    return new CreateInterviewRequest(null, 3, null, null, null, "java-backend",
        "mid", null, null, source, 1L);
  }
  @Nested @DisplayName("创建流程") @ExtendWith(MockitoExtension.class)
  class Creation {
    @Mock QuestionBankPracticeService practice;
    @Mock InterviewSessionCache cache;
    @Mock InterviewQuestionService ai;
    @Mock InterviewPersistenceService persistence;
    @InjectMocks InterviewSessionService sessions;
    @Test @DisplayName("题库创建持久化成功后才缓存，不调用 AI 出题")
    void bankBranch() {
      var questions = List.of(InterviewQuestionDTO.create(0, "题干", "REDIS", "Redis"));
      when(practice.create(anyString(), any())).thenReturn(questions);
      var result = sessions.createSession(request("QUESTION_BANK"));
      var order = inOrder(practice, cache);
      order.verify(practice).create(eq(result.sessionId()), any());
      order.verify(cache).saveSession(eq(result.sessionId()), eq(""), eq(null), eq(questions),
          eq(0), any());
      verifyNoInteractions(ai);
    }
    @Test @DisplayName("持久化失败不会写会话缓存或返回创建成功")
    void failedPersistence() {
      when(practice.create(anyString(), any())).thenThrow(new IllegalStateException("db failed"));
      assertThatThrownBy(() -> sessions.createSession(request("QUESTION_BANK")))
          .hasMessageContaining("db failed");
      verifyNoInteractions(cache);
    }
    @Test @DisplayName("省略题源继续使用旧 AI 出题流程")
    void legacy() {
      when(ai.generateQuestionsBySkill(any(), any(), any(), any(), eq(3), any(), any(), any()))
          .thenReturn(List.of(InterviewQuestionDTO.create(0, "AI 题目", "JAVA", "Java")));
      assertThat(sessions.createSession(request(null)).questions().getFirst().question())
          .isEqualTo("AI 题目");
      verifyNoInteractions(practice);
    }
  }
  @Nested @DisplayName("评分快照")
  class Snapshots {
    @Test @DisplayName("保存独立评分快照且公开题目不包含参考答案")
    void persistedSnapshot() {
      var bank = mock(QuestionBankService.class);
      var repository = mock(InterviewSessionRepository.class);
      var mapper = new ObjectMapper();
      var service = new QuestionBankPracticeService(bank, repository, mapper);
      var entity = QuestionEntity.builder().id(9L).question("题干")
          .referenceAnswer("旧答案").scoringPoints("旧要点").build();
      when(bank.draw("java-backend", 1L, "mid", 3)).thenReturn(List.of(entity));
      var publicQuestions = service.create("session", request("QUESTION_BANK"));
      entity.setReferenceAnswer("新答案");
      var saved = ArgumentCaptor.forClass(InterviewSessionEntity.class);
      verify(repository).save(saved.capture());
      assertThat(saved.getValue().getQuestionBankSnapshotJson()).contains("旧答案").doesNotContain("新答案");
      assertThat(mapper.writeValueAsString(publicQuestions)).doesNotContain("旧答案", "旧要点");
    }
    @Test @DisplayName("评估只用冻结依据，报告保留原参考答案")
    void evaluationUsesFrozenSnapshot() {
      var unified = mock(UnifiedEvaluationService.class);
      var persistence = mock(InterviewPersistenceService.class);
      var skills = mock(InterviewSkillService.class);
      var mapper = new ObjectMapper();
      var service = new AnswerEvaluationService(unified, persistence, skills, mapper);
      var entity = new InterviewSessionEntity();
      entity.setQuestionSource("QUESTION_BANK");
      entity.setQuestionBankSnapshotJson(mapper.writeValueAsString(
          List.of(new Snapshot(0, 9L, "旧参考答案", "旧评分要点"))));
      when(persistence.findBySessionId("session")).thenReturn(Optional.of(entity));
      when(unified.evaluateWithReferences(any(), eq("session"), any(), any())).thenReturn(
          new EvaluationReport("session", 1, 80, List.of(), List.of(), "反馈",
              List.of(), List.of(), List.of()));
      var result = service.evaluateInterview(null, "session", "",
          List.of(InterviewQuestionDTO.create(0, "原题", "REDIS", "Redis")));
      verify(unified).evaluateWithReferences(eq(null), eq("session"), any(),
          eq(Map.of(0, "题号 questionIndex=0\n参考答案：旧参考答案\n评分要点：旧评分要点")));
      assertThat(result.referenceAnswers().getFirst().referenceAnswer()).isEqualTo("旧参考答案");
      verifyNoInteractions(skills);
    }
  }
}
