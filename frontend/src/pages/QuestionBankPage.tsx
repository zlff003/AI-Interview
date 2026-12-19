import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { questionBankApi, type Topic, type QuestionPage, type QuestionDetail } from '../api/questionbank';
import { interviewApi } from '../api/interview';

const difficultyNames: Record<string, string> = { junior: '初级', mid: '中级', senior: '高级' };
const message = (error: unknown) => error instanceof Error ? error.message : '请求失败，请重试';
export default function QuestionBankPage() {
  const navigate = useNavigate();
  const [roles, setRoles] = useState<string[]>([]);
  const [role, setRole] = useState('java-backend');
  const [topics, setTopics] = useState<Topic[]>([]);
  const [topicId, setTopicId] = useState<number>();
  const [difficulty, setDifficulty] = useState('mid');
  const [page, setPage] = useState(0);
  const [result, setResult] = useState<QuestionPage>();
  const [detail, setDetail] = useState<QuestionDetail>();
  const [count, setCount] = useState(5);
  const [loading, setLoading] = useState(true);
  const [starting, setStarting] = useState(false);
  const [error, setError] = useState('');
  const detailRequest = useRef(0);
  const startLock = useRef(false);
  useEffect(() => {
    let active = true;
    questionBankApi.roles().then(value => { if (active) setRoles(value); })
      .catch(e => { if (active) setError(message(e)); });
    return () => { active = false; };
  }, []);
  useEffect(() => {
    let active = true;
    setTopics([]);
    questionBankApi.topics(role).then(value => { if (active) setTopics(value); })
      .catch(e => { if (active) setError(message(e)); });
    return () => { active = false; };
  }, [role]);
  useEffect(() => {
    let active = true;
    setLoading(true);
    setError('');
    setDetail(undefined);
    detailRequest.current++;
    questionBankApi.questions(role, topicId, difficulty, page)
      .then(value => { if (active) setResult(value); })
      .catch(e => { if (active) { setError(message(e)); setResult(undefined); } })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [role, topicId, difficulty, page]);
  const showDetail = async (id: number) => {
    const current = ++detailRequest.current;
    setDetail(undefined);
    try {
      const value = await questionBankApi.detail(id);
      if (current === detailRequest.current) setDetail(value);
    } catch (e) { if (current === detailRequest.current) setError(message(e)); }
  };
  const start = async () => {
    if (startLock.current) return;
    startLock.current = true;
    setStarting(true);
    setError('');
    try {
      const session = await interviewApi.createSession({
        questionSource: 'QUESTION_BANK', skillId: role, topicId, difficulty, questionCount: count,
      });
      navigate(`/interview?sessionId=${encodeURIComponent(session.sessionId)}`, {
        state: { createdSession: session },
      });
    } catch (e) { setError(message(e)); }
    finally { startLock.current = false; setStarting(false); }
  };
  const field = 'border rounded-lg px-3 py-2 bg-white dark:bg-slate-800';
  const button = 'rounded-lg px-4 py-2 bg-primary-600 text-white disabled:opacity-40';
  return (
    <div className="max-w-5xl mx-auto space-y-6">
      <header>
        <h1 className="text-2xl font-bold">面试题库</h1>
        <p className="text-slate-500 mt-2">按岗位和薄弱知识点找题，开始专项练习。</p>
      </header>
      <div className="flex flex-wrap gap-4">
        <label>岗位 <select className={field} value={role} onChange={e => {
          setRole(e.target.value); setTopicId(undefined); setPage(0);
        }}>{roles.map(r => <option key={r} value={r}>{r === 'java-backend' ? 'Java 后端' : r}</option>)}</select></label>
        <label>知识点 <select className={field} value={topicId ?? ''} onChange={e => {
          setTopicId(e.target.value ? Number(e.target.value) : undefined); setPage(0);
        }}>
          <option value="">全部知识点</option>
          {topics.filter(t => t.parentId === null).flatMap(parent => [
            <option key={parent.id} value={parent.id}>{parent.name}（全部）</option>,
            ...topics.filter(t => t.parentId === parent.id).map(t =>
              <option key={t.id} value={t.id}>　{t.name}</option>),
          ])}
        </select></label>
        <label>难度 <select className={field} value={difficulty} onChange={e => {
          setDifficulty(e.target.value); setPage(0);
        }}><option value="">全部难度</option>{Object.entries(difficultyNames).map(([key, name]) =>
          <option key={key} value={key}>{name}</option>)}</select></label>
      </div>
      <div className="flex flex-wrap items-center gap-4 rounded-xl bg-slate-100 dark:bg-slate-800 p-4">
        <span aria-live="polite">{loading ? '查询中…' : `符合条件：${result?.totalElements ?? 0} 题`}</span>
        <label>练习题数 <input className={`${field} w-20`} type="number" min={3} max={20}
          value={count} onChange={e => setCount(Number(e.target.value))} /></label>
        <button className={button} onClick={start} disabled={starting || loading || !topicId
          || !difficulty || !Number.isInteger(count) || count < 3 || count > 20
          || (result?.totalElements ?? 0) < count}>
          {starting ? '正在创建…' : '开始专项练习'}
        </button>
        <span className="text-sm text-slate-500">选择知识点和难度后可抽取 3～20 道题；题量不足时请扩大范围。</span>
      </div>
      {error && <p role="alert" className="text-red-600">{error}</p>}
      {!loading && result?.content.length === 0 && <p>暂无符合条件的题目，请调整筛选范围。</p>}
      {!loading && <ul className="space-y-3">{result?.content.map(q => (
        <li key={q.id} className="border border-slate-200 dark:border-slate-700 rounded-xl p-5">
          <span className="text-sm text-slate-500">{difficultyNames[q.difficulty]}</span>
          <h2 className="font-medium whitespace-pre-wrap my-2">{q.question}</h2>
          <button className="text-primary-600" onClick={() => showDetail(q.id)}>查看参考答案与解析</button>
          {detail?.id === q.id && <div className="mt-4 space-y-3 whitespace-pre-wrap">
            <p><strong>参考答案</strong><br />{detail.referenceAnswer}</p>
            <p><strong>评分要点</strong><br />{detail.scoringPoints}</p>
            <button onClick={() => setDetail(undefined)} className="text-slate-500">收起</button>
          </div>}
        </li>
      ))}</ul>}
      <div className="flex gap-4 items-center">
        <button className={button} disabled={loading || page === 0} onClick={() => setPage(page - 1)}>上一页</button>
        <span>第 {page + 1} / {Math.max(1, result?.totalPages ?? 0)} 页</span>
        <button className={button} disabled={loading || page + 1 >= (result?.totalPages ?? 0)}
          onClick={() => setPage(page + 1)}>下一页</button>
      </div>
    </div>
  );
}
