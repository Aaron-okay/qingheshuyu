import type { AnalysisStudent, QuestionCount } from './analysisCharts';

export interface ClassAnalysisComparison {
  title: string;
  attemptBasis: 'first' | 'latest';
  minimumSample: number;
  limited: boolean;
  topics: { label: string; chapter: string; questionCount: number }[];
  classes: {
    publicationId: string;
    className: string;
    assigned: number;
    submitted: number;
    averagePercent: number | null;
    topics: Omit<QuestionCount, 'optionCounts'>[];
  }[];
}

export interface FollowupPractice {
  publicationId: string;
  title: string;
  purpose: string;
  mode: 'practice' | 'exam';
  opensAt: string;
  submittedAt: string | null;
  status: AnalysisStudent['status'];
  attemptId: string | null;
  score: number | null;
  maximumScore: number;
  correct: number | null;
  wrong: number | null;
  unanswered: number | null;
  stillWrong: number | null;
}

export interface AnalysisFollowup {
  name: string;
  studentNo: string;
  className: string;
  matchedByTopic: boolean;
  history: FollowupPractice[];
  repeatedTopics: { label: string; chapter: string; tasks: number; wrong: number }[];
}

export function ratioText(value: number, total: number) {
  return total > 0 ? `${((100 * value) / total).toFixed(1)}%` : '—';
}
