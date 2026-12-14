import type {
  AnswerQuestion,
  ExamReviewRelease,
  ExamScoreRelease,
  PracticeFeedback,
} from './answerModel';
export interface BankQuestion {
  id: string;
  owner_id: string;
  course_id?: string | null;
  shared_to_course?: number;
  grade: string;
  chapter: string;
  knowledge: string;
  difficulty: number;
  revision: number;
  body: AnswerQuestion & { correct: string | string[]; explanation: string; score: number };
}
export interface Publication {
  id: string;
  title: string;
  mode: 'practice' | 'exam';
  class_id?: string;
  class_name: string;
  class_grade?: string | null;
  chapters?: string[];
  knowledge_points?: string[];
  paper_editable?: boolean | number;
  opens_at: string;
  closes_at: string;
  duration_minutes: number;
  question_count: number;
  maximum_score: number;
  status: string;
  purpose?: 'regular' | 'correction' | 'makeup';
  source_title?: string | null;
  source_publication_id?: string | null;
  publication_batch_id?: string | null;
  paper_version?: string | null;
  created_at?: string;
  answer_release?: 'on_submit' | 'after_close';
  exam_score_release?: ExamScoreRelease | null;
  exam_review_release?: ExamReviewRelease | null;
  exam_scores_released_at?: string | null;
  exam_review_released_at?: string | null;
  exam_review_block?: string | null;
  exam_grade_check_required?: boolean | number;
  exam_grades_verified_at?: string | null;
  effective_closes_at?: string;
  scores_open?: number | boolean;
  review_open?: number | boolean;
  practice_feedback?: PracticeFeedback;
  leaderboard_enabled?: number;
  student_count?: number;
  started_count?: number;
  submitted_count?: number;
  working_count?: number;
  attempt_status?: string;
  total_score?: number | null;
}
export interface AssessmentCloseReceipt {
  publicationId: string;
  countedAt: string;
  counts: {
    submitted: number;
    unsubmitted: number;
    notStarted: number;
    settling: number;
  };
  unsubmittedStudentIds: string[];
}
export interface AssessmentRecord {
  id: string;
  student_id: string;
  active_milliseconds: number | null;
  publication_id: string;
  title: string;
  class_name: string;
  class_id: string;
  student_name: string;
  student_no: string;
  mode: string;
  status: string;
  purpose?: Publication['purpose'];
  source_title?: string | null;
  submission_reason?: 'manual' | 'timeout' | 'teacher_closed' | null;
  started_at: string;
  submitted_at: string | null;
  total_score: number | null;
  correct_count: number | null;
  question_count: number;
  maximum_score: number;
  teacher_marked: number;
  teacher_note: string | null;
  note_revision: number;
}
export const submissionReasonLabel = (value: AssessmentRecord['submission_reason']) =>
  value
    ? { manual: '主动交卷', timeout: '到时自动交卷', teacher_closed: '教师结束任务' }[value]
    : '—';
export interface PaperDraft {
  id: string;
  title: string;
  mode: 'practice' | 'exam';
  duration_minutes: number;
  answer_release: 'on_submit' | 'after_close';
  exam_score_release?: ExamScoreRelease | null;
  exam_review_release?: ExamReviewRelease | null;
  exam_grade_check_required?: boolean | number;
  practice_feedback?: PracticeFeedback;
  gradeThresholds?: import('./gradeThresholds').GradeThresholds;
  question_count: number;
  maximum_score: number;
  revision: number;
}
export const questionTypeLabel = (type: string) =>
  ({
    single: '单选',
    judgment: '判断',
    ordering: '排序',
    python: 'Python 补全',
    diagram: '示意图填空',
  })[type] || type;
export const assessmentTime = (value: string | null) =>
  value
    ? new Intl.DateTimeFormat('zh-CN', {
        timeZone: 'Asia/Shanghai',
        month: '2-digit',
        day: '2-digit',
        hour: '2-digit',
        minute: '2-digit',
        hour12: false,
      }).format(new Date(value))
    : '—';
