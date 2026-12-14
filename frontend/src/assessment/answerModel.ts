export type AnswerMode = 'practice' | 'exam';
export type ExamScoreRelease = 'on_submit' | 'after_class' | 'manual';
export type ExamReviewRelease = 'after_batch' | 'manual' | 'never';
export const examScoreReleaseLabels: Record<ExamScoreRelease, string> = {
  on_submit: '个人交卷后',
  after_class: '本班考试结束后',
  manual: '教师手动公布',
};
export const examReviewReleaseLabels: Record<ExamReviewRelease, string> = {
  after_batch: '本班考试结束后',
  manual: '教师手动开放',
  never: '不向学生开放',
};
export type PracticeFeedback =
  | 'score_and_explanation'
  | 'score_only'
  | 'explanation_only'
  | 'answer_only';
export const defaultPracticeFeedback: PracticeFeedback = 'score_and_explanation';
export const practiceFeedbackLabels: Record<PracticeFeedback, string> = {
  score_and_explanation: '查看答案、解析和分数',
  score_only: '只看分数',
  explanation_only: '只看解析',
  answer_only: '只看正确答案',
};
export const practiceFeedbackNotes: Record<PracticeFeedback, string> = {
  score_and_explanation: '交卷后可查看正确答案、逐题解析和得分。',
  score_only: '交卷后只显示总分，不提供答案、解析或逐题得分。',
  explanation_only: '交卷后仅显示题目解析，不提供正确答案栏、得分或正确率。',
  answer_only: '交卷后仅显示正确答案，不提供解析、得分或正确率。',
};
export type QuestionResponse = string | string[];
export const diagramScale = 10000;
export interface DiagramSlot {
  id: string;
  x: number;
  y: number;
  width: number;
  height: number;
  points: number;
}
export interface DiagramPlacementConfig {
  slots: DiagramSlot[];
  layout?: 'paper';
}
export function diagramSlotStyle(slot: DiagramSlot) {
  return {
    left: `${(slot.x / diagramScale) * 100}%`,
    top: `${(slot.y / diagramScale) * 100}%`,
    width: `${(slot.width / diagramScale) * 100}%`,
    height: `${(slot.height / diagramScale) * 100}%`,
  };
}
export interface PythonBlank {
  number: number;
  points: number;
  accepted?: string[];
}
export interface PythonCompletionConfig {
  template: string;
  grading: 'auto' | 'manual';
  blanks: PythonBlank[];
}
export interface AnswerQuestion {
  id: string;
  type: 'single' | 'judgment' | 'ordering' | 'python' | 'diagram';
  prompt: string;
  options: { id: string; text: string; image?: string | null }[];
  image?: string | null;
  chapter?: string | null;
  knowledge?: string | null;
  score?: number;
  earnedScore?: number;
  gradeAdjustment?: 'award' | 'exclude';
  fixedOptionOrder?: boolean;
  python?: PythonCompletionConfig;
  diagram?: DiagramPlacementConfig;
  manualGradePending?: boolean;
  correct?: QuestionResponse;
  explanation?: string;
  classAnswerStats?: { correct: number; answered: number } | null;
  cohortAnswerStats?: { correct: number; answered: number } | null;
  timeSpentMilliseconds?: number | null;
}
export function hasQuestionImage(question: AnswerQuestion): boolean {
  return Boolean(question.image || question.options.some((option) => option.image));
}
export const questionTypeLabels: Record<AnswerQuestion['type'], string> = {
  single: '单选题',
  judgment: '判断题',
  ordering: '排序题',
  python: 'Python 补全题',
  diagram: '示意图填空',
};
export interface QuestionTiming {
  activeMilliseconds: number;
  runningSince: number | null;
  clientId: string | null;
  serverNow: number;
  runningQuestionId?: string | null;
  questionMilliseconds?: Record<string, number>;
}
export interface AnswerSession {
  title?: string | null;
  displayName?: string;
  maximumScore?: number | null;
  isPublished?: boolean;
  freePractice?: boolean;
  canRestart?: boolean;
  id: string;
  revision: number;
  mode: AnswerMode;
  questions: AnswerQuestion[];
  responses: Record<string, QuestionResponse>;
  excludedOptions: Record<string, string[]>;
  markedIds: string[];
  startedAt: number;
  pausedAt: number | null;
  pausedMilliseconds: number;
  questionTiming?: QuestionTiming | null;
  deadlineAt: number | null;
  timed?: boolean;
  extensionMinutes?: number | null;
  submittedAt: number | null;
  closedByTeacher?: boolean;
  submissionReason?: 'manual' | 'timeout' | 'teacher_closed' | null;
  reviewAvailable?: boolean;
  gradingPending?: boolean;
  scoreAvailable?: boolean;
  scoreAvailableAt?: number | null;
  practiceFeedback?: PracticeFeedback | null;
  reviewAvailableAt?: number | null;
  reviewNever?: boolean;
  correctCount: number | null;
  totalScore: number | null;
  serverNow: number;
}
export function responseIsValid(
  question: AnswerQuestion,
  response: unknown,
): response is QuestionResponse {
  if (question.type === 'python')
    return (
      !!question.python &&
      Array.isArray(response) &&
      response.length === question.python.blanks.length &&
      response.every(
        (value) =>
          typeof value === 'string' &&
          value.length <= 4000 &&
          (question.python?.grading === 'manual' || !/[\r\n]/.test(value)),
      )
    );
  if (question.type === 'diagram') {
    if (
      !question.diagram ||
      !Array.isArray(response) ||
      response.length !== question.diagram.slots.length
    )
      return false;
    const allowed = new Set(question.options.map((option) => option.id));
    return response.every(
      (value) => typeof value === 'string' && (value === '' || allowed.delete(value)),
    );
  }
  if (question.type !== 'ordering')
    return (
      typeof response === 'string' && question.options.some((option) => option.id === response)
    );
  return (
    Array.isArray(response) &&
    response.length === question.options.length &&
    new Set(response).size === response.length &&
    response.every(
      (value) =>
        typeof value === 'string' && question.options.some((option) => option.id === value),
    )
  );
}
export function responseIsCorrect(
  question: AnswerQuestion,
  response: QuestionResponse | undefined,
): boolean {
  if (!responseIsValid(question, response)) return false;
  if (
    question.type === 'python' ||
    (question.type === 'diagram' && question.earnedScore !== undefined)
  )
    return (
      question.earnedScore !== undefined &&
      question.score !== undefined &&
      question.earnedScore === question.score
    );
  if (question.correct == null) return false;
  if (Array.isArray(question.correct))
    return (
      Array.isArray(response) && question.correct.every((value, index) => response[index] === value)
    );
  return response === question.correct;
}
export function formatDuration(seconds: number): string {
  const wholeSeconds = Math.max(0, Math.floor(seconds));
  return `${String(Math.floor(wholeSeconds / 60)).padStart(2, '0')}:${String(wholeSeconds % 60).padStart(2, '0')}`;
}
export function formatQuestionTime(milliseconds?: number | null): string {
  if (milliseconds == null) return '—';
  const seconds = Math.ceil(milliseconds / 1000);
  if (seconds < 60) return `${seconds} 秒`;
  const minutes = Math.floor(seconds / 60);
  return seconds % 60 ? `${minutes} 分 ${seconds % 60} 秒` : `${minutes} 分`;
}
