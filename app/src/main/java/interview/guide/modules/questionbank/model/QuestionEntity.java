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
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
@Entity
@Table(name = "question_bank_question", indexes = {
  @Index(name = "idx_qb_status_difficulty", columnList = "status,difficulty,id")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QuestionEntity {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(nullable = false, unique = true)
  private String code;
  @Column(nullable = false, columnDefinition = "TEXT")
  private String question;
  @Column(nullable = false, columnDefinition = "TEXT")
  private String referenceAnswer;
  @Column(nullable = false, columnDefinition = "TEXT")
  private String scoringPoints;
  @Column(nullable = false, length = 16)
  private String difficulty;
  @Column(nullable = false, length = 16)
  private String status;
  @CreationTimestamp
  private LocalDateTime createdAt;
  @UpdateTimestamp
  private LocalDateTime updatedAt;
  @ElementCollection
  @CollectionTable(name = "question_bank_question_role",
      joinColumns = @JoinColumn(name = "question_id"),
      uniqueConstraints = @UniqueConstraint(columnNames = {"question_id", "role_key"}),
      indexes = @Index(name = "idx_qb_role", columnList = "role_key,question_id"))
  @Column(name = "role_key", nullable = false)
  @Builder.Default
  private Set<String> roles = new HashSet<>();
  @ManyToMany
  @JoinTable(name = "question_bank_question_topic",
      joinColumns = @JoinColumn(name = "question_id"),
      inverseJoinColumns = @JoinColumn(name = "topic_id"),
      uniqueConstraints = @UniqueConstraint(columnNames = {"question_id", "topic_id"}),
      indexes = @Index(name = "idx_qb_topic", columnList = "topic_id,question_id"))
  @Builder.Default
  private Set<QuestionTopicEntity> topics = new HashSet<>();
}
