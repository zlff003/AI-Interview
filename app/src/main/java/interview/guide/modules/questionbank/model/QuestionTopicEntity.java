package interview.guide.modules.questionbank.model;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
@Entity
@Table(name = "question_bank_topic")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QuestionTopicEntity {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(nullable = false, unique = true)
  private String code;
  @Column(nullable = false)
  private String name;
  private Long parentId;
  private int sortOrder;
}
