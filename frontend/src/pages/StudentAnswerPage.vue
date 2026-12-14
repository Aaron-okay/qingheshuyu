<script setup lang="ts">
import LiveSignal from '../components/LiveSignal.vue';
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue';
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router';
import {
  ArrowLeft,
  ArrowUp,
  ChevronDown,
  ChevronUp,
  Clock3,
  FileBarChart,
  FileCheck2,
  Flag,
  ListChecks,
  Pause,
  Play,
  RotateCcw,
  Send,
  Settings2,
  X,
} from 'lucide-vue-next';
import AnswerQuestionCard from '../components/AnswerQuestionCard.vue';
import AnswerDraftCanvas from '../components/AnswerDraftCanvas.vue';
import AnswerOverview from '../components/AnswerOverview.vue';
import AnswerReviewNote from '../components/AnswerReviewNote.vue';
import { downloadFile, request, runAction } from '../api';
import type { QuestionNote } from '../assessment/studentNotes';
import submitBell from '../assets/answer-submit-bell.png';
import {
  formatDuration,
  defaultPracticeFeedback,
  practiceFeedbackNotes,
  responseIsCorrect,
  type AnswerMode,
} from '../assessment/answerModel';
import { useAnswerPreview } from '../assessment/useAnswerPreview';
import { useStudentStudy } from '../assessment/useStudentStudy';
import { useTabDrafts } from '../assessment/useTabDrafts';
import { appState } from '../store';

const route = useRoute(),
  router = useRouter();
const requestedMode = computed<AnswerMode>(() =>
  route.query.mode === 'exam' ? 'exam' : 'practice',
);
const studentPublication = route.params.publicationId
  ? String(route.params.publicationId)
  : undefined;
const studentAttempt = route.params.attemptId ? String(route.params.attemptId) : undefined;
const freeAttempt = route.params.freeAttemptId ? String(route.params.freeAttemptId) : undefined;
const {
  session,
  currentMode: mode,
  exam,
  pendingCount,
  recovering,
  memoryOnly,
  conflict,
  resolveConflict,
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
} = useAnswerPreview(requestedMode, studentPublication, studentAttempt, freeAttempt);
const waitingForReview = computed(() => submitted.value && session.value.reviewAvailable === false);
const hasStudentAttempt = computed(
  () => !!(studentPublication || studentAttempt || freeAttempt) && !!session.value.id,
);
const favoriteAvailable = computed(() => hasStudentAttempt.value && !waitingForReview.value);
const draftAvailable = computed(
  () => hasStudentAttempt.value && !submitted.value && !closedByTeacher.value,
);
const draftWritable = computed(() => draftAvailable.value && !paused.value);
const notesAvailable = computed(() => favoriteAvailable.value && submitted.value);
const studyAttemptId = computed(() => session.value.id);
const study = useStudentStudy(studyAttemptId, favoriteAvailable, submitted);
const notesReady = ref(false);
const notesError = ref('');
const reviewNotes = ref(new Map<string, QuestionNote>());
let notesLoadVersion = 0;
async function loadReviewNotes() {
  const version = ++notesLoadVersion;
  notesReady.value = false;
  notesError.value = '';
  reviewNotes.value.clear();
  if (!notesAvailable.value) return;
  try {
    const notes = await request<QuestionNote[]>(
      `/student-assessment/attempts/${studyAttemptId.value}/notes`,
    );
    if (version !== notesLoadVersion) return;
    reviewNotes.value = new Map(notes.map((note) => [note.question_key, note]));
    notesReady.value = true;
  } catch (cause) {
    if (version === notesLoadVersion)
      notesError.value = cause instanceof Error ? cause.message : '笔记读取失败';
  }
}
watch([studyAttemptId, notesAvailable], () => void loadReviewNotes(), {
  immediate: true,
});
const tabDrafts = useTabDrafts(studyAttemptId, draftAvailable, draftWritable);
const draftQuestionId = ref('');
watch(draftAvailable, (visible) => {
  if (!visible) draftQuestionId.value = '';
});
watch(
  [studyAttemptId, submitted],
  ([id, isSubmitted]) => {
    if (id && isSubmitted && hasStudentAttempt.value) tabDrafts.discard();
  },
  { immediate: true },
);
const showReviewScore = computed(
  () => submitted.value && !waitingForReview.value && session.value.scoreAvailable !== false,
);
const canSeeScore = computed(
  () => showReviewScore.value || (submitted.value && session.value.scoreAvailable === true),
);
const resultPdfBusy = ref(false);
async function downloadResultPdf(kind: 'grade' | 'answer') {
  if (!hasStudentAttempt.value || !submitted.value || resultPdfBusy.value) return;
  resultPdfBusy.value = true;
  try {
    await runAction(() =>
      downloadFile(
        `/student-assessment/results/${session.value.id}/pdf?kind=${kind}`,
        kind === 'grade' ? '个人成绩单（A4）.pdf' : '已作答卷（A4）.pdf',
      ),
    );
  } finally {
    resultPdfBusy.value = false;
  }
}
const timed = computed(() => mode.value === 'exam' || session.value.timed === true);
const practiceFeedback = computed(() => session.value.practiceFeedback ?? defaultPracticeFeedback);
const reviewSectionLabel = computed(() =>
  practiceFeedback.value === 'answer_only' ? '逐题答案' : '逐题解析',
);
const cardExpanded = ref(true),
  settingsOpen = ref(false),
  activeId = ref('');
const reviewScrolled = ref(false);
type ReviewFilter = 'all' | 'correct' | 'incorrect' | 'unanswered';
const reviewFilter = ref<ReviewFilter>('all');
const questionEntries = computed(() =>
  questions.value.map((question, index) => {
    const response = session.value.responses[question.id];
    const outcome =
      response === undefined
        ? 'unanswered'
        : responseIsCorrect(question, response)
          ? 'correct'
          : 'incorrect';
    return { question, index, outcome } as const;
  }),
);
const reviewCounts = computed(() => ({
  all: questions.value.length,
  correct: correctCount.value,
  incorrect: answeredCount.value - correctCount.value,
  unanswered: unanswered.value.length,
}));
const assessmentTitle = computed(
  () => session.value.title || `信息科技随堂${mode.value === 'exam' ? '测验' : '练习'}`,
);
const reviewLabels = {
  all: '全部',
  correct: '答对',
  incorrect: '答错',
  unanswered: '未答',
} as const;
const reviewFilters = Object.keys(reviewLabels) as ReviewFilter[];
const visibleQuestions = computed(() =>
  !showReviewScore.value || reviewFilter.value === 'all'
    ? questionEntries.value
    : questionEntries.value.filter((entry) => entry.outcome === reviewFilter.value),
);
const visibleQuestionIds = computed(() =>
  visibleQuestions.value.map((entry) => entry.question.id).join(','),
);
function scrollToResults() {
  window.scrollTo({ top: 0 });
}
function updateReviewScroll() {
  reviewScrolled.value = submitted.value && window.scrollY > 180;
}
const preferences = reactive<{ fontSize: number; surface: 'day' | 'paper' | 'night' }>({
  fontSize: 16,
  surface: 'day',
});
try {
  const stored = JSON.parse(localStorage.getItem('lab-answer-preview-preferences') || 'null');
  if ([16, 18, 20].includes(stored?.fontSize)) preferences.fontSize = stored.fontSize;
  if (['day', 'paper', 'night'].includes(stored?.surface)) preferences.surface = stored.surface;
} catch {
  /* Display preferences are optional; an invalid cache uses the defaults. */
}
watch(preferences, (value) => {
  try {
    localStorage.setItem('lab-answer-preview-preferences', JSON.stringify(value));
  } catch {
    /* Display preferences are optional. */
  }
});
const submitDialog = ref<HTMLDialogElement | null>(null),
  pauseDialog = ref<HTMLDialogElement | null>(null),
  restartDialog = ref<HTMLDialogElement | null>(null),
  exitDialog = ref<HTMLDialogElement | null>(null);
