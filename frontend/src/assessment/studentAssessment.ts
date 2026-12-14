import type { Publication } from './managementTypes';

export type AssessmentKind = 'all' | 'practice' | 'exam' | 'correction' | 'makeup';

export const assessmentKinds = [
  ['all', '全部'],
  ['practice', '练习'],
  ['exam', '考试'],
  ['correction', '订正'],
  ['makeup', '补测'],
] as const;

export function assessmentKind(
  task: Pick<Publication, 'mode' | 'purpose'>,
): Exclude<AssessmentKind, 'all'> {
  return task.purpose === 'makeup' || task.purpose === 'correction' ? task.purpose : task.mode;
}

export function assessmentKindLabel(task: Pick<Publication, 'mode' | 'purpose'>) {
  return { practice: '练习', exam: '考试', correction: '订正练习', makeup: '补测' }[
    assessmentKind(task)
  ];
}

export type StudentTask = Publication & {
  latest_attempt_id?: string | null;
  attempt_deadline_at?: string | null;
  server_now?: string;
  score_available?: number;
  grading_pending?: number | boolean;
  review_available?: number;
  submitted_at?: string | null;
  score_released_at?: string | null;
  answered_count?: number | null;
  leaderboard_available?: number;
};

export interface AssessmentLeaderboardRow {
  key: string;
  name: string;
  position: number;
  score: number;
  mine: boolean;
  shared: boolean;
}

export interface AssessmentLeaderboard {
  title: string;
  className: string;
  maximumScore: number;
  ownTime: number | null;
  rows: AssessmentLeaderboardRow[];
  rivals: { key: string; relation: 'before' | 'after'; points: number; timeDelta: number | null }[];
}

export function studentSubmissionLabel(task: StudentTask) {
  if (task.grading_pending) return '已交卷 · 待教师批改';
  if (task.score_available) return '成绩已开放';
  if (
    task.mode === 'practice' &&
    task.practice_feedback &&
    !['score_and_explanation', 'score_only'].includes(task.practice_feedback)
  )
    return '已交卷 · 不公布分数';
  return '已交卷 · 待公布';
}

export function studentScoreOverview(tasks: StudentTask[], now: number) {
  const { pending, upcoming, expired } = studentTaskSchedule(tasks, now);
  let awaiting = 0,
    grading = 0,
    released = 0,
    noScore = 0;
  for (const task of tasks) {
    if (task.attempt_status !== 'submitted') continue;
    if (task.grading_pending) grading++;
    else if (task.score_available) released++;
    else if (
      task.mode === 'practice' &&
      task.practice_feedback &&
      !['score_and_explanation', 'score_only'].includes(task.practice_feedback)
    )
      noScore++;
    else awaiting++;
  }
  return {
    pending: pending.length,
    upcoming: upcoming.length,
    expired: expired.length,
    awaiting,
    grading,
    released,
    noScore,
  };
}

export function studentTaskDeadline(task: StudentTask): number {
  const closes = Date.parse(task.closes_at);
  const individual = Date.parse(task.attempt_deadline_at ?? '');
  return task.attempt_status === 'in_progress' && Number.isFinite(individual) ? individual : closes;
}

export function studentTaskSchedule(
  tasks: StudentTask[],
  now: number,
  kind: AssessmentKind = 'all',
) {
  const pending: StudentTask[] = [],
    upcoming: StudentTask[] = [],
    expired: StudentTask[] = [];
  for (const task of tasks) {
    if (task.attempt_status === 'submitted' || (kind !== 'all' && assessmentKind(task) !== kind))
      continue;
    const opens = Date.parse(task.opens_at);
    const closes = studentTaskDeadline(task);
    if (task.status === 'closed' || (Number.isFinite(closes) && closes <= now)) expired.push(task);
    else if (Number.isFinite(opens) && Number.isFinite(closes))
      (opens <= now ? pending : upcoming).push(task);
  }
  const priority = (task: StudentTask) =>
    (task.mode === 'exam' ? 0 : 2) + (task.attempt_status === 'in_progress' ? 0 : 1);
  pending.sort(
    (first, second) =>
      priority(first) - priority(second) ||
      studentTaskDeadline(first) - studentTaskDeadline(second),
  );
  upcoming.sort((first, second) => Date.parse(first.opens_at) - Date.parse(second.opens_at));
  return { pending, upcoming, expired };
}

