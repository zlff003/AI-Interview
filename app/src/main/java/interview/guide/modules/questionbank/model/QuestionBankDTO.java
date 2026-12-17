package interview.guide.modules.questionbank.model;
import java.util.List;
import java.util.Set;
public final class QuestionBankDTO {
  private QuestionBankDTO() {}
  public record Summary(Long id, String question, String difficulty) {}
  public record Detail(Long id, String question, String difficulty,
                       String referenceAnswer, String scoringPoints) {}
  public record Topic(Long id, String code, String name, Long parentId, int sortOrder) {}
  public record TopicInput(String code, String name, String parentCode, int sortOrder) {}
  public record QuestionInput(String code, String question, String referenceAnswer,
                              String scoringPoints, String difficulty, String status,
                              Set<String> roles, Set<String> topics) {}
  public record ImportRequest(List<TopicInput> topics, List<QuestionInput> questions) {}
  public record Changed(List<Long> ids) {}
  public record Snapshot(int questionIndex, Long questionId, String referenceAnswer,
                         String scoringPoints) {}
}
