package interview.guide.modules.questionbank;
import interview.guide.common.annotation.RateLimit;
import interview.guide.common.result.Result;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Detail;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Summary;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Topic;
import interview.guide.modules.questionbank.service.QuestionBankService;
import interview.guide.modules.questionbank.service.QuestionDetailService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
@RestController
@RequestMapping("/api/question-bank")
@RequiredArgsConstructor
public class QuestionBankController {
  private final QuestionBankService service;
  private final QuestionDetailService details;
  @GetMapping("/roles")
  public Result<List<String>> roles() { return Result.success(service.roles()); }
  @GetMapping("/topics")
  public Result<List<Topic>> topics(@RequestParam String roleKey) {
    return Result.success(service.topics(roleKey));
  }
  @GetMapping("/questions")
  @RateLimit(dimension = RateLimit.Dimension.IP, count = 120)
  public Result<Page<Summary>> questions(@RequestParam String roleKey,
      @RequestParam(required = false) Long topicId,
      @RequestParam(required = false) String difficulty,
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
    return Result.success(service.search(roleKey, topicId, difficulty, page, size));
  }
  @GetMapping("/questions/{id}")
  public Result<Detail> detail(@PathVariable Long id) { return Result.success(details.detail(id)); }
}
