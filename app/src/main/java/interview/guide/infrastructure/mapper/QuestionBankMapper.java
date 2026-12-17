package interview.guide.infrastructure.mapper;
import interview.guide.modules.questionbank.model.QuestionEntity;
import interview.guide.modules.questionbank.model.QuestionTopicEntity;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Detail;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Topic;
import org.mapstruct.Mapper;
@Mapper(componentModel = "spring")
public interface QuestionBankMapper {
  Detail detail(QuestionEntity entity);
  Topic topic(QuestionTopicEntity entity);
}
