package interview.guide.modules.questionbank.repository;
import interview.guide.modules.questionbank.model.QuestionTopicEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
public interface QuestionTopicRepository extends JpaRepository<QuestionTopicEntity, Long> {
  @Query("""
      select t from QuestionTopicEntity t where exists (
        select q.id from QuestionEntity q join q.topics linked
        where q.status = 'PUBLISHED' and :role member of q.roles
          and (linked.id = t.id or linked.parentId = t.id))
      order by t.sortOrder, t.id
      """)
  List<QuestionTopicEntity> findPublishedTopics(String role);
}
