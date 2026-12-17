package interview.guide.modules.questionbank.repository;
import interview.guide.modules.questionbank.model.QuestionEntity;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Summary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
public interface QuestionRepository extends JpaRepository<QuestionEntity, Long> {
  String FILTER = """
      from QuestionEntity q where q.status = 'PUBLISHED'
      and :role member of q.roles
      and (:difficulty is null or q.difficulty = :difficulty)
      and (:topicId is null or exists
        (select t.id from q.topics t where t.id = :topicId or t.parentId = :topicId))
      """;
  @Query("select new interview.guide.modules.questionbank.model.QuestionBankDTO$Summary"
      + "(q.id, q.question, q.difficulty) " + FILTER + " order by q.id desc")
  Page<Summary> search(String role, Long topicId, String difficulty, Pageable pageable);
  @Query("select q " + FILTER + " order by random()")
  List<QuestionEntity> draw(String role, Long topicId, String difficulty, Pageable pageable);
  Optional<QuestionEntity> findByIdAndStatus(Long id, String status);
  List<QuestionEntity> findByCodeIn(Collection<String> codes);
}
