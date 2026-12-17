package interview.guide.modules.questionbank.service;
import interview.guide.modules.interview.model.CreateInterviewRequest;
import interview.guide.modules.interview.model.InterviewQuestionDTO;
import interview.guide.modules.interview.model.InterviewSessionEntity;
import interview.guide.modules.interview.repository.InterviewSessionRepository;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Snapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Comparator;
import interview.guide.modules.questionbank.model.QuestionTopicEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
@Service
@RequiredArgsConstructor
public class QuestionBankPracticeService {
  private final QuestionBankService bank;
  private final InterviewSessionRepository sessions;
  private final ObjectMapper mapper;
  @Transactional
  public List<InterviewQuestionDTO> create(String sessionId, CreateInterviewRequest request) {
    var selected = bank.draw(request.skillId(), request.topicId(),
        request.difficulty(), request.questionCount());
    var questions = new ArrayList<InterviewQuestionDTO>();
    var snapshots = new ArrayList<Snapshot>();
    for (var question : selected) {
      int index = questions.size();
      var topic = question.getTopics().stream()
          .min(Comparator.comparingInt(QuestionTopicEntity::getSortOrder)
              .thenComparing(QuestionTopicEntity::getId)).orElse(null);
      questions.add(InterviewQuestionDTO.create(index, question.getQuestion(),
          topic == null ? "QUESTION_BANK" : topic.getCode(),
          topic == null ? "专项练习" : topic.getName()));
      snapshots.add(new Snapshot(index, question.getId(), question.getReferenceAnswer(),
          question.getScoringPoints()));
    }
    var session = new InterviewSessionEntity();
    session.setSessionId(sessionId);
    session.setSkillId(request.skillId());
    session.setDifficulty(request.difficulty());
    session.setLlmProvider(request.llmProvider());
    session.setTotalQuestions(questions.size());
    session.setQuestionsJson(mapper.writeValueAsString(questions));
    session.setQuestionSource("QUESTION_BANK");
    session.setQuestionBankSnapshotJson(mapper.writeValueAsString(snapshots));
    sessions.save(session);
    return questions;
  }
}
