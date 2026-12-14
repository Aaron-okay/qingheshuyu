import type { BarSeriesOption, LineSeriesOption, PieSeriesOption } from 'echarts/charts';
import type {
  GridComponentOption,
  LegendComponentOption,
  TooltipComponentOption,
} from 'echarts/components';
import type { ComposeOption } from 'echarts/core';
import type { AnswerQuestion } from './answerModel';
import type { AnalysisTopic } from './analysisReview';
import type { GradeThresholds } from './gradeThresholds';

export type AssessmentChartOption = ComposeOption<
  | BarSeriesOption
  | LineSeriesOption
  | PieSeriesOption
  | GridComponentOption
  | LegendComponentOption
  | TooltipComponentOption
>;

export interface QuestionCount {
  correct: number;
  wrong: number;
  unanswered: number;
  optionCounts: number[];
}

export interface AnalysisQuestion
  extends Pick<AnswerQuestion, 'id' | 'type' | 'prompt' | 'image' | 'options'> {
  points: number;
  correctOptionId: string | null;
  chapter?: string | null;
  knowledge?: string | null;
}

export interface AnalysisStudent {
  studentId: string;
  outcomes?: string;
  name: string;
  studentNo: string;
  status: 'submitted' | 'grading_pending' | 'in_progress' | 'not_started' | 'closed';
  attemptId: string | null;
  score: number | null;
  scoreBand: number | null;
  correct: number;
  wrong: number;
  unanswered: number;
}

export interface AssessmentAnalysisReport {
  title: string;
  className: string;
  attemptBasis: 'first' | 'latest';
  maximumScore: number;
  submitted: number;
  inProgress: number;
  notStarted: number;
  closedWithoutSubmission: number;
  averageScore: number | null;
  gradeThresholds?: GradeThresholds;
  questions: AnalysisQuestion[];
  questionCounts: QuestionCount[];
  scoreBands: { count: number; questions: QuestionCount[] }[];
  students: AnalysisStudent[];
  comparison?: { students: number; beforeCorrect: number[]; afterCorrect: number[] } | null;
}

export const scoreBandLabels = ['<60%', '60–<70%', '70–<80%', '80–<90%', '90–100%'];

const studentChartPalette = {
  ink: '#242b48',
  muted: '#586480',
  grid: '#e7ebf4',
  positive: '#5a52c5',
  incorrect: '#ebba78',
  blank: '#ccd5ea',
  idle: '#b5bde8',
};

type ChartPalette = typeof studentChartPalette;

export const fieldnotesChartPalette: ChartPalette = {
  ink: '#24342c',
  muted: '#646a5e',
  grid: '#e9e4d9',
  positive: '#5c7862',
  incorrect: '#b97d53',
  blank: '#ddd5c5',
  idle: '#c7d2c4',
};

const outcomes = (colors: ChartPalette) =>
  [
    { key: 'correct', name: '答对', color: colors.positive, label: '#fff' },
    { key: 'wrong', name: '答错', color: colors.incorrect, label: '#201a12' },
    { key: 'unanswered', name: '未答', color: colors.blank, label: colors.ink },
  ] as const;

const baseChart = (colors: ChartPalette) =>
  ({
    animation: false,
    tooltip: {
      trigger: 'axis',
      confine: true,
      renderMode: 'richText',
      axisPointer: { type: 'shadow' },
      valueFormatter: (value: unknown) => `${value} 人`,
      backgroundColor: '#fdfcf8',
      borderColor: colors.grid,
      textStyle: { color: colors.ink },
    },
  }) satisfies AssessmentChartOption;

export function knowledgeChart(topics: AnalysisTopic[]): AssessmentChartOption {
  const colors = fieldnotesChartPalette;
  const base = baseChart(colors);
  return {
    ...base,
    grid: { left: 14, right: 17, top: 3, bottom: 22 },
    xAxis: {
      type: 'value',
      min: 0,
      max: 100,
      interval: 25,
      axisLabel: { color: colors.muted, fontSize: 10, formatter: '{value}%' },
      axisLine: { show: false },
      axisTick: { show: false },
      splitLine: { lineStyle: { color: colors.grid, type: 'dashed' } },
    },
    yAxis: {
      ...categories(
        topics.map((topic) => (topic.chapter ? `${topic.label} · ${topic.chapter}` : topic.label)),
        true,
        colors,
      ),
      axisLabel: { show: false },
    },
    tooltip: { ...base.tooltip, valueFormatter: (value) => `${Number(value).toFixed(1)}%` },
    series: outcomes(colors).map(
      (outcome): BarSeriesOption => ({
        type: 'bar',
        name: outcome.name,
        stack: 'knowledge',
        barWidth: 13,
        itemStyle: {
          color: outcome.color,
          borderRadius:
            outcome.key === 'correct'
              ? [3, 0, 0, 3]
              : outcome.key === 'unanswered'
                ? [0, 3, 3, 0]
                : 0,
        },
        data: topics.map((topic) => ({
          value:
            (topic[outcome.key] / Math.max(1, topic.correct + topic.wrong + topic.unanswered)) *
            100,
        })),
      }),
    ),
  };
}