export function currentStudentExam(tasks: StudentTask[], now: number): StudentTask | undefined {
  return tasks
    .filter(
      (task) =>
        task.mode === 'exam' &&
        task.status !== 'closed' &&
        task.attempt_status === 'in_progress' &&
        Date.parse(task.attempt_deadline_at ?? '') > now,
    )
    .sort((left, right) => studentTaskDeadline(left) - studentTaskDeadline(right))[0];
}

export function nextStudentStep(tasks: StudentTask[], now: number, seenScores: string[]) {
  const exam = currentStudentExam(tasks, now);
  if (exam) return { kind: 'exam' as const, task: exam };
  const score = latestStudentScore(tasks, now, seenScores);
  if (score?.isNew) return { kind: 'score' as const, ...score };
}

export function featuredStudentTask(tasks: StudentTask[], now: number) {
  const currentExam = currentStudentExam(tasks, now);
  const { pending } = studentTaskSchedule(tasks, now);
  return currentExam ?? pending.find((task) => task.attempt_status === 'in_progress') ?? pending[0];
}

export function latestStudentScore(tasks: StudentTask[], now: number, seenScores: string[]) {
  const available = tasks
    .flatMap((task) => {
      const attemptId = task.latest_attempt_id;
      const releasedAt = Date.parse(task.score_released_at ?? task.submitted_at ?? '');
      if (
        !attemptId ||
        !task.score_available ||
        task.attempt_status !== 'submitted' ||
        !(releasedAt <= now)
      )
        return [];
      return [{ task, attemptId, releasedAt }];
    })
    .sort((left, right) => right.releasedAt - left.releasedAt);
  const unread = available.find(
    (score) =>
      score.releasedAt > now - 7 * 24 * 60 * 60 * 1000 && !seenScores.includes(score.attemptId),
  );
  const score = unread ?? available[0];
  return score ? { ...score, isNew: Boolean(unread) } : undefined;
}

export type StudentScoreCard = NonNullable<ReturnType<typeof latestStudentScore>>;

export interface StudentResult {
  id: string;
  publication_id: string;
  title: string;
  mode: Publication['mode'];
  purpose: Publication['purpose'];
  class_name: string;
  submitted_at: string;
  maximum_score: number;
  practice_feedback?: Publication['practice_feedback'];
  question_count: number;
  review_available: number;
  grading_pending?: number | boolean;
  score_available?: number;
  score_available_at?: string | null;
  official_score?: number;
  review_available_at: string | null;
  review_never?: number;
  total_score: number | null;
  correct_count: number | null;
  active_milliseconds: number | null;
}

export type StudentTrendPoint = Pick<
  StudentResult,
  'id' | 'title' | 'submitted_at' | 'total_score' | 'maximum_score'
>;

export interface StudentResultsPage {
  records: StudentResult[];
  trend: StudentTrendPoint[];
  page: number;
  pageSize: number;
  total: number;
}

export interface StudentClassComparison {
  title: string;
  className: string;
  myScore: number;
  maximumScore: number;
  averageScore: number | null;
  submitted: number;
  roster: number;
  minimumSample: number;
  bands: number[];
  rank?: StudentClassComparison['practiceRank'];
  practiceRank?: {
    position: number;
    participants: number;
    shared: boolean;
    bestScore: number;
    activeMilliseconds: number | null;
  } | null;
  reviewSuggestions?: {
    chapter: string;
    correct: number;
    total: number;
    questionKey: string;
  }[];
}
