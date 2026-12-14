export type GradeThresholds = { pass: number; excellent: number; top: number };
export const defaultGradeThresholds: GradeThresholds = { pass: 60, excellent: 80, top: 100 };

export function validGradeThresholds({ pass, excellent, top }: GradeThresholds) {
  return (
    [pass, excellent, top].every(Number.isInteger) &&
    pass >= 1 &&
    pass < excellent &&
    excellent < top &&
    top <= 100
  );
}

export function summarizeGrades(
  scores: readonly (number | null)[],
  maximumScore: number,
  thresholds: GradeThresholds,
) {
  const counts = { below: 0, passed: 0, excellent: 0, top: 0 };
  for (const score of scores) {
    if (score === null || !Number.isFinite(score) || maximumScore <= 0) continue;
    const scaled = score * 100;
    if (scaled >= maximumScore * thresholds.top) counts.top++;
    else if (scaled >= maximumScore * thresholds.excellent) counts.excellent++;
    else if (scaled >= maximumScore * thresholds.pass) counts.passed++;
    else counts.below++;
  }
  return { counts, total: counts.below + counts.passed + counts.excellent + counts.top };
}