const exiting = ref(false);
const online = ref(navigator.onLine);
const exitError = ref('');
let resolveExit: ((confirmed: boolean) => void) | undefined;
const discarded = ref(false);
const hasOpenAttempt = () =>
  !!session.value.id && !submitted.value && !closedByTeacher.value && !discarded.value;

function confirmExit() {
  if (!hasOpenAttempt()) return true;
  if (resolveExit || !exitDialog.value) return false;
  exitError.value = '';
  exitDialog.value.showModal();
  return new Promise<boolean>((resolve) => {
    resolveExit = resolve;
  });
}
onBeforeRouteLeave(confirmExit);
onBeforeRouteUpdate(confirmExit);

function settleExit(confirmed: boolean) {
  const resolve = resolveExit;
  resolveExit = undefined;
  exitDialog.value?.close();
  resolve?.(confirmed);
}
function updateNetworkStatus() {
  online.value = navigator.onLine;
}
async function confirmAndExit() {
  if (exiting.value) return;
  if (timed.value) {
    if (!savingAnswer.value && !pendingCount.value) settleExit(true);
    return;
  }
  exiting.value = true;
  exitError.value = '';
  try {
    await discard();
    tabDrafts.discard();
    discarded.value = true;
    settleExit(true);
  } catch (error) {
    exitError.value = error instanceof Error ? error.message : '无法清除答案，请重试。';
  } finally {
    exiting.value = false;
  }
}
function warnBeforeUnload(event: BeforeUnloadEvent) {
  if (!hasOpenAttempt()) return;
  event.preventDefault();
  event.returnValue = '';
}
watch(hasOpenAttempt, (open) => {
  if (open) window.addEventListener('beforeunload', warnBeforeUnload);
  else window.removeEventListener('beforeunload', warnBeforeUnload);
});
function discardOnPageHide() {
  if (hasOpenAttempt() && !timed.value) {
    tabDrafts.discard();
    void discard(true).catch(() => {});
  }
}
function returnToEntry() {
  if (studentAttempt && (route.query.from === 'notes' || route.query.from === 'favorites')) {
    void router.push({ path: '/student', query: { view: route.query.from } });
    return;
  }
  if (freeAttempt || session.value.freePractice || route.query.from === 'smart-practice') {
    void router.push({ path: '/student', query: { view: 'smart-practice' } });
    return;
  }
  void router.push(
    studentAttempt || route.query.redo === '1'
      ? '/student?view=results'
      : studentPublication
        ? '/student'
        : '/assessment',
  );
}
function restorePage(event: PageTransitionEvent) {
  if (event.persisted && (hasOpenAttempt() || (submitted.value && session.value.isPublished)))
    void reload();
}
const settingsRegion = ref<HTMLElement | null>(null);
function openingTime(value?: number | null) {
  return value
    ? new Intl.DateTimeFormat('zh-CN', {
        timeZone: 'Asia/Shanghai',
        month: 'numeric',
        day: 'numeric',
        hour: '2-digit',
        minute: '2-digit',
        hour12: false,
      }).format(value)
    : '';
}
const reviewOpeningTime = computed(() => openingTime(session.value.reviewAvailableAt));
const scoreOpeningTime = computed(() => openingTime(session.value.scoreAvailableAt));
const clock = computed(() =>
  formatDuration(timed.value ? remainingSeconds.value : elapsedSeconds.value),
);
const score = computed(() => session.value.totalScore ?? 0);
const reviewDuration = computed(() =>
  elapsedSeconds.value < 60 ? `${elapsedSeconds.value} 秒` : formatDuration(elapsedSeconds.value),
);
const locked = computed(
  () =>
    busy.value ||
    !ready.value ||
    !!saveError.value ||
    (!online.value && !exam.value) ||
    !!conflict.value ||
    (timed.value && !submitted.value && remainingSeconds.value === 0),
);
const unconfirmedNumber = computed(() => {
  const index = questions.value.findIndex(
    (question) => question.id === pendingAnswer.value?.questionId,
  );
  return index < 0 ? '本题' : `第 ${index + 1} 题`;
});
const unsavedEntries = computed(() =>
  questions.value.flatMap((question, index) =>
    unsavedQuestionIds.value.has(question.id) ? [{ id: question.id, number: index + 1 }] : [],
  ),
);
async function goToQuestion(id: string) {
  if (draftQuestionId.value !== id) draftQuestionId.value = '';
  if (submitted.value && !visibleQuestions.value.some((entry) => entry.question.id === id)) {
    reviewFilter.value = 'all';
    await nextTick();
  }
  activeId.value = id;
  document.getElementById(`answer-question-${id}`)?.scrollIntoView({
    behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth',
    block: 'start',
  });
}
async function openDraft(id: string) {
  if (!draftWritable.value || locked.value) return;
  if (draftQuestionId.value === id) {
    closeDraft(id);
    return;
  }
  draftQuestionId.value = id;
  focusQuestion(id);
  await nextTick();
  if (draftQuestionId.value !== id) return;
  const card = document.getElementById(`answer-question-${id}`);
  const position = card?.getBoundingClientRect();
  if (position && (position.top < 74 || position.top + 300 > window.innerHeight - 75))
    await goToQuestion(id);
}
async function closeDraft(id: string) {
  if (draftQuestionId.value !== id) return;
  draftQuestionId.value = '';
  await nextTick();
  document
    .getElementById(`answer-question-${id}`)
    ?.querySelector<HTMLButtonElement>('button[title="草稿"]')
    ?.focus({ preventScroll: true });
}
function openSubmission() {
  settingsOpen.value = false;
  if (!submitted.value && !locked.value && online.value && !recovering.value)
    submitDialog.value?.showModal();
}
async function jumpToFirstUnanswered() {
  const id = unanswered.value[0]?.id;
  submitDialog.value?.close();
  if (!id) return;
  await nextTick();
  await goToQuestion(id);
  document.getElementById(`answer-question-${id}`)?.focus({ preventScroll: true });
}
async function finishSubmission() {
  if (locked.value || submitted.value) return;
  submitDialog.value?.close();
  await submit();
}
let focusedFavoriteQuestion = '';
watch([ready, () => route.query.question], async ([loaded, key]) => {
  if (
    !loaded ||
    !studentAttempt ||
    typeof key !== 'string' ||
    key === focusedFavoriteQuestion ||
    !questions.value.some((question) => question.id === key)
  )
    return;
  focusedFavoriteQuestion = key;
  await nextTick();
  await goToQuestion(key);
});
async function startAgain() {
  restartDialog.value?.close();
  await restart();
  await nextTick();
  if (!saveError.value && questions.value[0]) goToQuestion(questions.value[0].id);
}
function closeSettings(event: PointerEvent) {
  if (settingsRegion.value && !settingsRegion.value.contains(event.target as Node))
    settingsOpen.value = false;
}
watch(submitted, async (value) => {
  if (value) {
    pauseDialog.value?.close();
    submitDialog.value?.close();
    reviewFilter.value = 'all';
    cardExpanded.value = true;
    await nextTick();
    scrollToResults();
  }
});
watch(closedByTeacher, (closed) => {
  if (!closed) return;
  pauseDialog.value?.close();
  submitDialog.value?.close();
  if (resolveExit) settleExit(true);
  window.scrollTo({ top: 0, behavior: 'instant' });
});
let replayPromptShown = false;
watch([ready, submitted], async ([loaded, finished]) => {
  if (
    studentAttempt ||
    !loaded ||
    !finished ||
    replayPromptShown ||
    route.query.redo !== '1' ||
    !session.value.canRestart
  )
    return;
  replayPromptShown = true;
  await nextTick();
  restartDialog.value?.showModal();
});
watch(paused, (value) => {
  if (value) pauseDialog.value?.showModal();
  else pauseDialog.value?.close();
});
let observer: IntersectionObserver | undefined;
const inView = new Set<Element>();
function focusQuestion(questionId: string) {
  activeId.value = questionId;
  if (!submitted.value) trackQuestion(questionId);
}
watch(
  visibleQuestionIds,
  () => {
    observer?.disconnect();
    inView.clear();
    activeId.value = visibleQuestions.value[0]?.question.id ?? '';
    observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting) inView.add(entry.target);
          else inView.delete(entry.target);
        }
        const firstQuestion = Array.from(inView).sort(
          (first, second) => first.getBoundingClientRect().top - second.getBoundingClientRect().top,
        )[0];
        if (firstQuestion) focusQuestion(firstQuestion.id.replace('answer-question-', ''));
        else trackQuestion(null);
      },
      { rootMargin: '-76px 0px -60% 0px', threshold: 0 },
    );
    document
      .querySelectorAll('.answer-question')
      .forEach((question) => observer?.observe(question));
  },
  { flush: 'post' },
);
async function filterReview(filter: ReviewFilter) {
  reviewFilter.value = filter;
  await nextTick();
  document.getElementById('answer-review-heading')?.scrollIntoView({ block: 'start' });
}
onMounted(() => {
  document.addEventListener('pointerdown', closeSettings);
  window.addEventListener('scroll', updateReviewScroll, { passive: true });
  window.addEventListener('pagehide', discardOnPageHide);
  window.addEventListener('pageshow', restorePage);
  window.addEventListener('online', updateNetworkStatus);
  window.addEventListener('offline', updateNetworkStatus);
});
onUnmounted(() => {
  document.removeEventListener('pointerdown', closeSettings);
  window.removeEventListener('scroll', updateReviewScroll);
  window.removeEventListener('beforeunload', warnBeforeUnload);
  window.removeEventListener('pagehide', discardOnPageHide);
  window.removeEventListener('pageshow', restorePage);
  window.removeEventListener('online', updateNetworkStatus);
  window.removeEventListener('offline', updateNetworkStatus);
  observer?.disconnect();
});
</script>

