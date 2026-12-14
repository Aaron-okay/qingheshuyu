export type GuideStep = 'template' | 'import' | 'publish' | 'review' | 'completed' | 'dismissed';
export interface GuideProgress {
  step: GuideStep;
  courseId: string;
}

export type GuideEvent =
  | { type: 'restart' | 'dismiss' | 'template-ready' | 'previewed' | 'published' }
  | { type: 'imported'; courseId: string; count: number };

export const initialGuideProgress: GuideProgress = { step: 'template', courseId: 'unassigned' };
export const guideSteps = ['template', 'import', 'publish', 'review'] as const;
export const guideLabels = ['准备模板', '预览并导入', '组卷并预览', '核对并发布'];

export function assessmentGuideTab(step?: GuideStep) {
  if (step === 'template' || step === 'import') return 'questions';
  if (step === 'publish' || step === 'review') return 'publications';
}

export function nextGuideProgress(progress: GuideProgress, event: GuideEvent): GuideProgress {
  if (event.type === 'restart') return initialGuideProgress;
  if (progress.step === 'completed' || progress.step === 'dismissed') return progress;
  if (event.type === 'dismiss') return { ...progress, step: 'dismissed' };
  if (event.type === 'template-ready' && progress.step === 'template')
    return { ...progress, step: 'import' };
  if (
    event.type === 'imported' &&
    event.count > 0 &&
    (progress.step === 'template' || progress.step === 'import')
  )
    return { step: 'publish', courseId: event.courseId || 'unassigned' };
  if (event.type === 'previewed' && progress.step === 'publish')
    return { ...progress, step: 'review' };
  if (event.type === 'published') return { ...progress, step: 'completed' };
  return progress;
}
