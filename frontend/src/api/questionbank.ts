import { request } from './request';
export interface Topic {
  id: number;
  code: string;
  name: string;
  parentId: number | null;
  sortOrder: number;
}
export interface QuestionSummary { id: number; question: string; difficulty: string }
export interface QuestionDetail extends QuestionSummary {
  referenceAnswer: string;
  scoringPoints: string;
}
export interface QuestionPage {
  content: QuestionSummary[];
  totalElements: number;
  totalPages: number;
}
export const questionBankApi = {
  roles: () => request.get<string[]>('/api/question-bank/roles'),
  topics: (roleKey: string) => request.get<Topic[]>('/api/question-bank/topics', {
    params: { roleKey },
  }),
  questions: (roleKey: string, topicId: number | undefined, difficulty: string, page: number) =>
    request.get<QuestionPage>('/api/question-bank/questions', {
      params: { roleKey, topicId, difficulty: difficulty || undefined, page, size: 20 },
    }),
  detail: (id: number) => request.get<QuestionDetail>(`/api/question-bank/questions/${id}`),
};
