import { availableQuestionCount, type QuestionAvailability } from './questionAvailability.ts';

export type SmartPracticeSourceState =
  | 'ready'
  | 'resumable'
  | 'no_assigned_practice'
  | 'awaiting_end'
  | 'feedback_not_open'
  | 'no_eligible_questions';

const sourceGuidance: Partial<
  Record<SmartPracticeSourceState, { title: string; description: string }>
> = {
  no_assigned_practice: {
    title: '本班还没有可用的练习题源',
    description: '请老师先发布普通练习。练习结束并开放分数和解析后，这里才能出题。',
  },
  awaiting_end: {
    title: '练习还没结束',
    description: '等已分配的练习结束后，再回这里刷新题源。',
  },
  feedback_not_open: {
    title: '本班练习未开放分数和解析',
    description: '仅开放答案或解析的练习不能作为题源。可请老师确认练习的反馈设置。',
  },
  no_eligible_questions: {
    title: '已结束的练习里没有可用题目',
    description: '智能练习只使用可用的单选、判断和排序题。调整筛选不会增加题目，可请老师补充练习。',
  },
};

export function smartPracticeGuidance(
  rows: QuestionAvailability[],
  selectedTypes: string[],
  allTypes: string[],
  difficulty: number,
  count: number | '',
  sourceState?: SmartPracticeSourceState,
) {
  const available = availableQuestionCount(rows, selectedTypes, difficulty);
  const total = availableQuestionCount(rows, allTypes, 0);
  if (!total) {
    return {
      available,
      total,
      title: (sourceState && sourceGuidance[sourceState]?.title) || '暂时没有可用题目',
      description:
        (sourceState && sourceGuidance[sourceState]?.description) ||
        '可以稍后刷新题源，或请老师确认练习是否结束并开放了分数和解析。',
      canRelax: false,
      canReset: false,
      canReduce: false,
    };
  }
  const canReduce = typeof count === 'number' && available > 0 && count > available;
  const canRelax = !!difficulty && availableQuestionCount(rows, selectedTypes, 0) > available;
  return {
    available,
    total,
    canReduce,
    canRelax,
    canReset: total > available && (selectedTypes.length !== allTypes.length || !!difficulty),
    title: !selectedTypes.length
      ? '请至少选择一种题型'
      : !available
        ? '所选题型或难度没有匹配的题目'
        : canReduce
          ? `当前条件只有 ${available} 道题，还差 ${Number(count) - available} 道`
          : `当前条件可用 ${available} 道题`,
    description: !selectedTypes.length
      ? '勾选题型后，会立即显示可用题量。'
      : !available
        ? `题源共有 ${total} 道题。可放宽条件重新查看。`
        : '',
  };
}
