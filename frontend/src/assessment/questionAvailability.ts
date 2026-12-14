export interface QuestionAvailability {
  type: string;
  difficulty: number | null;
  count: number;
}

export function availableQuestionCount(
  rows: QuestionAvailability[],
  types: string[],
  difficulty: number,
) {
  return rows
    .filter((row) => types.includes(row.type) && (!difficulty || row.difficulty === difficulty))
    .reduce((total, row) => total + row.count, 0);
}
