import type { AnswerQuestion } from './answerModel';
import { questionTypeLabels } from './answerModel';

export type AnswerProgressEntry = {
  question: AnswerQuestion;
  index: number;
  outcome: 'correct' | 'incorrect' | 'unanswered';
};

export type KnowledgeProgress = {
  label: string;
  entries: AnswerProgressEntry[];
  directEntries: AnswerProgressEntry[];
  children: KnowledgeProgress[];
};

export function groupKnowledgeProgress(entries: AnswerProgressEntry[]) {
  const root: KnowledgeProgress = { label: '', entries: [], directEntries: [], children: [] };
  for (const entry of entries) {
    let parent = root;
    const parts = (entry.question.knowledge ?? '')
      .split(/\s*(?:[>＞›→])\s*|\s+\/\s+/)
      .map((part) => part.trim())
      .filter(Boolean)
      .slice(0, 6);
    for (const part of parts) {
      let node = parent.children.find((child) => child.label === part);
      if (!node) {
        node = { label: part, entries: [], directEntries: [], children: [] };
        parent.children.push(node);
      }
      node.entries.push(entry);
      parent = node;
    }
    parent.directEntries.push(entry);
  }
  return root;
}

export function groupAnswerProgress(entries: AnswerProgressEntry[]) {
  const groups = new Map<string, { label: string; entries: AnswerProgressEntry[] }>();
  for (const entry of entries) {
    const chapter = entry.question.chapter?.trim();
    const key = chapter ? `chapter:${chapter}` : `type:${entry.question.type}`;
    const group = groups.get(key) ?? {
      label: chapter || questionTypeLabels[entry.question.type],
      entries: [],
    };
    group.entries.push(entry);
    groups.set(key, group);
  }
  return Array.from(groups, ([key, group]) => ({ key, ...group }));
}

export function answerProgressStats(
  entries: AnswerProgressEntry[],
  times: Record<string, number>,
  graded: boolean,
) {
  const total = entries.length;
  const unanswered = entries.filter((entry) => entry.outcome === 'unanswered').length;
  const correct = graded ? entries.filter((entry) => entry.outcome === 'correct').length : 0;
  const milliseconds = entries.reduce(
    (sum, entry) => sum + (times[entry.question.id] ?? entry.question.timeSpentMilliseconds ?? 0),
    0,
  );
  return {
    total,
    unanswered,
    answered: total - unanswered,
    correct,
    accuracy: total ? Math.round((100 * correct) / total) : 0,
    seconds: Math.floor(milliseconds / 1000),
  };
}

export function overviewDuration(seconds: number) {
  if (seconds < 60) return `${seconds}秒`;
  return `${Math.floor(seconds / 60)}分${seconds % 60}秒`;
}