<template>
  <div
    v-if="!closedByTeacher"
    class="student-answer-page"
    :class="[
      `answer-surface-${preferences.surface}`,
      { 'answer-card-collapsed': !cardExpanded, 'is-review': submitted },
    ]"
    :style="{ '--answer-font-size': `${preferences.fontSize}px` }"
  >
    <header class="answer-toolbar">
      <div class="answer-toolbar-inner">
        <button
          v-if="submitted"
          type="button"
          class="answer-tool-button answer-review-back"
          aria-label="返回"
          title="返回"
          @click="returnToEntry"
        >
          <ArrowLeft :size="19" />
        </button>
        <div v-else class="answer-timer-group">
          <div
            class="answer-timer"
            :class="{ 'timer-ending': timed && remainingSeconds <= 300 && !submitted }"
            :aria-label="`${timed ? '剩余' : '已用'}时间 ${clock}`"
          >
            <Clock3 :size="16" /><span>{{ clock }}</span>
          </div>
          <button
            v-if="mode === 'practice' && !timed && !submitted"
            class="answer-icon-button timer-pause"
            type="button"
            :disabled="locked"
            aria-label="暂停练习"
            title="暂停练习"
            @click="togglePause"
          >
            <Pause :size="16" />
          </button>
          <span v-else class="answer-mode-label">{{
            mode === 'exam' ? '考试模式' : '限时练习'
          }}</span>
        </div>
        <div class="answer-page-title">
          <h1>{{ assessmentTitle }}</h1>
          <span v-if="!submitted"
            >{{ session.displayName || appState.user?.displayName }} · {{ questions.length }} 道{{
              session.isPublished || session.freePractice ? '题' : '示例题'
            }}
            · 满分 {{ session.maximumScore ?? 100 }} 分</span
          >
        </div>
        <div class="answer-toolbar-actions">
          <button
            v-if="hasStudentAttempt && submitted && session.scoreAvailable"
            class="answer-tool-button"
            type="button"
            :disabled="resultPdfBusy"
            @click="downloadResultPdf('grade')"
          >
            下载 A4 成绩单
          </button>
          <button
            v-if="hasStudentAttempt && submitted && session.reviewAvailable"
            class="answer-tool-button"
            type="button"
            :disabled="resultPdfBusy"
            @click="downloadResultPdf('answer')"
          >
            下载 A4 答卷
          </button>
          <button v-if="!submitted" type="button" class="answer-tool-button" @click="returnToEntry">
            <ArrowLeft :size="17" />返回
          </button>
          <div
            ref="settingsRegion"
            class="answer-settings-region"
            @keydown.esc="settingsOpen = false"
          >
            <button
              class="answer-tool-button"
              type="button"
              :aria-expanded="settingsOpen"
              aria-controls="answer-settings"
              @click="settingsOpen = !settingsOpen"
            >
              <Settings2 :size="18" />设置
            </button>
            <section
              v-if="settingsOpen"
              id="answer-settings"
              class="answer-settings"
              aria-label="答题显示设置"
            >
              <h2>文字大小</h2>
              <div class="answer-setting-options">
                <button
                  v-for="size in [16, 18, 20]"
                  :key="size"
                  type="button"
                  :aria-pressed="preferences.fontSize === size"
                  :style="{ fontSize: `${size}px` }"
                  :aria-label="`${size === 16 ? '标准' : size === 18 ? '较大' : '大号'}字体`"
                  @click="preferences.fontSize = size"
                >
                  字
                </button>
              </div>
              <h2>阅读背景</h2>
              <div class="answer-setting-options">
                <button
                  type="button"
                  :aria-pressed="preferences.surface === 'day'"
                  @click="preferences.surface = 'day'"
                >
                  日间</button
                ><button
                  type="button"
                  :aria-pressed="preferences.surface === 'paper'"
                  @click="preferences.surface = 'paper'"
                >
                  护眼</button
                ><button
                  type="button"
                  :aria-pressed="preferences.surface === 'night'"
                  @click="preferences.surface = 'night'"
                >
                  夜间
                </button>
              </div>
            </section>
          </div>
          <button
            v-if="submitted && !studentAttempt && session.canRestart !== false"
            class="answer-tool-button"
            type="button"
            :disabled="locked"
            @click="restartDialog?.showModal()"
          >
            <RotateCcw :size="17" />重做
          </button>
          <button
            v-if="!submitted"
            class="answer-submit-button"
            type="button"
            :disabled="locked || !online || recovering || !!pendingCount"
            @click="openSubmission"
          >
            <Send :size="17" />交卷
          </button>
        </div>
      </div>
    </header>

    <main class="answer-main">
      <LiveSignal
        v-if="ready && !submitted && (studentPublication || studentAttempt || freeAttempt)"
      />
      <div v-if="!submitted" class="answer-session-note">
        <span>{{
          mode === 'practice'
            ? session.isPublished
              ? `请在开放结束前完成练习。${practiceFeedbackNotes[practiceFeedback]}`
              : session.freePractice
                ? '智能练习不计入排名，交卷后立即查看分数和解析。'
                : '练习可暂停，交卷后可查看答案与解析。'
            : session.extensionMinutes
              ? `老师已为你延长 ${session.extensionMinutes} 分钟；以本页倒计时为准。`
              : '考试到时自动交卷。成绩、答案和解析按老师设置开放。'
        }}</span
        ><span
          role="status"
          :class="{ 'answer-storage-warning': saveError || !online || unsavedEntries.length }"
          >{{
            exam && (!online || pendingCount || recovering)
              ? (!online ? '离线' : recovering ? '正在重连' : '同步中') +
                ' · ' +
                pendingCount +
                ' 题待确认'
              : !online
                ? '网络已断开 · 暂停编辑和交卷'
                : saveError
                  ? pendingAnswer
                    ? `${unconfirmedNumber}保存待核对`
                    : '答卷状态待核对'
                  : savingAnswer
                    ? `正在保存${unconfirmedNumber}…`
                    : unsavedEntries.length
                      ? '有未保存的改动'
                      : ready
                        ? '已保存到数据库'
                        : '正在读取…'
          }}</span
        >
      </div>
      <div v-if="conflict" role="alert" class="answer-error-banner">
        第
        {{
          questions.findIndex((q) => q.id === conflict) + 1
        }}
        题在别处有不同答案。当前显示本页答案。
        <button type="button" class="answer-secondary-button" @click="goToQuestion(conflict)">
          查看本题
        </button>
        <button type="button" class="answer-secondary-button" @click="resolveConflict(false)">
          采用云端
        </button>
        <button type="button" class="answer-secondary-button" @click="resolveConflict(true)">
          保留本页
        </button>
      </div>
      <div
        v-else-if="exam && (!online || recovering || (memoryOnly && pendingCount))"
        role="status"
        class="answer-error-banner"
      >
        {{
          memoryOnly ? '改动仅在内存中，请勿刷新。' : '改动暂存在此标签页，请勿关闭。'
        }}恢复连接后自动核对，截止时间不变，以服务器收到的答案为准。
      </div>
      <div v-if="saveError" class="answer-error-banner" role="alert">
        <span>{{ saveError }}</span
        ><router-link v-if="studentPublication || studentAttempt || freeAttempt" to="/student"
          >返回学生入口</router-link
        ><button
          type="button"
          class="answer-secondary-button"
          :disabled="busy || !online"
          @click="reload"
        >
          重新读取
        </button>
      </div>
      <div
        v-if="!submitted && !closedByTeacher && !saveError && unsavedEntries.length"
        class="answer-error-banner"
        role="alert"
      >
        <span>服务器答卷已恢复。以下题目的上次改动未保存，请检查：</span>
        <button
          v-for="entry in unsavedEntries"
          :key="entry.id"
          type="button"
          class="answer-secondary-button"
          @click="goToQuestion(entry.id)"
        >
          第 {{ entry.number }} 题
        </button>
      </div>
      <div v-if="!ready && !saveError" class="answer-loading" role="status">正在读取答卷…</div>
      <div
        v-if="favoriteAvailable && (study.loadError.value || study.favoriteError.value)"
        class="answer-error-banner"
        role="alert"
      >
        <span>{{ study.loadError.value || study.favoriteError.value }}</span>
        <button
          v-if="study.loadError.value"
          type="button"
          class="answer-secondary-button"
          @click="study.load"
        >
          重试
        </button>
      </div>
      <section
        v-if="waitingForReview"
        class="answer-report answer-score-report"
        aria-label="考试交卷状态"
      >
        <div class="answer-report-heading">
          <FileCheck2 :size="17" aria-hidden="true" />
          <h2>
            {{
              session.gradingPending
                ? '已交卷 · 待教师批改'
                : canSeeScore
                  ? '已交卷 · 成绩已公布'
                  : '已交卷 · 等待成绩公布'
            }}
          </h2>
        </div>
        <dl v-if="canSeeScore" class="answer-score-metrics">
          <div>
            <dt>我的得分</dt>
            <dd>
              <strong>{{ score }}</strong
              ><small> /{{ session.maximumScore ?? 100 }} 分</small>
            </dd>
          </div>
        </dl>
        <p v-if="!canSeeScore" class="answer-release-note">
          {{
            session.gradingPending
              ? '本次包含人工判分题。批改完成后，按本次任务的设置开放成绩和解析。'
              : scoreOpeningTime
                ? `预计 ${scoreOpeningTime} 公布成绩。`
                : '成绩将在老师公布后显示。'
          }}
        </p>
        <p v-if="!session.gradingPending" class="answer-release-note">
          {{
            session.reviewNever
              ? '本次测评只开放分数，不展示答案与解析。'
              : reviewOpeningTime
                ? `答案与解析预计 ${reviewOpeningTime} 开放。`
                : '答案与解析尚未开放。'
          }}
        </p>
        <button
          v-if="!canSeeScore || !session.reviewNever"
          class="answer-secondary-button"
          type="button"
          :disabled="busy"
          @click="reload"
        >
          刷新结果
        </button>
      </section>
      <template v-else-if="showReviewScore">
        <section class="answer-report answer-score-report" aria-labelledby="answer-report-heading">
          <div class="answer-report-heading">
            <FileBarChart :size="17" aria-hidden="true" />
            <h2 id="answer-report-heading">得分数据</h2>
          </div>
          <dl class="answer-score-metrics">
            <div>
              <dt>答对题目数</dt>
              <dd>
                <strong>{{ reviewCounts.correct }}</strong
                ><small> /{{ reviewCounts.all }}</small>
              </dd>
            </div>
            <div>
              <dt>总用时</dt>
              <dd>{{ reviewDuration }}</dd>
            </div>
            <div>
              <dt>得分</dt>
              <dd>
                <strong>{{ score }}</strong
                ><small> /{{ session.maximumScore ?? 100 }} 分</small>
              </dd>
            </div>
          </dl>
        </section>
        <AnswerOverview
          class="answer-overview-panel"
          :title="assessmentTitle"
          :entries="questionEntries"
          :times="questionTimes"
          :elapsed="elapsedSeconds"
          :practice="session.freePractice"
          :graded="true"
          @navigate="goToQuestion"
        />
        <div class="answer-review-filters" aria-label="按作答结果筛选">
          <button
            v-for="filter in reviewFilters"
            :key="filter"
            type="button"
            :aria-pressed="reviewFilter === filter"
            @click="filterReview(filter)"
          >
            {{ reviewLabels[filter] }} {{ reviewCounts[filter] }}
          </button>
        </div>
      </template>
      <section
        v-else-if="submitted"
        class="answer-report answer-score-report"
        aria-label="交卷状态"
      >
        <div class="answer-report-heading">
          <FileCheck2 :size="17" aria-hidden="true" />
          <h2>已交卷 · {{ reviewSectionLabel }}</h2>
        </div>
        <p class="answer-release-note">{{ practiceFeedbackNotes[practiceFeedback] }}</p>
      </section>
      <div
        v-if="!waitingForReview"
        id="answer-review-heading"
        class="answer-question-list"
        :aria-label="submitted ? reviewSectionLabel : undefined"
      >
        <div v-if="notesError" class="answer-error-banner" role="alert">
          <span>{{ notesError }}</span>
          <button type="button" class="answer-secondary-button" @click="loadReviewNotes">
            重试
          </button>
        </div>
        <p v-if="submitted && !visibleQuestions.length" class="answer-loading" role="status">
          没有{{ reviewLabels[reviewFilter] }}题目。
        </p>
        <AnswerQuestionCard
          v-for="{ question, index } in visibleQuestions"
          :key="`${mode}-${question.id}`"
          :question="question"
          :index="index"
          :response="workingResponses[question.id]"
          :excluded-options="session.excludedOptions[question.id] ?? []"
          :marked="session.markedIds.includes(question.id)"
          :reviewed="submitted && !waitingForReview"
          :review-layout="submitted"
          :disable-pointer-effects="!submitted"
          :show-score="showReviewScore"
          :show-cohort-accuracy="session.isPublished"
          :personal-only="session.freePractice"
          :readonly="submitted || paused || locked || draftQuestionId === question.id"
          :python-readonly="
            submitted ||
            paused ||
            !ready ||
            !!saveError ||
            (!online && !exam) ||
            !!conflict ||
            (timed && remainingSeconds === 0) ||
            draftQuestionId === question.id
          "
          :study-tools="favoriteAvailable && study.ready.value"
          :draft-tool="draftAvailable"
          :draft-open="draftQuestionId === question.id"
          :favorite="study.favorites.value.has(question.id)"
          :favorite-pending="study.favoritePending.value.has(question.id)"
          @toggle-favorite="study.toggleFavorite(question.id)"
          @open-draft="openDraft(question.id)"
          @pointerdown="focusQuestion(question.id)"
          @focusin="focusQuestion(question.id)"
          @answer="answer(question.id, $event)"
          @exclude="toggleOptionExclusion(question.id, $event)"
          @mark="mark(question.id)"
        >
          <template #draft-overlay>
            <AnswerDraftCanvas
              v-if="draftAvailable && draftQuestionId === question.id"
              :key="`${studyAttemptId}-${question.id}`"
              :history="tabDrafts.history(question.id)"
              :storage-error="tabDrafts.storageError.value"
              :question-number="index + 1"
              @change="tabDrafts.setHistory(question.id, $event)"
              @close="closeDraft(question.id)"
            />
          </template>
          <template #review-extension>
            <AnswerReviewNote
              v-if="notesAvailable && notesReady"
              :attempt-id="session.id"
              :question-key="question.id"
              :number="index + 1"
              :note="reviewNotes.get(question.id)"
              :knowledge="question.knowledge"
              @saved="reviewNotes.set(question.id, $event)"
            />
          </template>
        </AnswerQuestionCard>
      </div>
      <div v-if="ready && !submitted" class="answer-page-end">
        <span>已到最后一题</span
        ><button
          type="button"
          class="answer-submit-button"
          :disabled="locked || !online || recovering || !!pendingCount"
          @click="openSubmission"
        >
          检查并交卷
        </button>
      </div>
    </main>

    <aside
      v-if="!waitingForReview"
      class="answer-sheet"
      :class="{ 'is-expanded': cardExpanded }"
      aria-label="答题卡"
    >
      <header class="answer-sheet-heading">
        <button
          class="answer-sheet-toggle"
          type="button"
          :aria-expanded="cardExpanded"
          aria-controls="answer-sheet-content"
          @click="cardExpanded = !cardExpanded"
        >
          <template v-if="submitted">
            <strong>答题卡</strong>
            <span class="answer-review-sheet-handle">
              <ChevronDown v-if="cardExpanded" :size="14" /><ChevronUp v-else :size="14" />
            </span>
          </template>
          <template v-else>
            <ListChecks :size="19" /><strong>答题卡</strong
            ><span
              >{{ answeredCount }}<small> / {{ questions.length }}</small></span
            ><ChevronDown v-if="cardExpanded" :size="17" /><ChevronUp v-else :size="17" />
          </template>
        </button>
        <div class="answer-sheet-summary">
          <template v-if="submitted">
            <button
              v-if="reviewScrolled"
              type="button"
              class="answer-icon-button answer-review-to-top"
              aria-label="返回答题结果"
              title="返回答题结果"
              @click="scrollToResults"
            >
              <ArrowUp :size="16" />
            </button>
          </template>
          <template v-else
            ><span class="sheet-legend"><i class="legend-unanswered" />未答</span
            ><span class="sheet-legend"><i class="legend-answered" />已答</span
            ><span class="sheet-legend"><Flag :size="12" />已标记</span
            ><span>{{ progress }}%</span></template
          >
        </div>
      </header>
      <div v-show="cardExpanded" id="answer-sheet-content" class="answer-sheet-content">
        <nav class="answer-sheet-grid" aria-label="题号导航">
          <button
            v-for="{ question, index, outcome } in questionEntries"
            :key="question.id"
            type="button"
            class="answer-sheet-number"
            :class="{
              'is-answered': !submitted && isAnswered(question.id),
              'is-current': activeId === question.id,
              'is-marked': session.markedIds.includes(question.id),
              'is-save-unverified':
                !submitted &&
                (unsavedQuestionIds.has(question.id) || pendingAnswer?.questionId === question.id),
            }"
            :data-outcome="showReviewScore ? outcome : undefined"
            :aria-current="activeId === question.id ? 'true' : undefined"
            :aria-label="`第${index + 1}题，${showReviewScore ? reviewLabels[outcome] : isAnswered(question.id) ? '已作答' : '未作答'}${session.markedIds.includes(question.id) ? '，已标记' : ''}${!submitted && unsavedQuestionIds.has(question.id) ? '，改动未保存' : !submitted && pendingAnswer?.questionId === question.id ? '，保存待确认' : ''}`"
            @click="goToQuestion(question.id)"
          >
            {{ index + 1
            }}<Flag
              v-if="session.markedIds.includes(question.id)"
              :size="10"
              class="answer-sheet-flag"
              aria-hidden="true"
            />
          </button>
        </nav>
        <div
          v-if="!submitted"
          class="answer-sheet-progress"
          role="progressbar"
          :aria-valuenow="answeredCount"
          :aria-valuemin="0"
          :aria-valuemax="questions.length"
          aria-label="作答进度"
        >
          <span :style="{ width: `${progress}%` }" />
        </div>
      </div>
    </aside>

    <dialog
      ref="exitDialog"
      class="answer-dialog"
      aria-labelledby="answer-exit-title"
      @cancel.prevent="!exiting && settleExit(false)"
    >
      <h2 id="answer-exit-title">确认退出答题？</h2>
      <template v-if="timed">
        <p>
          退出不会清除已保存的答案，倒计时继续，到时自动交卷。草稿只可在当前标签页回看，不随账号同步。
        </p>
        <p v-if="savingAnswer" role="status">正在保存最新作答，请稍候。</p>
        <p v-else-if="pendingCount" role="alert">
          还有 {{ pendingCount }} 题未同步，请等待保存后退出。
        </p>
        <p v-else-if="saveError || !online" role="alert">
          当前有保存结果未确认，退出后只会保留服务器已收到的内容。
        </p>
      </template>
      <template v-else>
        <p>退出会清空本次答案和草稿，已收藏的题目不会删除。</p>
        <p>离开页面后练习用时会停止，重新进入后继续计时。</p>
      </template>
      <p v-if="exitError" role="alert">{{ exitError }}</p>
      <div class="answer-dialog-actions">
        <button
          class="answer-secondary-button"
          type="button"
          :disabled="exiting"
          autofocus
          @click="settleExit(false)"
        >
          继续答题
        </button>
        <button
          class="answer-submit-button"
          type="button"
          :disabled="exiting || (timed && (savingAnswer || !!pendingCount))"
          @click="confirmAndExit"
        >
          {{ exiting ? '正在退出…' : '确认退出' }}
        </button>
      </div>
    </dialog>
    <dialog
      ref="submitDialog"
      class="answer-submit-dialog"
      aria-labelledby="answer-submit-title"
      aria-describedby="answer-submit-description"
    >
      <img class="submit-bell" :src="submitBell" alt="" aria-hidden="true" />
      <h2 id="answer-submit-title">
        {{ unanswered.length ? '你还有题目未做完，确认交卷吗？' : '题目已全部作答，确认交卷吗？' }}
      </h2>
      <p id="answer-submit-description">
        <template v-if="unanswered.length"
          >还有 <strong>{{ unanswered.length }}</strong> 题未完成</template
        >
        <template v-else>共 {{ questions.length }} 题，交卷后不可修改</template>
      </p>
      <button
        v-if="unanswered.length"
        type="button"
        class="submit-unanswered-link"
        @click="jumpToFirstUnanswered"
      >
        跳到第一道未完成的题
      </button>
      <div class="submit-confirm-actions">
        <button type="button" autofocus @click="submitDialog?.close()">取消</button>
        <button
          type="button"
          class="submit-confirm-primary"
          :disabled="locked"
          @click="finishSubmission"
        >
          确认
        </button>
      </div>
    </dialog>
    <dialog
      ref="pauseDialog"
      class="answer-dialog answer-pause-dialog"
      aria-labelledby="answer-pause-title"
      @cancel.prevent
    >
      <p v-if="saveError" role="alert">
        {{ saveError
        }}<button type="button" class="answer-secondary-button" @click="reload">重新读取</button>
      </p>
      <Pause :size="32" />
      <h2 id="answer-pause-title">练习已暂停</h2>
      <p>当前进度已保存至数据库，计时暂时停止。</p>
      <div class="answer-dialog-actions">
        <button class="answer-secondary-button" type="button" @click="returnToEntry">返回</button>
        <button class="answer-submit-button" type="button" :disabled="locked" @click="togglePause">
          <Play :size="17" />继续练习
        </button>
      </div>
    </dialog>
    <dialog ref="restartDialog" class="answer-dialog" aria-labelledby="answer-restart-title">
      <h2 id="answer-restart-title">开始一份新答卷？</h2>
      <p>将开始一份新答卷，当前记录仍保留在数据库。</p>
      <div class="answer-dialog-actions">
        <button type="button" class="answer-secondary-button" @click="restartDialog?.close()">
          取消</button
        ><button type="button" class="answer-submit-button" @click="startAgain">重新开始</button>
      </div>
    </dialog>
  </div>
  <main v-else class="student-answer-page" :class="`answer-surface-${preferences.surface}`">
    <section class="answer-closed-notice" aria-labelledby="answer-closed-title">
      <Clock3 :size="32" aria-hidden="true" />
      <h1 id="answer-closed-title">老师已结束本次{{ mode === 'exam' ? '考试' : '练习' }}</h1>
      <p>你的答卷未交卷，已保存的作答不会被清除，但不能再提交，也不计入成绩和排名。</p>
      <button type="button" class="answer-submit-button" @click="returnToEntry">返回任务</button>
    </section>
  </main>