function countAxis(limit: number, colors: ChartPalette) {
  const interval = Math.max(1, Math.ceil(limit / 4));
  return {
    type: 'value' as const,
    min: 0,
    interval,
    max: Math.ceil(Math.max(1, limit) / interval) * interval,
    name: '人',
    nameTextStyle: { color: colors.muted },
    axisLine: { show: false },
    axisLabel: { color: colors.muted, fontSize: 11 },
    splitLine: { lineStyle: { color: colors.grid } },
  };
}

function categories(data: string[], inverse: boolean, colors: ChartPalette) {
  return {
    type: 'category' as const,
    inverse,
    data,
    axisTick: { show: false },
    axisLine: { show: false },
    axisLabel: { color: colors.ink, fontSize: 11, interval: 0 },
  };
}

export function scoreChart(
  counts: number[],
  selected: number | null,
  colors: ChartPalette = studentChartPalette,
): AssessmentChartOption {
  return {
    ...baseChart(colors),
    grid: { left: 34, right: 15, top: 26, bottom: 28 },
    xAxis: categories(scoreBandLabels, false, colors),
    yAxis: countAxis(Math.max(0, ...counts) + 2, colors),
    series: [
      {
        type: 'bar',
        name: '成绩人数',
        barMaxWidth: 46,
        label: { show: true, position: 'top', color: colors.ink },
        data: counts.map((value, index) => ({
          value,
          itemStyle: {
            color: selected === null || selected === index ? colors.positive : colors.idle,
            borderRadius: [6, 6, 0, 0],
          },
        })),
      },
    ],
  };
}

export function questionChart(
  questions: (QuestionCount & { number: number })[],
  studentCount: number,
  selectedQuestion: number,
): AssessmentChartOption {
  const colors = fieldnotesChartPalette;
  return {
    ...baseChart(colors),
    grid: { left: 53, right: 32, top: 30, bottom: 27 },
    legend: {
      top: 0,
      left: 0,
      itemWidth: 11,
      itemHeight: 8,
      icon: 'roundRect',
      textStyle: { color: colors.muted },
    },
    xAxis: countAxis(studentCount, colors),
    yAxis: {
      ...categories(
        questions.map(({ number }) => `第 ${number} 题`),
        true,
        colors,
      ),
      axisLabel: {
        fontSize: 11,
        interval: 0,
        fontWeight: 500,
        color: (_, index) =>
          index !== undefined && questions[index]?.number === selectedQuestion
            ? colors.positive
            : colors.ink,
      },
    },
    series: outcomes(colors).map(({ key, name, color, label }) => ({
      type: 'bar',
      name,
      stack: 'answers',
      barMaxWidth: 20,
      itemStyle: { color },
      label: {
        show: true,
        position: 'inside',
        color: label,
        formatter: ({ value }) =>
          typeof value === 'number' && value >= Math.max(2, studentCount * 0.12)
            ? String(value)
            : '',
      },
      data: questions.map((question) => question[key]),
    })),
  };
}

export function mostSelectedWrongOption(question: AnalysisQuestion, counts: QuestionCount): number {
  return counts.optionCounts.reduce(
    (leading, count, index) =>
      question.options[index].id !== question.correctOptionId &&
      count > (leading < 0 ? 0 : counts.optionCounts[leading])
        ? index
        : leading,
    -1,
  );
}

export function optionChart(
  question: AnalysisQuestion,
  counts: QuestionCount,
): AssessmentChartOption {
  const colors = fieldnotesChartPalette;
  const mostSelectedWrong = mostSelectedWrongOption(question, counts);
  const options =
    question.type === 'ordering' || question.type === 'python' || question.type === 'diagram'
      ? outcomes(colors).map(({ name, color, key }) => ({
          name: question.type === 'diagram' && key === 'wrong' ? '未全对' : name,
          color,
          value: counts[key],
        }))
      : question.options.map((option, index) => ({
          name: `选项 ${index + 1}${option.id === question.correctOptionId ? '（正确）' : ''}`,
          color:
            option.id === question.correctOptionId
              ? colors.positive
              : index === mostSelectedWrong
                ? colors.incorrect
                : colors.idle,
          value: counts.optionCounts[index],
        }));
  return {
    ...baseChart(colors),
    grid: { left: 89, right: 31, top: 8, bottom: 27 },
    xAxis: countAxis(Math.max(0, ...options.map(({ value }) => value)) + 1, colors),
    yAxis: categories(
      options.map(({ name }) => name),
      true,
      colors,
    ),
    series: [
      {
        type: 'bar',
        name: '人数',
        barMaxWidth: 18,
        label: { show: true, position: 'right', color: colors.ink },
        data: options.map(({ value, color }) => ({
          value,
          itemStyle: { color, borderRadius: [0, 4, 4, 0] },
        })),
      },
    ],
  };
}
