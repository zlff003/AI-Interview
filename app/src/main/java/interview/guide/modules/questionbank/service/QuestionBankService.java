package interview.guide.modules.questionbank.service;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.questionbank.QuestionBankProperties;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Summary;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Topic;
import interview.guide.modules.questionbank.model.QuestionEntity;
import interview.guide.modules.questionbank.repository.QuestionRepository;
import interview.guide.modules.questionbank.repository.QuestionTopicRepository;
import interview.guide.infrastructure.mapper.QuestionBankMapper;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
@Service
@RequiredArgsConstructor
public class QuestionBankService {
  private final QuestionRepository repository;
  private final QuestionTopicRepository topics;
  private final QuestionBankProperties properties;
  private final QuestionBankMapper mapper;
  public List<String> roles() { return properties.getRoles(); }
  public List<Topic> topics(String role) {
    validate(role, null, null);
    return topics.findPublishedTopics(role).stream().map(mapper::topic)
        .sorted(Comparator.comparingInt(Topic::sortOrder).thenComparing(Topic::id)).toList();
  }
  public Page<Summary> search(String role, Long topicId, String difficulty, int page, int size) {
    validate(role, topicId, difficulty);
    if (page < 0 || size < 1 || size > 100) { throw bad("分页范围：page >= 0，size 为 1～100"); }
    return repository.search(role, topicId, difficulty, PageRequest.of(page, size));
  }
  public List<QuestionEntity> draw(String role, Long topicId, String difficulty, int count) {
    validate(role, topicId, difficulty);
    if (topicId == null || difficulty == null || count < 3 || count > 20) {
      throw bad("专项练习必须选择岗位、知识点、难度，题数为 3～20");
    }
    var selected = repository.draw(role, topicId, difficulty, PageRequest.of(0, count));
    if (selected.size() < count) { throw bad("题量不足，当前可用 " + selected.size() + " 题"); }
    return selected;
  }
  private void validate(String role, Long topicId, String difficulty) {
    if (role == null || !roles().contains(role)) { throw bad("暂未开放该岗位题库"); }
    if (difficulty != null && !List.of("junior", "mid", "senior").contains(difficulty)) {
      throw bad("无效难度");
    }
    if (topicId != null && !topics.existsById(topicId)) { throw bad("知识点不存在"); }
  }
  private BusinessException bad(String message) {
    return new BusinessException(ErrorCode.BAD_REQUEST, message);
  }
}
