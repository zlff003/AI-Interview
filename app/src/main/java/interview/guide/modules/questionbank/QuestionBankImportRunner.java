package interview.guide.modules.questionbank;
import interview.guide.modules.questionbank.model.QuestionBankDTO.ImportRequest;
import interview.guide.modules.questionbank.service.QuestionBankWriteService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.question-bank.import-file")
public class QuestionBankImportRunner implements ApplicationRunner {
  private final QuestionBankWriteService service;
  private final ObjectMapper mapper;
  private final ResourceLoader resources;
  private final Environment environment;
  @Override
  public void run(ApplicationArguments args) throws Exception {
    String file = environment.getRequiredProperty("app.question-bank.import-file");
    try (var stream = resources.getResource(file).getInputStream()) {
      int count = service.importQuestions(mapper.readValue(stream, ImportRequest.class));
      log.info("Question bank import completed: count={}", count);
    }
  }
}
