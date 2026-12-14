import { computed, onMounted, onUnmounted, ref, type Ref } from 'vue';
import { request, SessionExpiredError } from '../api';
import {
  responseIsValid,
  type AnswerMode,
  type AnswerSession,
  type QuestionResponse,
  type QuestionTiming,
} from './answerModel';

interface AnswerChange {
  questionId: string;
  response: QuestionResponse | undefined;
  marked: boolean;
  excludedOptionIds: string[];
}

function matchesSavedChange(snapshot: AnswerSession, change: AnswerChange) {
  const id = change.questionId;
  const excluded = snapshot.excludedOptions[id] ?? [];
  return (
    JSON.stringify(snapshot.responses[id]) === JSON.stringify(change.response) &&
    snapshot.markedIds.includes(id) === change.marked &&
    excluded.length === change.excludedOptionIds.length &&
    change.excludedOptionIds.every((option) => excluded.includes(option))
  );
}

export function useAnswerPreview(
  mode: Ref<AnswerMode>,
  studentPublication?: string,
  studentAttempt?: string,
  freeAttempt?: string,
) {
  const attemptsPath =
    studentPublication || studentAttempt || freeAttempt
      ? '/student-assessment/attempts'
      : '/answer-workspace/attempts';
  const session = ref<AnswerSession>({
    id: '',
    revision: 0,
    mode: mode.value,
    questions: [],
    responses: {},
    excludedOptions: {},
    markedIds: [],
    startedAt: 0,
    pausedAt: null,
    pausedMilliseconds: 0,
    deadlineAt: null,
    submittedAt: null,
    correctCount: null,
    totalScore: null,
    serverNow: 0,
  });
  const ready = ref(false),
    busy = ref(false),
    savingAnswer = ref(false),
    saveError = ref('');
  const pendingAnswer = ref<AnswerChange | null>(null);
  const unsavedQuestionIds = ref(new Set<string>());
  const pythonDrafts = ref(new Map<string, string[]>());
  const pythonWhitespace = ref(new Map<string, string[]>());
  let pythonTimer: ReturnType<typeof setTimeout> | undefined;
  let pythonDrain: Promise<void> | undefined;
  const workingResponses = computed(() => {
    const responses = { ...session.value.responses };
    if (!submitted.value && !closedByTeacher.value)
      for (const [id, blanks] of pythonWhitespace.value) if (!responses[id]) responses[id] = blanks;
    for (const [id, blanks] of pythonDrafts.value) responses[id] = blanks;
    return responses;
  });
  const now = ref(Date.now());
  const questionTiming = ref<QuestionTiming | null>(null);
  const showingActiveTime = ref(false);
  let serverOffset = 0;
  const questions = computed(() => session.value.questions);
  const currentMode = computed(() => (ready.value ? session.value.mode : mode.value));
  const runningInterval = computed(() => {
    const timing = questionTiming.value;
    return showingActiveTime.value &&
      reportedGeneration === focusGeneration &&
      timing?.clientId === timingClientId &&
      timing.runningSince != null
      ? Math.max(0, Math.min(15_000, now.value - timing.runningSince))
      : 0;
  });
  const questionTimes = computed(() => {
    const timing = questionTiming.value;
    const time = { ...timing?.questionMilliseconds };
    if (timing?.runningQuestionId && runningInterval.value > 0) {
      const key = timing.runningQuestionId;
      time[key] = (time[key] ?? 0) + runningInterval.value;
    }
    return time;
  });
  const elapsedSeconds = computed(() => {
    if (!ready.value) return 0;
    const timing = questionTiming.value;
    if (timing) {
      return Math.floor((timing.activeMilliseconds + runningInterval.value) / 1000);
    }
    // Older graded attempts may only have a wall-clock duration.
    return Math.max(
      0,
      Math.floor(
        ((session.value.submittedAt ?? session.value.pausedAt ?? now.value) -
          session.value.startedAt -
          session.value.pausedMilliseconds) /
          1000,
      ),
    );
  });
  const remainingSeconds = computed(() =>
    session.value.deadlineAt === null
      ? 1200
      : Math.max(
          0,
          Math.ceil((session.value.deadlineAt - (session.value.submittedAt ?? now.value)) / 1000),
        ),
  );
  function isAnswered(id: string) {
    const draft = pythonDrafts.value.get(id);
    const response = session.value.responses[id];
    if (
      session.value.submittedAt === null &&
      questions.value.some((question) => question.id === id && question.type === 'diagram')
    )
      return Array.isArray(response) && response.every(Boolean);
    return draft ? draft.some((blank) => blank.trim()) : response !== undefined;
  }
  const answeredCount = computed(
    () => questions.value.filter((question) => isAnswered(question.id)).length,
  );
  const unanswered = computed(() => questions.value.filter((question) => !isAnswered(question.id)));
  const correctCount = computed(() => session.value.correctCount ?? 0);
  const submitted = computed(() => session.value.submittedAt !== null);
  const closedByTeacher = computed(() => session.value.closedByTeacher === true);
  const paused = computed(() => session.value.pausedAt !== null);
  const progress = computed(() =>
    questions.value.length ? Math.round((answeredCount.value / questions.value.length) * 100) : 0,
  );
  const timingClientId = Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) =>
    byte.toString(16).padStart(2, '0'),
  ).join('');
  let questionInView: string | null = null;
  let timingAttempt = '';
  let reportedQuestion: string | null = null;
  let lastTimingRequest = -Infinity;
  let timingRetryAt = 0;
  let timingPending = false;
  let pageLeaving = false;
  let visibleAndFocused = false;
  let focusGeneration = 0;
  let reportedGeneration = -1;

  function applyTiming(status: QuestionTiming) {
    if (!questionTiming.value || status.serverNow >= questionTiming.value.serverNow)
      questionTiming.value = status;
  }

  function reportQuestionTime() {
    const attemptId = session.value.id;
    const foreground =
      !pageLeaving && document.visibilityState === 'visible' && document.hasFocus();
    if (visibleAndFocused && !foreground) focusGeneration++;
    visibleAndFocused = foreground;
    const nextQuestion =
      foreground && !paused.value && !submitted.value && !closedByTeacher.value
        ? questionInView
        : null;
    showingActiveTime.value = !!nextQuestion;
    if (!attemptId || !ready.value || submitted.value || closedByTeacher.value || timingPending)
      return;
    if (attemptId !== timingAttempt) {
      timingAttempt = attemptId;
      reportedQuestion = null;
      lastTimingRequest = -Infinity;
      reportedGeneration = -1;
    }
    const currentTime = performance.now();
    if (currentTime < timingRetryAt || (!nextQuestion && !reportedQuestion)) return;
    const generation = focusGeneration;
    const startFresh = nextQuestion !== null && generation !== reportedGeneration;
    if (!startFresh && nextQuestion === reportedQuestion && currentTime - lastTimingRequest < 6000)
      return;

    timingPending = true;
    lastTimingRequest = currentTime;
    void request<QuestionTiming | undefined>(
      `${attemptsPath}/${attemptId}/timing`,
      'PUT',
      { clientId: timingClientId, questionId: nextQuestion, startFresh },
      { keepalive: nextQuestion === null },
    )
      .then((status) => {
        if (session.value.id !== attemptId || submitted.value || closedByTeacher.value) return;
        reportedQuestion = nextQuestion;
        if (nextQuestion) reportedGeneration = generation;
        if (status) applyTiming(status);
        else if (!busy.value) void reload();
      })
      .catch(() => {
        timingRetryAt = performance.now() + 3000;
        reportedGeneration = -1;
      })
      .finally(() => {
        timingPending = false;
        reportQuestionTime();
      });
  }

  function trackQuestion(questionId: string | null) {
    questionInView = questionId;
    reportQuestionTime();
  }
  function pausePageTiming() {
    pageLeaving = true;
    reportQuestionTime();
  }
  function resumePageTiming() {
    pageLeaving = false;
    reportQuestionTime();
  }
  function apply(snapshot: AnswerSession) {
    serverOffset = snapshot.serverNow - Date.now();
    now.value = snapshot.serverNow;
    if (snapshot.id !== session.value.id || !snapshot.questionTiming) questionTiming.value = null;
    if (snapshot.questionTiming) applyTiming(snapshot.questionTiming);
    session.value = { ...snapshot, excludedOptions: snapshot.excludedOptions ?? {} };
    ready.value = true;
    reportQuestionTime();
  }
  async function reload() {
    if (busy.value) return;
    busy.value = true;
    saveError.value = '';
    try {
      apply(
        session.value.id
          ? await request<AnswerSession>(`${attemptsPath}/${session.value.id}`)
          : freeAttempt
            ? await request<AnswerSession>(`/student-assessment/smart-practice/${freeAttempt}`)
            : studentAttempt
              ? await request<AnswerSession>(`/student-assessment/results/${studentAttempt}`)
              : studentPublication
                ? await request<AnswerSession>(
                    `/student-assessment/publications/${studentPublication}/open`,
                    'POST',
                  )
                : await request<AnswerSession>('/answer-workspace/attempts', 'POST', {
                    mode: mode.value,
                  }),
      );
      if (submitted.value || closedByTeacher.value) unsavedQuestionIds.value.clear();
      else if (pendingAnswer.value && !matchesSavedChange(session.value, pendingAnswer.value))
        unsavedQuestionIds.value.add(pendingAnswer.value.questionId);
      else if (pendingAnswer.value) unsavedQuestionIds.value.delete(pendingAnswer.value.questionId);
      pendingAnswer.value = null;
    } catch (error) {
      if (error instanceof SessionExpiredError) return;
      saveError.value = pendingAnswer.value
        ? '仍未能核对这次改动。请在恢复连接后重新读取。'
        : error instanceof Error
          ? error.message
          : '答卷读取失败，请重试。';
    } finally {
      busy.value = false;
    }
  }
  async function mutate(
    path: string,
    method: string,
    body: object,
    optimistic?: () => void,
    change?: AnswerChange,
  ) {
    if (busy.value || !ready.value || saveError.value || closedByTeacher.value) return;
    if (!navigator.onLine) return;
    busy.value = true;
    savingAnswer.value = !!change;
    if (change) pendingAnswer.value = change;
    optimistic?.();
    try {
      apply(
        await request<AnswerSession>(path, method, body, {
          keepalive:
            currentMode.value === 'exam' &&
            savingAnswer.value &&
            new TextEncoder().encode(JSON.stringify(body)).byteLength < 48_000,
        }),
      );
      if (change) {
        if (
          !submitted.value &&
          !closedByTeacher.value &&
          !matchesSavedChange(session.value, change)
        )
          unsavedQuestionIds.value.add(change.questionId);
        else unsavedQuestionIds.value.delete(change.questionId);
        pendingAnswer.value = null;
      }
      if (submitted.value || closedByTeacher.value) unsavedQuestionIds.value.clear();
    } catch (error) {
      if (error instanceof SessionExpiredError) return;
      saveError.value = change
        ? '无法确认这次改动是否已保存，请重新读取后继续。'
        : `${error instanceof Error ? error.message : '连接中断'}。请重新读取答卷后继续。`;
    } finally {
      savingAnswer.value = false;
      busy.value = false;
    }
  }
  function saveQuestion(
    id: string,
    response: QuestionResponse | undefined,
    marked: boolean,
    excludedOptionIds = session.value.excludedOptions[id] ?? [],
  ) {
    if (submitted.value || closedByTeacher.value || paused.value) return;
    const question = questions.value.find((question) => question.id === id);
    if (!question || (response !== undefined && !responseIsValid(question, response))) return;
    return mutate(
      `${attemptsPath}/${session.value.id}/answers/${id}`,
      'PUT',
      {
        revision: session.value.revision,
        response: response ?? null,
        marked,
        excludedOptionIds,
      },
      () => {
        if (response === undefined) delete session.value.responses[id];
        else session.value.responses[id] = response;
        if (excludedOptionIds.length) session.value.excludedOptions[id] = excludedOptionIds;
        else delete session.value.excludedOptions[id];
        session.value.markedIds = session.value.markedIds
          .filter((value) => value !== id)
          .concat(marked ? [id] : []);
      },
      { questionId: id, response, marked, excludedOptionIds },
    );
  }
  function answer(id: string, response: QuestionResponse | undefined) {
    const question = questions.value.find((item) => item.id === id);
    if (question?.python && Array.isArray(response) && responseIsValid(question, response)) {
      if (!submitted.value && !paused.value && !closedByTeacher.value) {
        if (response.some((blank) => blank.trim())) pythonWhitespace.value.delete(id);
        else pythonWhitespace.value.set(id, response);
        pythonDrafts.value.set(id, response);
        clearTimeout(pythonTimer);
        pythonTimer = setTimeout(() => void flushPythonAnswers(), 500);
      }
      return;
    }
    return saveQuestion(id, response, session.value.markedIds.includes(id));
  }
  function flushPythonAnswers() {
    if (pythonDrain) return pythonDrain;
    pythonDrain = (async () => {
      clearTimeout(pythonTimer);
      pythonTimer = undefined;
      if (saveError.value || !ready.value || !navigator.onLine || paused.value) return;
      if (busy.value) return;
      while (
        pythonDrafts.value.size &&
        !saveError.value &&
        !submitted.value &&
        !closedByTeacher.value &&
        navigator.onLine
      ) {
        const entry = pythonDrafts.value.entries().next().value;
        if (!entry) break;
        const [id, blanks] = entry;
        const response = blanks.some((blank) => blank.trim()) ? blanks : undefined;
        await saveQuestion(id, response, session.value.markedIds.includes(id));
        if (!saveError.value && pythonDrafts.value.get(id) === blanks)
          pythonDrafts.value.delete(id);
      }
    })().finally(() => {
      pythonDrain = undefined;
      if (submitted.value || closedByTeacher.value) pythonDrafts.value.clear();
      else if (pythonDrafts.value.size && !saveError.value && navigator.onLine && !paused.value)
        pythonTimer = setTimeout(() => void flushPythonAnswers(), 500);
    });
    return pythonDrain;
  }
  function mark(id: string) {
    return saveQuestion(id, session.value.responses[id], !session.value.markedIds.includes(id));
  }
  function toggleOptionExclusion(questionId: string, optionId: string) {
    const excluded = session.value.excludedOptions[questionId] ?? [];
    const restoring = excluded.includes(optionId);
    const selected = session.value.responses[questionId];
    return saveQuestion(
      questionId,
      !restoring && selected === optionId ? undefined : selected,
      session.value.markedIds.includes(questionId),
      restoring ? excluded.filter((id) => id !== optionId) : [...excluded, optionId],
    );
  }
  function action(action: string) {
    return mutate(`${attemptsPath}/${session.value.id}/actions`, 'POST', {
      revision: session.value.revision,
      action,
    });
  }
  async function togglePause() {
    if (!paused.value) {
      await flushPythonAnswers();
      if (pythonDrafts.value.size) return;
    }
    if (currentMode.value === 'practice' && !submitted.value)
      return action(paused.value ? 'resume' : 'pause');
  }
  async function submit() {
    await flushPythonAnswers();
    if (!pythonDrafts.value.size) return action('submit');
  }
  function restart() {
    pythonWhitespace.value.clear();
    pythonDrafts.value.clear();
    return action('restart');
  }
  async function discard(keepalive = false) {
    if (
      !session.value.id ||
      submitted.value ||
      closedByTeacher.value ||
      currentMode.value === 'exam'
    )
      return;
    pausePageTiming();
    try {
      await request<void>(
        `${attemptsPath}/${session.value.id}/discard`,
        'POST',
        { revision: session.value.revision, clientId: timingClientId },
        { keepalive },
      );
    } catch (error) {
      if (!keepalive) resumePageTiming();
      throw error;
    }
  }
  let timer: ReturnType<typeof setInterval> | undefined;
  let lastPoll = 0;
  onMounted(() => {
    void reload();
    window.addEventListener('focus', reportQuestionTime);
    window.addEventListener('blur', reportQuestionTime);
    document.addEventListener('visibilitychange', reportQuestionTime);
    window.addEventListener('pagehide', pausePageTiming);
    window.addEventListener('pageshow', resumePageTiming);
    timer = setInterval(() => {
      now.value = Date.now() + serverOffset;
      reportQuestionTime();
      if (pythonDrafts.value.size && navigator.onLine && !pythonTimer && !pythonDrain)
        void flushPythonAnswers();
      if (
        (currentMode.value === 'exam' || session.value.isPublished) &&
        ready.value &&
        !closedByTeacher.value &&
        (!submitted.value ||
          (session.value.reviewAvailable === false &&
            (!session.value.reviewNever || !session.value.scoreAvailable))) &&
        !busy.value &&
        !saveError.value &&
        Date.now() - lastPoll >=
          (!submitted.value &&
          (currentMode.value === 'exam' || session.value.timed) &&
          remainingSeconds.value === 0
            ? 1500
            : 15000)
      ) {
        lastPoll = Date.now();
        void reload();
      }
    }, 1000);
  });
  onUnmounted(() => {
    if (timer) clearInterval(timer);
    clearTimeout(pythonTimer);
    window.removeEventListener('focus', reportQuestionTime);
    window.removeEventListener('blur', reportQuestionTime);
    document.removeEventListener('visibilitychange', reportQuestionTime);
    window.removeEventListener('pagehide', pausePageTiming);
    window.removeEventListener('pageshow', resumePageTiming);
    pausePageTiming();
  });
  return {
    currentMode,
    session,
    questions,
    ready,
    busy,
    savingAnswer,
    pendingAnswer,
    unsavedQuestionIds,
    saveError,
    reload,
    elapsedSeconds,
    questionTimes,
    remainingSeconds,
    answeredCount,
    unanswered,
    workingResponses,
    isAnswered,
    correctCount,
    submitted,
    closedByTeacher,
    paused,
    progress,
    answer,
    mark,
    toggleOptionExclusion,
    trackQuestion,
    togglePause,
    submit,
    restart,
    discard,
  };
}
