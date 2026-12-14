import type { Ref } from 'vue';
import type { AssessmentSpotlight } from './assessmentSpotlight';

// The public build uses the built-in inline guide and needs no Intro.js.
export const assessmentSpotlightAvailable = false;
export function useAssessmentSpotlight(
  _target: Readonly<Ref<AssessmentSpotlight | undefined>>,
  _revision: Readonly<Ref<number>>,
  _pause: () => void,
) {}