</template>

<style scoped>
:global(body:has(.student-answer-page)) {
  min-width: 0;
}
.student-answer-page {
  --answer-background: #f6f7fb;
  --answer-paper: #fff;
  --answer-paper-border: #fff;
  --answer-ink: #252b35;
  --answer-muted: #85909f;
  --answer-line: #e8ebf1;
  --answer-accent: #6274d9;
  --answer-correct: #17684f;
  --answer-correct-soft: #def5eb;
  --answer-incorrect: #aa3443;
  --answer-incorrect-soft: #fce5e8;
  --answer-accent-soft: #f0f2ff;
  --answer-hover: #f8f9fc;
  --answer-review-soft: #f6f8fc;
  --answer-shadow: #1f294314;
  min-height: 100vh;
  background: var(--answer-background);
  color: var(--answer-ink);
  font-family: 'Microsoft YaHei', 'Noto Sans SC', sans-serif;
  padding: 82px 0 175px;
}
.answer-closed-notice {
  max-width: 480px;
  margin: clamp(80px, 18vh, 182px) auto 32px;
  padding: 36px 32px;
  border: 1px solid var(--answer-line);
  border-radius: 20px;
  background: var(--answer-paper);
  text-align: center;
  color: var(--answer-ink);
}
.answer-closed-notice > svg {
  color: var(--answer-accent);
}
.answer-closed-notice h1 {
  margin: 14px 0 10px;
  font-size: 24px;
}
.answer-closed-notice p {
  margin: 0 0 22px;
  line-height: 1.7;
}
.answer-closed-notice .answer-submit-button {
  margin-inline: auto;
}
.answer-surface-paper {
  --answer-background: #f1f2e9;
  --answer-paper: #fafbf2;
  --answer-paper-border: #fafbf2;
  --answer-line: #e1e5d7;
  --answer-ink: #343d32;
  --answer-muted: #77816f;
  --answer-hover: #f0f3e7;
  --answer-review-soft: #f0f3e7;
}
.answer-surface-night {
  --answer-background: #171c25;
  --answer-paper: #222936;
  --answer-paper-border: #2b3342;
  --answer-ink: #e0e5ee;
  --answer-muted: #a0abbe;
  --answer-line: #384255;
  --answer-accent: #a4b1ff;
  --answer-correct: #87dfba;
  --answer-correct-soft: #223d37;
  --answer-incorrect: #ffacb1;
  --answer-incorrect-soft: #4a2b37;
  --answer-accent-soft: #303b5f;
  --answer-hover: #2a3344;
  --answer-review-soft: #2a3344;
  --answer-shadow: #00000040;
  color-scheme: dark;
}
.answer-card-collapsed {
  padding-bottom: 100px;
}
.answer-toolbar {
  height: 62px;
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  z-index: 30;
  background: var(--answer-paper);
  border-bottom: 1px solid var(--answer-line);
}
.answer-toolbar-inner {
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  align-items: center;
  height: 100%;
  max-width: 1240px;
  margin: 0 auto;
}
.answer-timer-group,
.answer-timer,
.answer-toolbar-actions,
.answer-tool-button,
.answer-submit-button {
  display: flex;
  align-items: center;
}
.answer-timer-group {
  gap: 15px;
}
.answer-timer {
  gap: 7px;
  color: var(--answer-ink);
  font-size: 14px;
  font-variant-numeric: tabular-nums;
}
.answer-timer svg {
  color: var(--answer-muted);
}
.timer-ending {
  color: #c6534a;
}
.answer-icon-button {
  display: inline-grid;
  place-items: center;
  height: 30px;
  width: 30px;
  padding: 0;
  background: transparent;
  border: 0;
  border-radius: 5px;
  color: var(--answer-muted);
}
.answer-icon-button:hover {
  color: var(--answer-accent);
  background: var(--answer-accent-soft);
}
.timer-pause {
  border: 1px solid var(--answer-line);
  width: 26px;
  height: 26px;
}
.answer-mode-label {
  color: var(--answer-muted);
  font-size: 12px;
}
.answer-page-title {
  text-align: center;
}
.answer-page-title h1 {
  color: var(--answer-ink);
  font-family: inherit;
  font-size: 16px;
  font-weight: 500;
  line-height: 24px;
  letter-spacing: 0;
}
.answer-page-title > span {
  color: var(--answer-muted);
  font-size: 10px;
  line-height: 15px;
}
.answer-toolbar-actions {
  justify-content: flex-end;
  gap: 22px;
}
.answer-tool-button {
  border: 0;
  gap: 7px;
  padding: 7px 0;
  font-size: 13px;
  color: var(--answer-ink);
  background: transparent;
}
.answer-tool-button:hover {
  color: var(--answer-accent);
}
.answer-submit-button {
  justify-content: center;
  gap: 7px;
  border: 1px solid var(--answer-accent);
  border-radius: 6px;
  background: var(--answer-accent);
  color: #fff;
  font-size: 13px;
  min-height: 35px;
  padding: 7px 16px;
}
.answer-surface-night .answer-submit-button {
  color: #192034;
}
.answer-submit-button:hover {
  filter: brightness(1.07);
}
.answer-settings-region {
  position: relative;
}
.answer-settings {
  position: absolute;
  top: 43px;
  right: -26px;
  width: 228px;
  padding: 20px;
  border: 1px solid var(--answer-line);
  border-radius: 9px;
  background: var(--answer-paper);
  box-shadow: 0 8px 30px var(--answer-shadow);
}
.answer-settings h2 {
  font-family: inherit;
  font-size: 12px;
  font-weight: 400;
  color: var(--answer-muted);
  line-height: 20px;
  margin-bottom: 8px;
}
.answer-settings h2:not(:first-child) {
  margin-top: 18px;
}
.answer-setting-options {
  display: flex;
  gap: 6px;
  padding: 3px;
  border-radius: 7px;
  background: var(--answer-background);
}
.answer-setting-options button {
  flex: 1;
  height: 31px;
  border: 0;
  border-radius: 5px;
  font-size: 12px;
  color: var(--answer-muted);
  background: transparent;
}
.answer-setting-options button[aria-pressed='true'] {
  background: var(--answer-paper);
  color: var(--answer-accent);
  box-shadow: 0 1px 4px var(--answer-shadow);
}
.answer-main {
  max-width: 1240px;
  margin: 0 auto;
}
.answer-session-note {
  display: flex;
  justify-content: space-between;
  gap: 24px;
  font-size: 12px;
  line-height: 20px;
  color: var(--answer-muted);
  padding: 0 3px 17px;
}
.student-answer-page :deep(button:disabled) {
  cursor: default;
  opacity: 0.5;
}
.answer-error-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  padding: 18px;
  margin-bottom: 20px;
  color: #ac493a;
  border: 1px solid #edc4ba;
  border-radius: 8px;
  background: var(--answer-paper);
  font-size: 14px;
}
.answer-loading {
  padding: 80px;
  text-align: center;
  color: var(--answer-muted);
}
.answer-storage-warning {
  color: #ba5949;
}
.answer-question-list {
  display: grid;
  gap: 20px;
}

