package interview.guide.modules.interview.service;

import interview.guide.common.evaluation.EvaluationReport;
import interview.guide.common.evaluation.QaRecord;
import interview.guide.common.evaluation.UnifiedEvaluationService;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.interview.model.InterviewQuestionDTO;
import interview.guide.modules.interview.model.InterviewReportDTO;
import interview.guide.modules.interview.model.InterviewReportDTO.CategoryScore;
import interview.guide.modules.interview.model.InterviewReportDTO.QuestionEvaluation;
import interview.guide.modules.interview.model.InterviewReportDTO.ReferenceAnswer;
import interview.guide.modules.interview.skill.InterviewSkillService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;
import interview.guide.modules.questionbank.model.QuestionBankDTO.Snapshot;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 文字面试答案评估服务
 * 职责：DTO 适配器，将 InterviewQuestionDTO 转为通用 QaRecord，调用 UnifiedEvaluationService
 */
@Service
public class AnswerEvaluationService {

    private static final Logger log = LoggerFactory.getLogger(AnswerEvaluationService.class);

    private final UnifiedEvaluationService unifiedEvaluationService;
    private final InterviewPersistenceService persistenceService;
    private final InterviewSkillService skillService;
    private final ObjectMapper objectMapper;

    public AnswerEvaluationService(UnifiedEvaluationService unifiedEvaluationService,
                                   InterviewPersistenceService persistenceService,
                                   InterviewSkillService skillService, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.unifiedEvaluationService = unifiedEvaluationService;
        this.persistenceService = persistenceService;
        this.skillService = skillService;
    }

    /**
     * 评估完整面试并生成报告
     */
    public InterviewReportDTO evaluateInterview(ChatClient chatClient, String sessionId, String resumeText,
                                                 List<InterviewQuestionDTO> questions) {
        log.info("开始评估面试: {}, 共{}题", sessionId, questions.size());

        try {
            // 转为通用问答记录
            List<QaRecord> qaRecords = questions.stream()
                .map(q -> new QaRecord(q.questionIndex(), q.question(), q.category(), q.userAnswer()))
                .toList();

            var session = persistenceService.findBySessionId(sessionId).orElse(null);
            EvaluationReport report;
            if (session != null && "QUESTION_BANK".equals(session.getQuestionSource())) {
                if (session.getQuestionBankSnapshotJson() == null) {
                    throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED,
                        "专项练习评分快照缺失");
                }
                List<Snapshot> snapshots = objectMapper.readValue(
                    session.getQuestionBankSnapshotJson(), new TypeReference<>() {});
                var byIndex = snapshots.stream().collect(Collectors.toMap(
                    Snapshot::questionIndex, snapshot -> snapshot));
                if (snapshots.size() != questions.size()
                    || questions.stream().anyMatch(q -> !byIndex.containsKey(q.questionIndex()))) {
                    throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED,
                        "专项练习评分快照不完整");
                }
                var references = snapshots.stream().collect(Collectors.toMap(
                    Snapshot::questionIndex, snapshot -> "题号 questionIndex="
                        + snapshot.questionIndex() + "\n参考答案：" + snapshot.referenceAnswer()
                        + "\n评分要点：" + snapshot.scoringPoints()));
                report = unifiedEvaluationService.evaluateWithReferences(
                    chatClient, sessionId, qaRecords, references);
                // Historical reports retain the exact reference answers captured at creation.
                var frozenAnswers = questions.stream().map(q -> {
                    var snapshot = byIndex.get(q.questionIndex());
                    return new EvaluationReport.ReferenceAnswer(q.questionIndex(), q.question(),
                        snapshot.referenceAnswer(), List.of(snapshot.scoringPoints()));
                }).toList();
                report = new EvaluationReport(report.sessionId(), report.totalQuestions(),
                    report.overallScore(), report.categoryScores(), report.questionDetails(),
                    report.overallFeedback(), report.strengths(), report.improvements(), frozenAnswers);
            } else {
                String referenceContext = skillService.buildEvaluationReferenceSectionSafe(
                    session == null ? null : session.getSkillId());
                report = unifiedEvaluationService.evaluate(
                    chatClient, sessionId, qaRecords, resumeText, referenceContext);
            }

            // 转为文字面试专用 DTO
            return toInterviewReportDTO(report);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("面试评估失败: {}", e.getMessage(), e);
            throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED,
                "面试评估失败：" + e.getMessage());
        }
    }

    private InterviewReportDTO toInterviewReportDTO(EvaluationReport report) {
        return new InterviewReportDTO(
            report.sessionId(),
            report.totalQuestions(),
            report.overallScore(),
            report.categoryScores().stream()
                .map(cs -> new CategoryScore(cs.category(), cs.score(), cs.questionCount()))
                .toList(),
            report.questionDetails().stream()
                .map(qe -> new QuestionEvaluation(qe.questionIndex(), qe.question(), qe.category(),
                    qe.userAnswer(), qe.score(), qe.feedback()))
                .toList(),
            report.overallFeedback(),
            report.strengths(),
            report.improvements(),
            report.referenceAnswers().stream()
                .map(ra -> new ReferenceAnswer(ra.questionIndex(), ra.question(),
                    ra.referenceAnswer(), ra.keyPoints()))
                .toList()
        );
    }
}
