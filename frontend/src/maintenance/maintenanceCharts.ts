import type { AssessmentChartOption } from '../assessment/analysisCharts';

export interface AnswerCounts {
  total: number;
  errors: number;
  conflicts: number;
  rejected: number;
  slow: number;
}
export type AnswerWindow = { save: AnswerCounts; submit: AnswerCounts };
export type TrafficPoint = { startAt: string; save: number | null; submit: number | null };
export type DailyOperationCount = { date: string; count: number };
export type TrafficWindow = 'recent' | 'daily';

const ink = '#24362e';
const muted = '#5b6b63';
const line = '#d9e5db';
const forest = '#2c6555';
const slate = '#587889';
const clay = '#a06344';
const time = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
});

const base = {
  animation: false,
  grid: { top: 18, right: 14, bottom: 30, left: 52 },
  tooltip: {
    trigger: 'axis',
    renderMode: 'richText',
    confine: true,
    valueFormatter: (value: unknown) => (value == null ? '未采集' : `${value} 次`),
    backgroundColor: '#fffefa',
    borderColor: line,
    textStyle: { color: ink },
  },
} satisfies AssessmentChartOption;

const countAxis = {
  type: 'value',
  min: 0,
  minInterval: 1,
  splitNumber: 4,
  axisLabel: { color: muted, fontSize: 11 },
  splitLine: { lineStyle: { color: line, type: 'dashed' } },
} as const;

function categories(labels: string[]) {
  return {
    type: 'category' as const,
    data: labels,
    axisTick: { show: false },
    axisLine: { lineStyle: { color: line } },
    axisLabel: { color: muted, fontSize: 11, hideOverlap: true },
  };
}

export function answerTrafficChart(points: TrafficPoint[]): AssessmentChartOption {
  return {
    ...base,
    xAxis: {
      ...categories(points.map(({ startAt }) => time.format(new Date(startAt)))),
      boundaryGap: false,
    },
    yAxis: countAxis,
    series: [
      {
        name: '保存答案',
        type: 'line',
        data: points.map(({ save }) => save),
        symbolSize: 5,
        itemStyle: { color: forest },
        lineStyle: { width: 2 },
      },
      {
        name: '交卷',
        type: 'line',
        data: points.map(({ submit }) => submit),
        symbol: 'diamond',
        symbolSize: 6,
        itemStyle: { color: slate },
        lineStyle: { width: 2, type: 'dashed' },
      },
    ],
  };
}

export function answerIssueChart(window: AnswerWindow): AssessmentChartOption {
  const measures = [
    { title: '服务端错误', key: 'errors' },
    { title: '状态冲突', key: 'conflicts' },
    { title: '其他拒绝', key: 'rejected' },
    { title: '慢请求', key: 'slow' },
  ] as const;
  return {
    ...base,
    tooltip: { ...base.tooltip, axisPointer: { type: 'shadow' } },
    xAxis: categories(measures.map(({ title }) => title)),
    yAxis: countAxis,
    series: [
      {
        name: '保存答案',
        type: 'bar',
        data: measures.map(({ key }) => window.save[key]),
        barMaxWidth: 24,
        itemStyle: { color: forest, borderRadius: [4, 4, 0, 0] },
      },
      {
        name: '交卷',
        type: 'bar',
        data: measures.map(({ key }) => window.submit[key]),
        barMaxWidth: 24,
        itemStyle: { color: slate, borderRadius: [4, 4, 0, 0] },
      },
    ],
  };
}

export function operationDailyChart(points: DailyOperationCount[]): AssessmentChartOption {
  return {
    ...base,
    tooltip: { ...base.tooltip, axisPointer: { type: 'shadow' } },
    grid: { ...base.grid, top: 12 },
    xAxis: categories(points.map(({ date }) => date.slice(5))),
    yAxis: countAxis,
    series: [
      {
        type: 'bar',
        name: '已完成操作',
        data: points.map(({ count }) => count),
        barMaxWidth: 24,
        itemStyle: { color: clay, borderRadius: [3, 3, 0, 0] },
      },
    ],
  };
}
