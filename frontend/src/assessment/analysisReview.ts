import type { AnalysisQuestion, QuestionCount } from './analysisCharts';

export interface AnalysisTopic {
  key: string;
  label: string;
  chapter: string;
  tagged: boolean;
  questionIndexes: number[];
  correct: number;
  wrong: number;
  unanswered: number;
}

export function topicAttempts(topic: AnalysisTopic) {
  return topic.correct + topic.wrong + topic.unanswered;
}

export function summarizeTopics(questions: AnalysisQuestion[], counts: QuestionCount[]) {
  const topics = new Map<string, AnalysisTopic>();
  questions.forEach((question, index) => {
    const chapter = question.chapter?.trim() ?? '';
    const knowledge = question.knowledge?.trim() ?? '';
    const key = JSON.stringify([chapter, knowledge]);
    let topic = topics.get(key);
    if (!topic) {
      topic = {
        key,
        label: knowledge || chapter || '未标注',
        chapter: knowledge && knowledge !== chapter ? chapter : '',
        tagged: Boolean(knowledge || chapter),
        questionIndexes: [],
        correct: 0,
        wrong: 0,
        unanswered: 0,
      };
      topics.set(key, topic);
    }
    const count = counts[index];
    topic.questionIndexes.push(index);
    topic.correct += count?.correct ?? 0;
    topic.wrong += count?.wrong ?? 0;
    topic.unanswered += count?.unanswered ?? 0;
  });
  return [...topics.values()].sort(
    (left, right) =>
      Number(right.tagged) - Number(left.tagged) ||
      right.wrong / Math.max(1, topicAttempts(right)) -
        left.wrong / Math.max(1, topicAttempts(left)) ||
      right.wrong - left.wrong ||
      left.questionIndexes[0] - right.questionIndexes[0],
  );
}
