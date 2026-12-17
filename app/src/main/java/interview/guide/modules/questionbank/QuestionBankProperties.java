package interview.guide.modules.questionbank;
import java.time.Duration;
import java.util.List;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
@Data
@Component
@Validated
@ConfigurationProperties(prefix = "app.question-bank")
public class QuestionBankProperties {
  @Min(1)
  private long detailTtlSeconds = 300;
  @Min(0)
  private long jitterSeconds = 60;
  @Min(1)
  private long nullTtlSeconds = 30;
  @NotEmpty
  private List<String> roles = List.of("java-backend");
  public Duration nullTtl() { return Duration.ofSeconds(nullTtlSeconds); }
}
