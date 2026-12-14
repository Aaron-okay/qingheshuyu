import { computed, inject, provide, ref, watch, type InjectionKey } from 'vue';
import { request } from '../api';
import { appState } from '../store';
import { assessmentSpotlightAvailable as spotlightAvailable } from './useAssessmentSpotlight';
import {
  initialGuideProgress,
  nextGuideProgress,
  type GuideEvent,
  type GuideProgress,
} from './assessmentGuide';

const preferencePath = '/preferences/assessment-guide';
const guideKey: InjectionKey<ReturnType<typeof provideAssessmentGuide>> = Symbol('assessmentGuide');

export function provideAssessmentGuide() {
  const teacherId = computed(() => {
    const user = appState.user;
    return user?.role === 'teacher' && !user.mustChangePassword ? String(user.id) : '';
  });
  const progress = ref<GuideProgress>();
  const saveError = ref(false);
  const spotlightEnabled = ref(false);
  const spotlightRevision = ref(0);
  const active = computed(
    () =>
      !!teacherId.value &&
      !!progress.value &&
      progress.value.step !== 'completed' &&
      progress.value.step !== 'dismissed',
  );
  let accountVersion = 0;
  let pendingWrite = Promise.resolve();
  let writeNumber = 0;

  watch(
    teacherId,
    async (id) => {
      const version = ++accountVersion;
      pendingWrite = Promise.resolve();
      progress.value = undefined;
      saveError.value = false;
      spotlightEnabled.value = false;
      if (!id) return;
      try {
        const stored = await request<GuideProgress>(preferencePath);
        if (version === accountVersion && !progress.value) progress.value = stored;
      } catch {
        // A preference failure must not block the teacher workspace or interrupt assessment work.
      }
    },
    { immediate: true },
  );

  function persist(next: GuideProgress) {
    const version = accountVersion;
    const actor = teacherId.value;
    const number = ++writeNumber;
    saveError.value = false;
    pendingWrite = pendingWrite.then(async () => {
      if (version !== accountVersion || !actor || teacherId.value !== actor) return;
      try {
        await request<GuideProgress>(preferencePath, 'PUT', next);
      } catch {
        if (version === accountVersion && number === writeNumber) saveError.value = true;
      }
    });
  }

  function advance(event: GuideEvent) {
    if (!teacherId.value || (!progress.value && event.type !== 'restart')) return;
    const current = progress.value ?? initialGuideProgress;
    const next = nextGuideProgress(current, event);
    if (progress.value === next) return;
    progress.value = next;
    if (!active.value) spotlightEnabled.value = false;
    persist(next);
  }

  function retry() {
    if (teacherId.value && progress.value) persist(progress.value);
  }

  function showSpotlight() {
    if (!spotlightAvailable || !active.value) return;
    spotlightEnabled.value = true;
    spotlightRevision.value++;
  }

  function pauseSpotlight() {
    spotlightEnabled.value = false;
  }

  const guide = {
    teacherId,
    progress,
    active,
    saveError,
    advance,
    retry,
    spotlightEnabled,
    spotlightAvailable,
    spotlightRevision,
    showSpotlight,
    pauseSpotlight,
  };
  provide(guideKey, guide);
  return guide;
}

export function useAssessmentGuide() {
  const guide = inject(guideKey);
  if (!guide) throw new Error('Assessment guide is not provided');
  return guide;
}