.is-review {
  --answer-review-width: 85.5%;
  --answer-report-tint: #e9f3fd;
  --answer-report-row: #f1f8fd;
  --answer-review-blue: #376fd8;
  --answer-review-green: #13b991;
  --answer-review-red: #ff5254;
  --answer-question-correct-tint: #e7f8f3;
  --answer-question-incorrect-tint: #fce8e2;
  padding-top: 80px;
}
.is-review.answer-surface-night {
  --answer-report-tint: #29394e;
  --answer-report-row: #2a384c;
  --answer-review-blue: #8eaeff;
  --answer-question-correct-tint: #243c3a;
  --answer-question-incorrect-tint: #49333a;
}
.is-review.answer-surface-day {
  --answer-ink: #15171a;
}
.is-review.answer-surface-paper {
  --answer-report-tint: #e9eee4;
  --answer-report-row: #f1f4e8;
  --answer-question-correct-tint: #e3f2e6;
  --answer-question-incorrect-tint: #f9eae0;
}
.is-review .answer-toolbar {
  height: 60px;
  border-bottom: 0;
}
.is-review .answer-toolbar-inner,
.is-review .answer-main {
  width: var(--answer-review-width);
  max-width: none;
}
.is-review .answer-page-title h1 {
  font-size: 14px;
  font-weight: 400;
}
.answer-review-back {
  justify-self: start;
}
.answer-report {
  padding: 18px 20px;
  border-radius: 8px;
  background: var(--answer-paper);
  margin-bottom: 20px;
}
.answer-score-report {
  min-height: 156px;
  background: linear-gradient(180deg, var(--answer-report-tint), var(--answer-paper) 76%);
}
.answer-release-note {
  margin: 14px 0;
  color: var(--answer-muted);
}
.answer-report-heading {
  display: flex;
  align-items: center;
  gap: 7px;
  min-height: 26px;
  color: #9caec8;
}
.answer-report-heading h2 {
  margin: 0;
  color: var(--answer-ink);
  font-size: 18px;
  line-height: 26px;
}
.answer-score-metrics {
  display: flex;
  align-items: center;
  margin: 38px 0 0;
}
.answer-score-metrics > div {
  display: flex;
  flex-direction: column-reverse;
  gap: 3px;
  min-width: 103px;
  position: relative;
}
.answer-score-metrics > div + div {
  padding-left: 38px;
  padding-right: 38px;
}
.answer-score-metrics > div + div::before {
  content: '';
  position: absolute;
  left: 0;
  top: 8px;
  height: 36px;
  border-left: 1px solid var(--answer-line);
}
.answer-score-metrics dt {
  color: var(--answer-muted);
  font-size: 14px;
}
.answer-score-metrics dd {
  margin: 0;
  font-size: 19px;
  font-weight: 700;
  line-height: 28px;
  font-variant-numeric: tabular-nums;
}
.answer-score-metrics strong {
  font-size: 28px;
  color: var(--answer-review-blue);
}
.answer-score-metrics small {
  font-size: 12px;
  color: var(--answer-muted);
  font-weight: 400;
}
.answer-review-filters {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  padding: 9px 0 0;
}
.answer-review-filters button {
  padding: 3px 7px;
  border: 1px solid transparent;
  border-radius: 4px;
  background: transparent;
  color: var(--answer-muted);
  font-size: 13px;
}
.answer-review-filters button:hover,
.answer-review-filters button[aria-pressed='true'] {
  color: var(--answer-review-blue);
  background: var(--answer-report-row);
}
#answer-review-heading {
  scroll-margin-top: 78px;
}
.answer-sheet-grid {
  max-height: min(150px, 26vh);
  overflow-y: auto;
  padding: 5px;
  margin: -5px;
}
.is-review {
  padding-bottom: 212px;
}
.is-review.answer-card-collapsed {
  padding-bottom: 80px;
}
.answer-page-end {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 24px;
  margin-top: 28px;
  color: var(--answer-muted);
  font-size: 13px;
}
.answer-sheet {
  position: fixed;
  bottom: 0;
  left: 50%;
  transform: translateX(-50%);
  width: min(1240px, calc(100% - 64px));
  z-index: 20;
  background: var(--answer-paper);
  border: 1px solid var(--answer-line);
  border-bottom: 0;
  border-radius: 10px 10px 0 0;
  box-shadow: 0 -6px 30px var(--answer-shadow);
}
.answer-sheet-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  min-height: 48px;
  padding: 0 20px;
}
.answer-sheet-toggle {
  display: flex;
  align-items: center;
  gap: 10px;
  color: var(--answer-ink);
  padding: 0;
  border: 0;
  background: transparent;
  font-size: 13px;
}
.answer-sheet-toggle > svg:first-child {
  color: var(--answer-accent);
}
.answer-sheet-toggle strong {
  font-size: 14px;
  font-weight: 600;
}
.answer-sheet-toggle small {
  color: var(--answer-muted);
  font-size: 11px;
}
.answer-sheet-summary {
  display: flex;
  align-items: center;
  gap: 24px;
  color: var(--answer-muted);
  font-size: 11px;
}
.sheet-legend {
  display: flex;
  align-items: center;
  gap: 6px;
}
.sheet-legend i {
  display: inline-block;
  width: 9px;
  height: 9px;
  border-radius: 2px;
}
.legend-unanswered {
  background: var(--answer-background);
  border: 1px solid var(--answer-line);
}
.legend-answered {
  background: var(--answer-accent);
}
.sheet-legend svg {
  color: #b47c22;
}
.answer-sheet-content {
  padding: 1px 20px 15px;
}
.answer-sheet-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 11px;
}
.answer-sheet-number {
  position: relative;
  display: grid;
  place-items: center;
  width: 36px;
  height: 36px;
  padding: 0;
  border: 1px solid transparent;
  background: var(--answer-background);
  border-radius: 6px;
  color: var(--answer-ink);
  font-size: 12px;
}
.answer-sheet-number.is-answered {
  background: var(--answer-accent);
  color: #fff;
}
.answer-sheet-number.is-current {
  outline: 2px solid var(--answer-accent);
  outline-offset: 2px;
}
.answer-sheet-number.is-marked {
  border-color: #cc9b42;
}
.answer-sheet-flag {
  position: absolute;
  top: -4px;
  right: -4px;
  color: #b77e20;
  fill: #fff4d8;
}
.answer-sheet-progress {
  height: 2px;
  margin-top: 12px;
  background: var(--answer-line);
  border-radius: 2px;
  overflow: hidden;
}
.answer-sheet-progress > span {
  display: block;
  height: 100%;
  background: var(--answer-accent);
  transition: width 200ms;
}
.is-review .answer-sheet {
  width: var(--answer-review-width);
  min-height: 46px;
  border: 0;
  border-radius: 0 12px 0 0;
  box-shadow: 0 -3px 14px #17243709;
}
.is-review .answer-sheet.is-expanded {
  min-height: 83px;
}
.is-review .answer-sheet-heading {
  position: absolute;
  bottom: 100%;
  inset-inline: 0;
  min-height: 0;
  padding: 0;
  pointer-events: none;
}
.is-review .answer-sheet:not(.is-expanded) .answer-sheet-heading {
  bottom: 0;
}
.is-review .answer-sheet-toggle {
  position: relative;
  gap: 0;
  width: 145px;
  min-height: 46px;
  padding: 0 20px;
  border-radius: 12px 42px 0 0;
  background: var(--answer-paper);
  pointer-events: auto;
}
.is-review .answer-sheet-toggle strong {
  font-size: 18px;
  font-weight: 700;
}
.answer-review-sheet-handle {
  position: absolute;
  z-index: -1;
  left: 130px;
  bottom: 0;
  display: grid;
  width: 48px;
  height: 37px;
  place-items: center end;
  padding-right: 7px;
  border-radius: 6px 16px 2px 0;
  background: #8ea5be;
  color: #fff;
}
.is-review .answer-sheet:not(.is-expanded) {
  background: transparent;
  box-shadow: none;
}
.is-review .answer-sheet-content {
  padding: 10px 24px 22px;
}
.is-review .answer-sheet-grid {
  gap: 20px;
}
.is-review .answer-sheet-number[data-outcome='correct'] {
  background: var(--answer-review-green);
  color: #fff;
}
.is-review .answer-sheet-number[data-outcome='incorrect'] {
  background: var(--answer-review-red);
  color: #fff;
}
.is-review .answer-sheet-number.is-current:not(:hover, :focus-visible) {
  outline: 0;
}
.is-review .answer-sheet-number:hover {
  box-shadow: 0 0 0 2px var(--answer-review-blue);
}
.is-review .answer-review-to-top {
  position: absolute;
  right: calc(24px - 7vw);
  bottom: 12px;
  width: 46px;
  height: 46px;
  background: var(--answer-paper);
  color: var(--answer-ink);
  pointer-events: auto;
}
.answer-dialog {
  width: 460px;
  max-width: calc(100vw - 64px);
  border: 1px solid var(--answer-line);
  border-radius: 14px;
  padding: 34px;
  color: var(--answer-ink);
  background: var(--answer-paper);
  box-shadow: 0 24px 100px #11182730;
}
.answer-dialog::backdrop {
  background: #11182750;
}
.answer-overview-panel {
  margin: 0 0 22px;
}
.answer-surface-paper .answer-overview-panel,
.answer-surface-night .answer-overview-panel {
  --answer-overview-tint: var(--answer-hover);
  --answer-overview-divider: var(--answer-line);
  --answer-overview-muted: var(--answer-muted);
}
.answer-surface-night .answer-overview-panel {
  --answer-overview-blue: #a1bdff;
}
.answer-surface-night {
  --answer-note-background: var(--answer-hover);
  --answer-note-border: var(--answer-line);
  --answer-note-placeholder: var(--answer-muted);
}
.answer-surface-paper {
  --answer-note-background: var(--answer-hover);
  --answer-note-border: var(--answer-line);
}
.answer-submit-dialog {
  position: fixed;
  width: 280px;
  max-width: calc(100vw - 28px);
  margin: auto;
  padding: 88px 25px 30px;
  border: 0;
  border-radius: 16px;
  overflow: visible;
  color: #0a0a0a;
  text-align: center;
  background:
    radial-gradient(circle at 18% 2%, #e6efff 0 15px, #dce9ff 16px, transparent 17px),
    radial-gradient(circle at 92% 1%, #edf4ff 0 38px, #eaf2ff 39px, transparent 40px),
    linear-gradient(180deg, #edf4ff, #fff 52%);
}
.answer-submit-dialog::backdrop {
  background: #0008;
}
.submit-bell {
  position: absolute;
  top: -32px;
  left: 50%;
  width: 163px;
  height: 119px;
  object-fit: contain;
  transform: translateX(-50%);
  filter: drop-shadow(0 7px 7px #4c85e941);
  pointer-events: none;
}
.answer-submit-dialog h2 {
  margin: 0;
  font-size: 14px;
  line-height: 21px;
  font-weight: 500;
}
.answer-submit-dialog > p {
  margin: 4px 0 13px;
  color: #566178;
  font-size: 12px;
  line-height: 16px;
}
.answer-submit-dialog > p strong {
  color: #3678fb;
}
.submit-confirm-actions {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.submit-unanswered-link {
  border: 0;
  padding: 0;
  margin: 0 0 13px;
  background: transparent;
  color: #245dd1;
  cursor: pointer;
  font: inherit;
  text-decoration: underline;
  text-underline-offset: 3px;
}
.answer-sheet-number.is-save-unverified {
  outline: 2px solid #a96619;
  outline-offset: -2px;
}
.submit-confirm-actions button {
  min-height: 40px;
  padding: 0 10px;
  border: 0;
  border-radius: 24px;
  background: #f0f5ff;
  color: #3678ff;
  font-size: 14px;
  cursor: pointer;
}
.submit-confirm-actions button:hover {
  background: #e6efff;
}
.submit-confirm-actions .submit-confirm-primary {
  background: #3878fa;
  color: #fff;
  font-weight: 600;
}
.submit-confirm-actions .submit-confirm-primary:hover {
  background: #2868eb;
}
.submit-confirm-actions button:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.answer-dialog h2 {
  color: var(--answer-ink);
  font-size: 21px;
  line-height: 1.6;
  margin-bottom: 15px;
}
.answer-dialog > p {
  font-size: 14px;
  color: var(--answer-muted);
  line-height: 1.8;
}
.answer-dialog > p + p {
  margin-top: 8px;
}
.answer-dialog-close {
  position: absolute;
  top: 11px;
  right: 11px;
}
.answer-dialog-actions {
  display: flex;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 9px;
  margin-top: 30px;
}
.answer-secondary-button {
  min-height: 35px;
  padding: 7px 13px;
  border: 1px solid var(--answer-line);
  color: var(--answer-ink);
  background: transparent;
  border-radius: 6px;
  font-size: 13px;
}
.answer-secondary-button:hover {
  background: var(--answer-hover);
}
.answer-pause-dialog {
  text-align: center;
}
.answer-pause-dialog > svg {
  color: var(--answer-accent);
  margin-bottom: 12px;
}
.answer-pause-dialog .answer-dialog-actions {
  justify-content: center;
}
.student-answer-page :deep(button:focus-visible) {
  outline: 2px solid var(--answer-accent);
  outline-offset: 3px;
}
@media (max-width: 1450px) {
  .answer-main,
  .answer-toolbar-inner {
    max-width: calc(100% - 96px);
  }
}
@media (prefers-reduced-motion: reduce) {
  .answer-sheet-progress > span {
    transition: none;
  }
}
</style>
