package interview.guide.modules.questionbank.service;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.questionbank.QuestionBankProperties;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Changed;
import interview.guide.modules.questionbank.model.QuestionBankDTO.ImportRequest;
import interview.guide.modules.questionbank.model.QuestionEntity;
import interview.guide.modules.questionbank.model.QuestionTopicEntity;
import interview.guide.modules.questionbank.repository.QuestionRepository;
import interview.guide.modules.questionbank.repository.QuestionTopicRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service
@RequiredArgsConstructor
public class QuestionBankWriteService {
  private final QuestionRepository questions;
  private final QuestionTopicRepository topics;
  private final QuestionBankProperties properties;
  private final ApplicationEventPublisher events;
  @Transactional
  public int importQuestions(ImportRequest input) {
    require(input != null && input.topics() != null && input.questions() != null, "导入格式错误");
    var topicMap = topics.findAll().stream().collect(Collectors.toMap(
        QuestionTopicEntity::getCode, Function.identity()));
    var codes = new HashSet<String>();
    for (var item : input.topics()) {
      require(item != null && text(item.code()) && text(item.name()), "知识点编号和名称必填");
      require(codes.add(item.code()), "重复知识点编号");
      var entity = topicMap.computeIfAbsent(item.code(), code ->
          QuestionTopicEntity.builder().code(code).build());
      entity.setName(item.name());
      entity.setSortOrder(item.sortOrder());
    }
    topics.saveAllAndFlush(topicMap.values());
    for (var item : input.topics()) {
      var parent = item.parentCode() == null ? null : topicMap.get(item.parentCode());
      require(item.parentCode() == null || parent != null, "父知识点不存在");
      require(!item.code().equals(item.parentCode()), "知识点不能以自身为父节点");
      topicMap.get(item.code()).setParentId(parent == null ? null : parent.getId());
    }
    var byId = topicMap.values().stream().collect(Collectors.toMap(
        QuestionTopicEntity::getId, Function.identity()));
    for (var topic : topicMap.values()) {
      if (topic.getParentId() != null) {
        var parent = byId.get(topic.getParentId());
        require(parent != null && parent.getParentId() == null, "只支持两级知识点");
      }
    }
    require(input.questions().stream().allMatch(q -> q != null), "题目不能为空");
    var questionCodes = input.questions().stream().map(q -> q.code()).toList();
    var existing = questions.findByCodeIn(questionCodes).stream().collect(Collectors.toMap(
        QuestionEntity::getCode, Function.identity()));
    codes.clear();
    var changed = new ArrayList<QuestionEntity>();
    for (var item : input.questions()) {
      require(text(item.code()) && codes.add(item.code()), "题目编号为空或重复");
      require(text(item.question()) && text(item.referenceAnswer()) && text(item.scoringPoints()),
          "题干、参考答案和评分要点必填");
      require(item.difficulty() != null
          && List.of("junior", "mid", "senior").contains(item.difficulty()), "无效难度");
      require(item.status() != null
          && List.of("DRAFT", "PUBLISHED", "ARCHIVED").contains(item.status()), "无效状态");
      require(item.roles() != null && !item.roles().isEmpty()
          && properties.getRoles().containsAll(item.roles()), "岗位未开放");
      require(item.topics() != null && !item.topics().isEmpty()
          && topicMap.keySet().containsAll(item.topics()), "知识点不存在");
      var entity = existing.getOrDefault(item.code(), new QuestionEntity());
      entity.setCode(item.code());
      entity.setQuestion(item.question());
      entity.setReferenceAnswer(item.referenceAnswer());
      entity.setScoringPoints(item.scoringPoints());
      entity.setDifficulty(item.difficulty());
      entity.setStatus(item.status());
      entity.setRoles(new HashSet<>(item.roles()));
      entity.setTopics(item.topics().stream().map(topicMap::get).collect(Collectors.toSet()));
      changed.add(entity);
    }
    questions.saveAllAndFlush(changed);
    events.publishEvent(new Changed(changed.stream().map(QuestionEntity::getId).toList()));
    return changed.size();
  }
  private boolean text(String value) { return value != null && !value.isBlank(); }
  private void require(boolean valid, String message) {
    if (!valid) { throw new BusinessException(ErrorCode.BAD_REQUEST, message); }
  }
}
