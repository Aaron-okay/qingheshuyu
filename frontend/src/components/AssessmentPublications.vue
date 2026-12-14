<script setup lang="ts">
import TeachingReport from '../components/TeachingReport.vue';
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Activity, BarChart3, ClipboardList, Image, MonitorUp, Plus, TriangleAlert } from 'lucide-vue-next';
import { ApiError, downloadFile, request, runAction, SessionExpiredError } from '../api';
import { appState } from '../store';
import {
  assessmentTime,
  questionTypeLabel,
  type AssessmentCloseReceipt,
  type BankQuestion,
  type PaperDraft,
  type Publication,
} from '../assessment/managementTypes';
import {
  groupPublications,
  matchesPublication,
  type PublicationGroup,
} from '../assessment/publicationGroups';
import {
  defaultPracticeFeedback,
  examReviewReleaseLabels,
  examScoreReleaseLabels,
  hasQuestionImage,
  practiceFeedbackLabels,
  type AnswerQuestion,
  type ExamReviewRelease,
  type ExamScoreRelease,
  type PracticeFeedback,
  type QuestionResponse,
} from '../assessment/answerModel';
import AnswerQuestionCard from './AnswerQuestionCard.vue';
import AssessmentCloseReceiptDialog from './AssessmentCloseReceiptDialog.vue';
import AssessmentDisplayDialog from './AssessmentDisplayDialog.vue';
import AssessmentFollowupDialog from './AssessmentFollowupDialog.vue';
import AssessmentMonitorDialog from './AssessmentMonitorDialog.vue';
import PracticeFeedbackSelect from './PracticeFeedbackSelect.vue';
import { defaultGradeThresholds, validGradeThresholds } from '../assessment/gradeThresholds';
import ExamReleaseFields from './ExamReleaseFields.vue';
import ExamGradeReviewDialog from './ExamGradeReviewDialog.vue';
import SmartPaperBuilder from './SmartPaperBuilder.vue';
import type { SmartPaperQuota } from '../assessment/smartPaperQuota';
import { useAssessmentGuide } from '../assessment/useAssessmentGuide';
import type { AssessmentSpotlight } from '../assessment/assessmentSpotlight';
const {
  active: guideActive,
  progress: guideProgress,
  advance: advanceGuide,
  spotlightEnabled,
} = useAssessmentGuide();
const emit = defineEmits<{ records: [publicationId: string, view: 'list' | 'analysis'] }>();
const publications = ref<Publication[]>([]),
  questions = ref<BankQuestion[]>([]),
  loading = ref(false),
  publishing = ref(false),
  dialogOpen = ref(false),
  search = ref('');
const drafts = ref<PaperDraft[]>([]);
const composeError = ref('');
const reviewError = ref('');
function actionError(error: unknown, fallback: string) {
  return error instanceof SessionExpiredError
    ? ''
    : error instanceof Error
      ? error.message
      : fallback;
}
const draftId = ref('');
interface EditablePaper {
  publicationId: string;
  title: string;
  mode: Publication['mode'];
  durationMinutes: number;
  classNames: string[];
  revisionToken: string;
  questions: AnswerQuestion[];
}
const editPaper = ref<EditablePaper>();
const retainedQuestions = ref<AnswerQuestion[]>([]);
interface QuestionEdit {
  prompt: string;
  optionTexts: string[];
  correct: QuestionResponse;
  explanation: string;
}
const contentEdits = reactive<Record<string, QuestionEdit>>({});
const editingQuestion = ref<{ key: string; question: AnswerQuestion; form: QuestionEdit }>();
const correctOrder = ref('');
const questionEditOpen = ref(false);
const openingEditor = ref(false);
const filters = reactive({ classId: '', grade: '', chapter: '' });
const questionFilters = reactive({ grade: '', chapter: '' });
type PaperBankScope = 'personal' | 'shared' | 'school';
const paperScope = ref<PaperBankScope>('personal');
const paperCoursesByScope = reactive<Record<PaperBankScope, string>>({
  personal: 'unassigned',
  shared: '',
  school: '',
});
const paperSource = computed({
  get: () => paperCoursesByScope[paperScope.value],
  set: (courseId: string) => {
    paperCoursesByScope[paperScope.value] = courseId;
  },
});
const paperShared = computed(() => paperScope.value === 'shared');
const paperMine = computed(() => paperScope.value === 'personal');
const paperCourses = ref<{ id: string; name: string }[]>([]);
let sourceRequest = 0;
async function loadPaperQuestions() {
  const sequence = ++sourceRequest;
  const query = new URLSearchParams({
    courseId: paperSource.value,
    shared: String(paperShared.value),
    mine: String(paperMine.value),
  });
  const rows =
    paperShared.value && !paperCourses.value.some(({ id }) => id === paperSource.value)
      ? []
      : await request<BankQuestion[]>('/assessment/questions?' + query);
  if (sequence === sourceRequest) questions.value = rows;
}
async function changePaperSource() {
  if (!paperSource.value || (paperShared.value && paperSource.value === 'unassigned'))
    paperSource.value = paperCourses.value[0]?.id ?? 'unassigned';
  resetQuestionFilters();
  smartSelection.value = [];
  updateSelection([]);
  questions.value = [];
  await runAction(loadPaperQuestions);
}
const expandedRows = ref<string[]>([]);
const page = ref(1);
const pageSize = 12;
const groups = computed(() => groupPublications(publications.value));
const filteredGroups = computed(() =>
  groups.value.filter((group) => matchesPublication(group, filters)),
);
const visibleGroups = computed(() =>
  filteredGroups.value.slice((page.value - 1) * pageSize, page.value * pageSize),
);
const publicationClasses = computed(() => [
  ...new Map(
    publications.value.filter((row) => row.class_id).map((row) => [row.class_id, row]),
  ).values(),
]);
function distinctLabels(values: (string | null | undefined)[]) {
  return [...new Set(values.filter((value): value is string => !!value))].sort((left, right) =>
    left.localeCompare(right, 'zh-CN'),
  );
}
const publicationGrades = computed(() =>
  distinctLabels(publications.value.map((row) => row.class_grade)),
);
const questionGrades = computed(() => distinctLabels(questions.value.map((row) => row.grade)));
const questionChapters = computed(() =>
  distinctLabels(
    questions.value
      .filter((row) => !questionFilters.grade || row.grade === questionFilters.grade)
      .map((row) => row.chapter),
  ),
);
watch(filters, () => {
  page.value = 1;
});
watch(filteredGroups, (rows) => {
  page.value = Math.min(page.value, Math.max(1, Math.ceil(rows.length / pageSize)));
});
function toggleClasses(key: string) {
  expandedRows.value = expandedRows.value.includes(key)
    ? expandedRows.value.filter((opened) => opened !== key)
    : [...expandedRows.value, key];
}
function syncExpandedRows(_row: PublicationGroup, expanded: PublicationGroup[]) {
  expandedRows.value = expanded.map((row) => row.key);
}
type DraftDetail = PaperDraft & { questions: AnswerQuestion[] };
const loadedDraft = ref<DraftDetail>();
const replaceDraftQuestions = ref(false);
const loadingDraft = ref(false);
const savingDraft = ref(false);
const previewing = ref(false);
const pdfBusy = ref(false);
async function downloadPaperPdf(edition: 'blank' | 'key', publication?: Publication) {
  if (pdfBusy.value || (!publication && !previewCurrent.value)) return;
  pdfBusy.value = true;
  const filename = edition === 'key' ? '参考答案（A4）.pdf' : '空白试卷（A4）.pdf';
  try {
    await runAction(() =>
      publication
        ? downloadFile(
            `/assessment/publications/${publication.id}/paper/pdf?edition=${edition}`,
            filename,
          )
        : downloadFile(`/assessment/publications/paper/pdf?edition=${edition}`, filename, {
            ...questionRequest.value,
            title: form.title.trim() || '未命名试卷',
          }),
    );
  } finally {
    pdfBusy.value = false;
  }
}
const previewOpen = ref(false);
const previewNumber = ref(1);
const previewResponses = ref<Partial<Record<string, QuestionResponse>>>({});
const previewMarks = ref<Record<string, boolean>>({});
const previewExclusions = ref<Record<string, string[]>>({});
const preview = ref<{
  questions: AnswerQuestion[];
  warnings: string[];
  maximumScore: number;
  signature: string;
}>();
const previewFingerprint = ref('');
type PublicationPreflight = {
  classes: {
    classId: string;
    className: string;
    total: number;
    eligible: number;
    unprovisioned: number;
    disabled: number;
    opensAt: string;
    closesAt: string;
  }[];
  eligible: number;
  unavailable: number;
  blocked: boolean;
  signature: string;
};
const reviewOpen = ref(false);
const reviewing = ref(false);
const preflight = ref<PublicationPreflight>();
const reviewFingerprint = ref('');
const acknowledgeUnavailable = ref(false);
const makeupSource = ref<Publication>();
const makeupOpen = ref(false);
const makeupStudents = ref<string[]>([]);
const monitorTask = ref<Publication>();
const monitorOpen = ref(false);
const monitorUnsubmitted = ref(false);
const displayTask = ref<Publication>();
const displayOpen = ref(false);
function openDisplay(task: Publication) {
  displayTask.value = task;
  displayOpen.value = true;
}
const closeVisibilityLabels = {
  visible: '可以查看',
  not_shown: '不显示',
  grade_check: '待教师复核成绩',
  grade_check_and_release: '待教师复核并公布成绩',
  manual_release: '待教师手动开放',
  after_score: '公布成绩后可查看',
  after_score_manual: '成绩公布后，仍需教师手动开放',
  answer_and_explanation: '可查看答案和解析',
  explanation_only: '仅显示解析',
  answer_only: '仅显示答案',
} as const;
type CloseVisibility = keyof typeof closeVisibilityLabels;
type ClosePreview = {
  alreadyEnded: boolean;
  counts: {
    submitted: number;
    working: number;
    not_started: number;
    awaiting_timeout: number;
    closed: number;
  };
  afterClose?: { score: CloseVisibility; ranking: CloseVisibility; review: CloseVisibility };
};
const closingTask = ref<Publication>();
const closePreview = ref<ClosePreview>();
const closeResultRows = computed(() => {
  const visibility = closePreview.value?.afterClose;
  return visibility
    ? [
        { label: '成绩', state: visibility.score },
        { label: '本班排名', state: visibility.ranking },
        { label: '答案与解析', state: visibility.review },
      ]
    : [];
});
const closePreviewId = ref<string>();
const closeOpen = ref(false);
const closeBusy = ref(false);
const receiptOpen = ref(false);
const receiptTask = ref<Publication>();
const closeReceipt = ref<AssessmentCloseReceipt>();
const loadingReceiptId = ref<string>();
let nextReceiptAction: (() => void) | undefined;
const gradeReviewTask = ref<Publication>();
const gradeReviewOpen = ref(false);
const feedbackTask = ref<Publication>();
const feedbackDialog = ref(false);
const feedbackSaving = ref(false);
const editedFeedback = ref<PracticeFeedback>(defaultPracticeFeedback);
const savingBoardId = ref<string>();
const checkingReviewId = ref<string>();
const settings = reactive<Record<string, { score: number; fixedOptionOrder: boolean }>>({});
const classes = computed(() =>
  appState.catalogs.classes.filter((row) => row.term_id === appState.termId),
);
const available = computed(() =>
  questions.value.filter(
    (row) =>
      (!questionFilters.grade || row.grade === questionFilters.grade) &&
      (!questionFilters.chapter || row.chapter === questionFilters.chapter) &&
      [row.body.prompt, row.chapter, row.knowledge]
        .join(' ')
        .toLocaleLowerCase()
        .includes(search.value.trim().toLocaleLowerCase()),
  ),
);
const selection = ref<BankQuestion[]>([]);
const smartMode = ref(false);
const smartSelection = ref<BankQuestion[]>([]);
const smartQuota = ref<SmartPaperQuota>();
const form = reactive({
  title: '',
  mode: 'practice',
  durationMinutes: 20,
  examScoreRelease: 'after_class' as ExamScoreRelease,
  examReviewRelease: 'after_batch' as ExamReviewRelease,
  requireGradeReview: false,
  practiceFeedback: defaultPracticeFeedback as PracticeFeedback,
  gradeThresholds: { ...defaultGradeThresholds },
  opensAt: null as Date | null,
  closesAt: null as Date | null,
});
const gradeThresholdsReady = computed(() => validGradeThresholds(form.gradeThresholds));
const classIds = ref<string[]>([]);
const separateSchedules = ref(false);
type Schedule = Pick<typeof form, 'opensAt' | 'closesAt'>;
const classSchedules = reactive<Record<string, Partial<Schedule>>>({});
const chosenClasses = computed(() =>
  classes.value.filter((row) => classIds.value.includes(row.id)),
);
const targets = computed(() =>
  chosenClasses.value.map((row) => ({
    classId: row.id,
    ...scheduleFor(row.id),
  })),
);
const schedulesReady = computed(
  () =>
    targets.value.length > 0 &&
    targets.value.every(
      ({ opensAt, closesAt }) => opensAt && closesAt && opensAt.getTime() < closesAt.getTime(),
    ),
);
let lastPublishFingerprint = '';
let publishRequestKey = '';

function scheduleFor(classId: string): Schedule {
  const schedule = separateSchedules.value ? classSchedules[classId] : undefined;
  return {
    opensAt: schedule?.opensAt === undefined ? form.opensAt : schedule.opensAt,
    closesAt: schedule?.closesAt === undefined ? form.closesAt : schedule.closesAt,
  };
}

function updateSchedule(classId: string, field: keyof Schedule, value: Date | null) {
  (classSchedules[classId] ??= {})[field] = value;
}
const chosen = computed(() =>
  editPaper.value
    ? [...retainedQuestions.value.map((body) => ({ id: body.id, body })), ...selection.value]
    : loadedDraft.value && !replaceDraftQuestions.value
      ? loadedDraft.value.questions.map((body) => ({ id: body.id, body }))
      : smartMode.value
        ? smartSelection.value
        : selection.value,
);
function settingsFor(question: { id: string; body: AnswerQuestion }) {
  return (settings[question.id] ??= {
    score: question.body.score ?? 10,
    fixedOptionOrder: !!question.body.fixedOptionOrder,
  });
}
const selectedPoints = computed(() =>
  chosen.value.reduce((sum, row) => sum + (settings[row.id]?.score ?? row.body.score ?? 10), 0),
);
const questionRequest = computed(() => ({
  ...(smartMode.value && smartSelection.value.length && smartQuota.value
    ? { smartPaperQuota: smartQuota.value }
    : {}),
  ...(editPaper.value
    ? {
        revisionToken: editPaper.value.revisionToken,
        questionOrder: chosen.value.map((row) => row.id),
        questionOverrides: Object.fromEntries(
          chosen.value
            .filter((row) => contentEdits[row.id])
            .map((row) => [row.id, contentEdits[row.id]]),
        ),
      }
    : loadedDraft.value && !replaceDraftQuestions.value
      ? { draftId: loadedDraft.value.id }
      : { questionIds: chosen.value.map((row) => row.id) }),
  questionSettings: Object.fromEntries(
    chosen.value.map((row) => [
      row.id,
      {
        ...(settings[row.id] ?? {
          score: row.body.score ?? 10,
          fixedOptionOrder: !!row.body.fixedOptionOrder,
        }),
        ...(smartMode.value
          ? {
              expectedRevision: smartSelection.value.find((question) => question.id === row.id)
                ?.revision,
            }
          : {}),
      },
    ]),
  ),
}));
const fingerprint = computed(() => JSON.stringify(questionRequest.value));
const previewCurrent = computed(
  () => !!preview.value && previewFingerprint.value === fingerprint.value,
);
const nextPublicationStep = computed(() => {
  if (!form.title.trim()) return '请先填写任务名称。';
  if (!editPaper.value && !schedulesReady.value) return '请选择发布班级，设置有效的开放时间。';
  if (!editPaper.value && !gradeThresholdsReady.value) return '请先核对及格、优秀和满分标准。';
  if (!chosen.value.length) return '请先选题或载入试卷草稿。';
  if (!previewCurrent.value) return '请先打开「学生视角预览」，核对本次试卷。';
  return '';
});
const currentReview = computed(() =>
  Boolean(
    preflight.value &&
      previewCurrent.value &&
      reviewFingerprint.value === JSON.stringify(publicationRequest()),
  ),
);
const previewQuestion = computed(() => preview.value?.questions[previewNumber.value - 1]);
const pictureQuestionNumbers = computed(() =>
  (preview.value?.questions ?? []).flatMap((question, index) =>
    hasQuestionImage(question) ? [index + 1] : [],
  ),
);
const isPicturePreview = computed(
  () => !!previewQuestion.value && hasQuestionImage(previewQuestion.value),
);
function jumpToPictureQuestion() {
  const numbers = pictureQuestionNumbers.value;
  const target = numbers.find((number) => number > previewNumber.value) ?? numbers[0];
  if (target !== undefined) previewNumber.value = target;
}
function excludePreviewOption(questionId: string, optionId: string) {
  const excluded = previewExclusions.value[questionId] ?? [];
  if (excluded.includes(optionId)) {
    previewExclusions.value[questionId] = excluded.filter((id) => id !== optionId);
  } else {
    previewExclusions.value[questionId] = [...excluded, optionId];
    if (previewResponses.value[questionId] === optionId) delete previewResponses.value[questionId];
  }
}

function resetSettings() {
  for (const key of Object.keys(settings)) delete settings[key];
}
function updateSelection(rows: BankQuestion[]) {
  selection.value = rows;
  rows.forEach(settingsFor);
}
function alreadyInPaper(row: BankQuestion) {
  return (
    selection.value.some((item) => item.id === row.id) ||
    retainedQuestions.value.some((item) => item.id.startsWith(`q${row.id}v`))
  );
}
function addToPaper(row: BankQuestion) {
  if (!alreadyInPaper(row)) updateSelection([...selection.value, row]);
}
function removeFromPaper(id: string) {
  retainedQuestions.value = retainedQuestions.value.filter((question) => question.id !== id);
  selection.value = selection.value.filter((question) => question.id !== id);
  delete contentEdits[id];
}
function restorePublishedPaper() {
  if (!editPaper.value) return;
  resetSettings();
  for (const key of Object.keys(contentEdits)) delete contentEdits[key];
  retainedQuestions.value = [...editPaper.value.questions];
  retainedQuestions.value.forEach((body) => settingsFor({ id: body.id, body }));
  selection.value = [];
}
function openQuestionEdit(key: string, question: AnswerQuestion) {
  const existing = contentEdits[key];
  const correct = existing?.correct ?? question.correct ?? '';
  correctOrder.value = Array.isArray(correct) ? correct.join(',') : '';
  editingQuestion.value = {
    key,
    question,
    form: {
      prompt: existing?.prompt ?? question.prompt,
      optionTexts: [...(existing?.optionTexts ?? question.options.map((option) => option.text))],
      correct: Array.isArray(correct) ? [...correct] : correct,
      explanation: existing?.explanation ?? question.explanation ?? '',
    },
  };
  questionEditOpen.value = true;
}
function stageQuestionEdit() {
  if (!editingQuestion.value) return;
  const { key, form, question } = editingQuestion.value;
  if (question.type === 'ordering')
    form.correct = correctOrder.value
      .replaceAll('，', ',')
      .split(',')
      .map((part) => part.trim())
      .filter(Boolean);
  contentEdits[key] = form;
  questionEditOpen.value = false;
}
function resetQuestionFilters() {
  search.value = '';
  questionFilters.grade = '';
  questionFilters.chapter = '';
}
async function load() {
  loading.value = true;
  await runAction(async () => {
    publications.value = await request('/assessment/publications');
  });
  loading.value = false;
}
async function open() {
  composeError.value = '';
  reviewError.value = '';
  editPaper.value = undefined;
  retainedQuestions.value = [];
  selection.value = [];
  smartMode.value = false;
  smartSelection.value = [];
  draftId.value = '';
  loadedDraft.value = undefined;
  replaceDraftQuestions.value = false;
  preview.value = undefined;
  resetSettings();
  resetQuestionFilters();
  const guiding =
    guideActive.value &&
    (guideProgress.value?.step === 'publish' || guideProgress.value?.step === 'review');
  classIds.value = !guiding && classes.value[0] ? [classes.value[0].id] : [];
  separateSchedules.value = false;
  for (const classId of Object.keys(classSchedules)) delete classSchedules[classId];
  const now = new Date();
  Object.assign(form, {
    title: '',
    mode: 'practice',
    durationMinutes: 20,
    examScoreRelease: 'after_class',
    examReviewRelease: 'after_batch',
    requireGradeReview: false,
    practiceFeedback: defaultPracticeFeedback,
    gradeThresholds: { ...defaultGradeThresholds },
    opensAt: new Date(now.getTime() - 60000),
    closesAt: new Date(now.getTime() + 7 * 86400000),
  });
  if (
    await runAction(async () => {
      [paperCourses.value, drafts.value] = await Promise.all([
        request<{ id: string; name: string }[]>('/assessment/questions/courses'),
        request<PaperDraft[]>('/assessment/paper-drafts'),
      ]);
      const preferredCourse = guiding ? guideProgress.value?.courseId : undefined;
      const courseId =
        preferredCourse === 'unassigned'
          ? 'unassigned'
          : (paperCourses.value.find(({ id }) => id === preferredCourse)?.id ??
            paperCourses.value[0]?.id ??
            'unassigned');
      paperScope.value = 'personal';
      Object.assign(paperCoursesByScope, { personal: courseId, shared: '', school: '' });
      await loadPaperQuestions();
    })
  )
    dialogOpen.value = true;
}
const paperDialogActive = ref(false);
const paperDialogReady = ref(false);
const previewDialogActive = ref(false);
const reviewDialogActive = ref(false);
const reviewDialogReady = ref(false);
const publicationDialogActive = computed(
  () =>
    paperDialogActive.value ||
    dialogOpen.value ||
    previewDialogActive.value ||
    previewOpen.value ||
    reviewDialogActive.value ||
    reviewOpen.value,
);
const publicationSpotlight = computed<AssessmentSpotlight | undefined>(() => {
  if (
    editPaper.value ||
    publishing.value ||
    questionEditOpen.value ||
    reviewing.value ||
    previewing.value
  )
    return;
  if (previewDialogActive.value || previewOpen.value) return;
  if (reviewDialogActive.value || reviewOpen.value) {
    if (!reviewDialogReady.value || !preflight.value || !currentReview.value) return;
    if (preflight.value.blocked) return 'publish-blocked';
    if (preflight.value.unavailable && !acknowledgeUnavailable.value) return 'publish-unavailable';
    return 'publish-confirm';
  }
  if (
    !dialogOpen.value ||
    !paperDialogReady.value ||
    (guideProgress.value?.step !== 'publish' && guideProgress.value?.step !== 'review')
  )
    return;
  if (previewCurrent.value) return 'publish-review';
  if (chosen.value.length && form.title.trim() && schedulesReady.value) return 'publish-preview';
});
defineExpose({ publicationDialogActive, publicationSpotlight });
async function openEditor(group: PublicationGroup) {
  composeError.value = '';
  reviewError.value = '';
  if (openingEditor.value) return;
  openingEditor.value = true;
  await runAction(async () => {
    const publicationId = group.paper.id;
    const [paper, courses] = await Promise.all([
      request<Omit<EditablePaper, 'publicationId'>>(
        `/assessment/publications/${publicationId}/paper`,
      ),
      request<{ id: string; name: string }[]>('/assessment/questions/courses'),
    ]);
    paperCourses.value = courses;
    paperScope.value = 'personal';
    Object.assign(paperCoursesByScope, {
      personal: courses[0]?.id ?? 'unassigned',
      shared: '',
      school: '',
    });
    await loadPaperQuestions();
    smartMode.value = false;
    smartSelection.value = [];
    editPaper.value = { ...paper, publicationId };
    loadedDraft.value = undefined;
    preview.value = undefined;
    resetQuestionFilters();
    restorePublishedPaper();
    Object.assign(form, {
      title: paper.title,
      mode: paper.mode,
      durationMinutes: paper.durationMinutes,
    });
    dialogOpen.value = true;
  });
  openingEditor.value = false;
}
function applyDraft(draft: DraftDetail) {
  smartMode.value = false;
  smartSelection.value = [];
  resetSettings();
  loadedDraft.value = draft;
  replaceDraftQuestions.value = false;
  draftId.value = draft.id;
  draft.questions.forEach((body) => settingsFor({ id: body.id, body }));
  Object.assign(form, {
    title: draft.title,
    mode: draft.mode,
    durationMinutes: draft.duration_minutes,
    examScoreRelease:
      draft.exam_score_release ??
      (draft.mode === 'exam' && draft.answer_release === 'on_submit' ? 'on_submit' : 'after_class'),
    examReviewRelease: draft.exam_review_release ?? 'manual',
    requireGradeReview:
      draft.mode === 'exam' && draft.exam_score_release ? !!draft.exam_grade_check_required : true,
    practiceFeedback: draft.practice_feedback ?? defaultPracticeFeedback,
    gradeThresholds: { ...(draft.gradeThresholds ?? defaultGradeThresholds) },
  });
  preview.value = undefined;
}
watch(
  () => form.mode,
  (mode) => {
    if (mode !== 'exam') smartMode.value = false;
  },
);
function applySmartPaper(
  rows: { question: BankQuestion; points: number }[],
  quota: SmartPaperQuota,
) {
  smartQuota.value = quota;
  smartSelection.value = rows.map(({ question, points }) => {
    settingsFor(question).score = points;
    return question;
  });
  preview.value = undefined;
}
async function loadDraft(value: string) {
  smartMode.value = false;
  smartSelection.value = [];
  loadedDraft.value = undefined;
  replaceDraftQuestions.value = false;
  preview.value = undefined;
  selection.value = [];
  resetSettings();
  if (!value) return;
  loadingDraft.value = true;
  const ok = await runAction(async () => {
    const draft = await request<DraftDetail>(`/assessment/paper-drafts/${value}`);
    if (draftId.value === value) applyDraft(draft);
  });
  if (!ok && draftId.value === value) draftId.value = '';
  loadingDraft.value = false;
}
function changeDraftQuestions() {
  if (replaceDraftQuestions.value && loadedDraft.value) {
    applyDraft(loadedDraft.value);
    return;
  }
  selection.value = [];
  preview.value = undefined;
  replaceDraftQuestions.value = true;
}
async function saveDraft() {
  savingDraft.value = true;
  composeError.value = '';
  const draft = loadedDraft.value;
  try {
    const saved = await request<DraftDetail>(
      draft ? `/assessment/paper-drafts/${draft.id}` : '/assessment/paper-drafts',
      draft ? 'PUT' : 'POST',
      {
        ...questionRequest.value,
        title: form.title,
        mode: form.mode,
        durationMinutes: form.durationMinutes,
        examScoreRelease: form.mode === 'exam' ? form.examScoreRelease : undefined,
        examReviewRelease: form.mode === 'exam' ? form.examReviewRelease : undefined,
        requireGradeReview: form.mode === 'exam' ? form.requireGradeReview : undefined,
        practiceFeedback: form.mode === 'practice' ? form.practiceFeedback : undefined,
        gradeThresholds: { ...form.gradeThresholds },
        revision: draft?.revision,
      },
    );
    drafts.value = [saved, ...drafts.value.filter((item) => item.id !== saved.id)];
    applyDraft(saved);
    ElMessage.success('试卷草稿已保存');
  } catch (error) {
    composeError.value = actionError(error, '草稿未保存，请重试。');
  } finally {
    savingDraft.value = false;
  }
}
async function previewPaper() {
  const selectionFingerprint = fingerprint.value;
  previewing.value = true;
  composeError.value = '';
  try {
    const result = await request<NonNullable<typeof preview.value>>(
      editPaper.value
        ? `/assessment/publications/${editPaper.value.publicationId}/paper/preview`
        : '/assessment/publications/preview',
      'POST',
      questionRequest.value,
    );
    preview.value = result;
    previewFingerprint.value = selectionFingerprint;
    // Keep the sampled order, but let teachers check images immediately without paging through text.
    previewNumber.value = pictureQuestionNumbers.value[0] ?? 1;
    previewResponses.value = {};
    previewMarks.value = {};
    previewExclusions.value = {};
    previewOpen.value = true;
    if (!editPaper.value) advanceGuide({ type: 'previewed' });
  } catch (error) {
    composeError.value = actionError(error, '试卷预览未生成，请重试。');
  } finally {
    previewing.value = false;
  }
}
async function publish() {
  if (editPaper.value) {
    publishing.value = true;
    const success = await runAction(
      () =>
        request(`/assessment/publications/${editPaper.value!.publicationId}/paper`, 'PUT', {
          ...questionRequest.value,
          title: form.title,
          previewSignature: preview.value?.signature,
        }),
      '试卷已更新，适用于该批次的所有班级',
    );
    publishing.value = false;
    if (success) {
      dialogOpen.value = false;
      await load();
    }
    return;
  }
  if (!currentReview.value || !preflight.value || preflight.value.blocked || publishing.value)
    return;
  if (preflight.value.unavailable && !acknowledgeUnavailable.value) return;
  const body = {
    ...publicationRequest(),
    preflightSignature: preflight.value.signature,
    acknowledgeUnavailable: acknowledgeUnavailable.value,
  };
  const requestFingerprint = JSON.stringify(body);
  if (requestFingerprint !== lastPublishFingerprint) {
    lastPublishFingerprint = requestFingerprint;
    publishRequestKey = Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) =>
      byte.toString(16).padStart(2, '0'),
    ).join('');
  }
  publishing.value = true;
  reviewError.value = '';
  try {
    const result = await request<{ publications: { id: string; students: number }[] }>(
      '/assessment/publications/batch',
      'POST',
      { ...body, requestKey: publishRequestKey },
    );
    const students = result.publications.reduce((total, row) => total + row.students, 0);
    ElMessage.success(`已发布到 ${result.publications.length} 个班级，覆盖 ${students} 人次`);
    advanceGuide({ type: 'published' });
    lastPublishFingerprint = '';
    reviewOpen.value = false;
    dialogOpen.value = false;
    await load();
  } catch (error) {
    if (error instanceof ApiError && error.status === 409) {
      preflight.value = undefined;
      reviewError.value = `${error.message} 请返回修改并重新核对，已保留组卷内容。`;
    } else reviewError.value = actionError(error, '发布请求未完成，请查看网络后重试。');
  } finally {
    publishing.value = false;
  }
}
function publicationRequest() {
  return {
    title: form.title,
    mode: form.mode,
    durationMinutes: form.durationMinutes,
    examScoreRelease: form.mode === 'exam' ? form.examScoreRelease : undefined,
    examReviewRelease: form.mode === 'exam' ? form.examReviewRelease : undefined,
    requireGradeReview: form.mode === 'exam' ? form.requireGradeReview : undefined,
    practiceFeedback: form.mode === 'practice' ? form.practiceFeedback : undefined,
    gradeThresholds: { ...form.gradeThresholds },
    targets: targets.value,
    ...questionRequest.value,
    previewSignature: preview.value?.signature,
  };
}
async function openReview() {
  if (editPaper.value) return publish();
  if (
    reviewing.value ||
    !previewCurrent.value ||
    !schedulesReady.value ||
    !gradeThresholdsReady.value
  )
    return;
  reviewing.value = true;
  composeError.value = '';
  reviewError.value = '';
  preflight.value = undefined;
  acknowledgeUnavailable.value = false;
  const body = publicationRequest();
  const fingerprint = JSON.stringify(body);
  try {
    const result = await request<PublicationPreflight>(
      '/assessment/publications/batch/preflight',
      'POST',
      body,
    );
    if (!dialogOpen.value || fingerprint !== JSON.stringify(publicationRequest())) return;
    preflight.value = result;
    reviewFingerprint.value = fingerprint;
    reviewOpen.value = true;
  } catch (error) {
    composeError.value = actionError(error, '暂时无法核对发布，请重试。');
  } finally {
    reviewing.value = false;
  }
}
function openMonitor(task: Publication, showUnsubmitted = false) {
  monitorTask.value = task;
  monitorUnsubmitted.value = showUnsubmitted;
  monitorOpen.value = true;
}
function openMakeup(task: Publication, studentIds: string[] = []) {
  makeupSource.value = task;
  makeupStudents.value = studentIds;
  makeupOpen.value = true;
}
function openGradeReview(task: Publication) {
  gradeReviewTask.value = task;
  gradeReviewOpen.value = true;
}
function examScoreStatus(task: Publication) {
  if (
    task.exam_score_release === 'on_submit' ||
    (!task.exam_score_release && task.answer_release !== 'after_close')
  )
    return '交卷即可见';
  if (task.scores_open) return '已公布';
  if (task.exam_grade_check_required && !task.exam_grades_verified_at) return '待核对';
  return task.exam_score_release === 'manual' ? '待手动公布' : '本班结束后公布';
}
function examReviewStatus(task: Publication) {
  if (task.exam_review_release === 'never') return '不开放';
  if (!task.exam_review_release && task.answer_release !== 'after_close') return '交卷即可见';
  if (task.review_open) return '已开放';
  if (task.exam_review_release === 'manual') return '待手动开放';
  if (status(task) === '已结束' && !task.scores_open) return '待成绩公布';
  return '结束且公布成绩后开放';
}
async function releaseExam(task: Publication, target: 'score' | 'review') {
  const action = target === 'score' ? '公布成绩' : '开放答案与解析';
  if (target === 'review') {
    if (checkingReviewId.value) return;
    checkingReviewId.value = task.id;
    try {
      const readiness = await request<{ reviewBlock: string; alreadyOpen: boolean }>(
        `/assessment/publications/${task.id}/exam-release`,
      );
      task.exam_review_block = readiness.reviewBlock;
      if (readiness.alreadyOpen) {
        ElMessage.success('答案与解析已开放');
        await load();
        return;
      }
      if (readiness.reviewBlock) {
        ElMessage.warning({ message: readiness.reviewBlock, duration: 6500 });
        return;
      }
    } catch (error) {
      ElMessage.error(
        error instanceof Error ? error.message : '无法检查解析开放条件，请稍后重试。',
      );
      return;
    } finally {
      checkingReviewId.value = undefined;
    }
  }
  try {
    await ElMessageBox.confirm(
      `确认向「${task.class_name}」${action}？学生已经查看的内容无法收回。`,
      action,
      { type: 'warning', confirmButtonText: action, cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  if (
    await runAction(
      () => request(`/assessment/publications/${task.id}/exam-release`, 'POST', { target }),
      `${action}成功`,
    )
  )
    await load();
}
function feedbackLabel(task: Publication) {
  return practiceFeedbackLabels[task.practice_feedback ?? defaultPracticeFeedback];
}
async function toggleLeaderboard(task: Publication) {
  if (savingBoardId.value) return;
  const enabled = !task.leaderboard_enabled;
  try {
    await ElMessageBox.confirm(
      enabled
        ? `开启后，「${task.class_name}」已交卷且可查看成绩的学生，都能看到本次榜单上的姓名和分数，包括已有答卷。确定开启？`
        : '关闭后，学生将不能查看本次的实名榜单，个人名次保持不变。',
      enabled ? '开启实名榜单' : '关闭实名榜单',
      {
        confirmButtonText: enabled ? '确认开启' : '确认关闭',
        cancelButtonText: '取消',
        type: 'warning',
      },
    );
  } catch {
    return;
  }
  savingBoardId.value = task.id;
  try {
    const updated = await runAction(
      () => request(`/assessment/publications/${task.id}/leaderboard`, 'PUT', { enabled }),
      enabled ? '实名榜单已开启' : '实名榜单已关闭',
    );
    if (updated) task.leaderboard_enabled = enabled ? 1 : 0;
  } finally {
    savingBoardId.value = undefined;
  }
}
function openFeedback(task: Publication) {
  feedbackTask.value = task;
  editedFeedback.value = task.practice_feedback ?? defaultPracticeFeedback;
  feedbackDialog.value = true;
}
async function saveFeedback() {
  const task = feedbackTask.value;
  if (!task || feedbackSaving.value) return;
  feedbackSaving.value = true;
  const success = await runAction(
    () =>
      request(`/assessment/publications/${task.id}/practice-feedback`, 'PUT', {
        practiceFeedback: editedFeedback.value,
      }),
    '交卷反馈已更新',
  );
  feedbackSaving.value = false;
  if (success) {
    feedbackDialog.value = false;
    await load();
  }
}
async function close(row: Publication) {
  if (closePreviewId.value || closingTask.value || receiptOpen.value) return;
  closePreviewId.value = row.id;
  try {
    await runAction(async () => {
      const preview = await request<ClosePreview>(
        `/assessment/publications/${row.id}/close-preview`,
      );
      if (preview.alreadyEnded) {
        await load();
        const updated = publications.value.find((task) => task.id === row.id);
        if (updated?.status === 'closed') await openReceipt(updated);
        else ElMessage.info('该班本次答题已经结束。');
        return;
      }
      closingTask.value = row;
      closePreview.value = preview;
      closeOpen.value = true;
    });
  } finally {
    closePreviewId.value = undefined;
  }
}
async function confirmClose() {
  const task = closingTask.value;
  if (!task || closeBusy.value) return;
  closeBusy.value = true;
  try {
    await runAction(async () => {
      const receipt = await request<AssessmentCloseReceipt>(
        `/assessment/publications/${task.id}/close`,
        'POST',
      );
      closeReceipt.value = receipt;
      receiptTask.value = { ...task, status: 'closed' };
      closeOpen.value = false;
      void load();
    });
  } finally {
    closeBusy.value = false;
  }
}
function finishCloseConfirmation() {
  closingTask.value = undefined;
  closePreview.value = undefined;
  if (closeReceipt.value && receiptTask.value) receiptOpen.value = true;
}
async function openReceipt(task: Publication) {
  if (loadingReceiptId.value) return;
  loadingReceiptId.value = task.id;
  try {
    await runAction(async () => {
      const receipt = await request<AssessmentCloseReceipt>(
        `/assessment/publications/${task.id}/close-result`,
      );
      closeReceipt.value = receipt;
      receiptTask.value = task;
      receiptOpen.value = true;
    });
  } finally {
    loadingReceiptId.value = undefined;
  }
}
async function refreshReceipt() {
  const task = receiptTask.value;
  if (!task || loadingReceiptId.value) return;
  loadingReceiptId.value = task.id;
  try {
    await runAction(async () => {
      const receipt = await request<AssessmentCloseReceipt>(
        `/assessment/publications/${task.id}/close-result`,
      );
      if (receiptOpen.value && receiptTask.value?.id === task.id) closeReceipt.value = receipt;
    });
  } finally {
    loadingReceiptId.value = undefined;
  }
}
function followReceipt(action: 'roster' | 'makeup') {
  const task = receiptTask.value;
  const receipt = closeReceipt.value;
  if (!task || !receipt) return;
  nextReceiptAction = () => {
    if (action === 'roster') openMonitor(task, true);
    else openMakeup(task, receipt.unsubmittedStudentIds);
  };
  receiptOpen.value = false;
}
function finishReceipt() {
  const action = nextReceiptAction;
  nextReceiptAction = undefined;
  receiptTask.value = undefined;
  closeReceipt.value = undefined;
  action?.();
}
function status(row: Publication) {
  if (
    row.mode === 'exam' &&
    row.status !== 'closed' &&
    Date.now() >= Date.parse(row.closes_at) &&
    row.effective_closes_at &&
    Date.now() < Date.parse(row.effective_closes_at)
  )
    return '个人延时中';
  if (row.status === 'closed' || Date.now() >= Date.parse(row.closes_at)) return '已结束';
  return Date.now() < Date.parse(row.opens_at) ? '待开放' : '开放中';
}
function taskKind(row: Publication) {
  return row.purpose === 'makeup'
    ? '补测'
    : row.purpose === 'correction'
      ? '订正'
      : row.mode === 'exam'
        ? '考试'
        : '练习';
}
function sumParticipation(group: PublicationGroup, field: 'student_count' | 'submitted_count') {
  return group.classes.reduce((total, row) => total + (row[field] ?? 0), 0);
}
onMounted(load);
</script>
<template>
  <section class="panel publication-panel">
    <div class="publication-toolbar">
      <div>
        <h2>发布到班级</h2>
        <p class="muted">同批发布的一套卷只显示一次。展开后可查看授权班级、作答时间和进度。</p>
      </div>
      <div class="toolbar">
        <el-button @click="load">刷新进度</el-button
        ><el-button
          type="primary"
          :disabled="openingEditor"
          :data-assessment-spotlight="
            guideProgress?.step === 'review' ? 'publish-resume' : 'publish-entry'
          "
          @click="open"
          ><Plus :size="16" />发布练习 / 考试</el-button
        >
      </div>
    </div>
    <div class="publication-filters" role="group" aria-label="筛选发布记录">
      <el-select
        v-model="filters.classId"
        clearable
        filterable
        placeholder="全部班级"
        aria-label="发布记录班级"
      >
        <el-option
          v-for="item in publicationClasses"
          :key="item.class_id"
          :label="item.class_name"
          :value="item.class_id!"
        />
      </el-select>
      <el-select
        v-model="filters.grade"
        clearable
        filterable
        placeholder="全部年级"
        aria-label="发布记录年级"
      >
        <el-option v-for="grade in publicationGrades" :key="grade" :label="grade" :value="grade" />
      </el-select>
      <el-input
        v-model="filters.chapter"
        clearable
        placeholder="搜索章节或知识点"
        aria-label="搜索发布记录章节"
      />
      <el-button
        v-if="filters.classId || filters.grade || filters.chapter"
        link
        type="primary"
        @click="Object.assign(filters, { classId: '', grade: '', chapter: '' })"
        >清空条件</el-button
      >
      <span class="muted publication-count">共 {{ filteredGroups.length }} 套试卷</span>
    </div>
    <el-table
      v-loading="loading"
      :data="visibleGroups"
      row-key="key"
      :expand-row-keys="expandedRows"
      :empty-text="
        groups.length ? '没有符合这些条件的试卷。' : '还没有发布记录。先准备题目，再发布给班级。'
      "
      @expand-change="syncExpandedRows"
    >
      <el-table-column type="expand">
        <template #default="{ row: group }">
          <div class="publication-class-details">
            <el-table :data="group.classes" size="small" row-key="id" aria-label="授权班级明细">
              <el-table-column prop="class_name" label="授权班级" min-width="125" />
              <el-table-column label="开放时间" min-width="200"
                ><template #default="{ row }"
                  >{{ assessmentTime(row.opens_at) }} — {{ assessmentTime(row.closes_at) }}
                  <p v-if="row.mode === 'exam'" class="muted">
                    限时 {{ row.duration_minutes }} 分钟
                  </p>
                  <p v-else class="muted">交卷后 · {{ feedbackLabel(row) }}</p></template
                ></el-table-column
              ><el-table-column label="参与情况" width="190"
                ><template #default="{ row }"
                  ><strong>{{ row.submitted_count }} / {{ row.student_count }} 已交卷</strong>
                  <p class="muted">
                    {{
                      status(row) === '已结束'
                        ? '未交卷 ' + Math.max(0, row.student_count - row.submitted_count)
                        : '作答中 ' + (row.working_count ?? 0)
                    }}
                    · 未开始 {{ Math.max(0, row.student_count - row.started_count) }}
                  </p></template
                ></el-table-column
              ><el-table-column label="测评与发布状态" min-width="210"
                ><template #default="{ row }"
                  ><dl class="publication-state-list">
                    <div>
                      <dt>作答</dt>
                      <dd>
                        <el-tag
                          size="small"
                          :type="status(row) === '开放中' ? 'success' : 'info'"
                          >{{ status(row) }}</el-tag
                        >
                      </dd>
                    </div>
                    <template v-if="row.mode === 'exam'">
                      <div>
                        <dt>分数</dt>
                        <dd>
                          {{ examScoreStatus(row)
                          }}<small>{{
                            row.leaderboard_enabled ? '可见分数后可看实名榜' : '实名榜未开启'
                          }}</small>
                        </dd>
                      </div>
                      <div>
                        <dt>答案与解析</dt>
                        <dd>{{ examReviewStatus(row) }}</dd>
                      </div>
                    </template>
                  </dl></template
                ></el-table-column
              ><el-table-column label="操作" min-width="320"
                ><template #default="{ row }"
                  ><div class="publication-actions">
                    <el-button link type="primary" @click="openMonitor(row)"
                      ><Activity :size="15" />测评监控</el-button
                    ><el-button link type="primary" @click="emit('records', row.id, 'list')"
                      ><ClipboardList :size="15" />查看答卷</el-button
                    ><el-button link type="primary" @click="openDisplay(row)"
                      ><MonitorUp :size="15" />成绩大屏</el-button
                    ><el-button
                      link
                      type="primary"
                      :disabled="pdfBusy"
                      @click="downloadPaperPdf('blank', row)"
                      >A4 试卷</el-button
                    ><el-button
                      link
                      type="primary"
                      :disabled="pdfBusy"
                      @click="downloadPaperPdf('key', row)"
                      >参考答案</el-button
                    ><el-button link type="primary" @click="emit('records', row.id, 'analysis')"
                      ><BarChart3 :size="15" />学情分析</el-button
                    ><TeachingReport v-if="status(row) === '已结束'" kind="assessment" :source-id="row.id" compact />
        <el-button
                      v-if="row.mode === 'exam' && row.purpose !== 'makeup'"
                      link
                      type="primary"
                      @click="openMakeup(row)"
                      >安排补测</el-button
                    ><el-button
                      v-if="row.mode === 'exam'"
                      link
                      type="primary"
                      @click="openGradeReview(row)"
                      >成绩核对</el-button
                    ><el-button
                      v-if="row.mode === 'practice'"
                      link
                      type="primary"
                      @click="openFeedback(row)"
                      >交卷反馈</el-button
                    ><el-button
                      v-if="!row.purpose || row.purpose === 'regular'"
                      link
                      type="primary"
                      :disabled="
                        !!savingBoardId ||
                        (row.mode === 'practice' &&
                          !row.leaderboard_enabled &&
                          row.practice_feedback &&
                          !['score_and_explanation', 'score_only'].includes(row.practice_feedback))
                      "
                      @click="toggleLeaderboard(row)"
                      >{{ row.leaderboard_enabled ? '关闭实名榜' : '开启实名榜' }}</el-button
                    ><el-button
                      v-if="
                        row.exam_score_release === 'manual' &&
                        !row.exam_scores_released_at &&
                        (!row.exam_grade_check_required || row.exam_grades_verified_at)
                      "
                      link
                      type="primary"
                      @click="releaseExam(row, 'score')"
                      >公布成绩</el-button
                    ><el-button
                      v-if="row.exam_review_release === 'manual' && !row.exam_review_released_at"
                      link
                      :type="row.exam_review_block ? 'warning' : 'primary'"
                      :loading="checkingReviewId === row.id"
                      @click="releaseExam(row, 'review')"
                      >{{
                        row.exam_review_block ? '查看解析开放条件' : '开放答案与解析'
                      }}</el-button
                    ><el-button
                      v-if="status(row) !== '已结束'"
                      link
                      type="danger"
                      :loading="closePreviewId === row.id"
                      :disabled="!!closePreviewId && closePreviewId !== row.id"
                      @click="close(row)"
                      >{{ row.mode === 'exam' ? '结束考试' : '结束练习' }}</el-button
                    ><el-button
                      v-else-if="row.status === 'closed'"
                      link
                      type="primary"
                      :loading="loadingReceiptId === row.id"
                      @click="openReceipt(row)"
                      >收卷结果</el-button
                    >
                  </div></template
                ></el-table-column
              >
            </el-table>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="试卷" min-width="220">
        <template #default="{ row: group }">
          <strong>{{ group.paper.title }}</strong>
          <p class="muted">
            {{ taskKind(group.paper) }} · {{ group.paper.question_count }} 题 /
            {{ group.paper.maximum_score }} 分
          </p>
          <p v-if="group.paper.source_title" class="muted">
            原任务 · {{ group.paper.source_title }}
          </p>
        </template>
      </el-table-column>
      <el-table-column label="授权班级" min-width="240">
        <template #default="{ row: group }">
          <div class="publication-class-tags">
            <el-tag
              v-for="target in group.classes.slice(0, 3)"
              :key="target.id"
              size="small"
              effect="plain"
              >{{ target.class_name }}</el-tag
            >
            <span v-if="group.classes.length > 3" class="muted"
              >另有 {{ group.classes.length - 3 }} 个</span
            >
          </div>
          <el-button
            link
            type="primary"
            :aria-expanded="expandedRows.includes(group.key)"
            @click="toggleClasses(group.key)"
          >
            {{
              expandedRows.includes(group.key) ? '收起班级' : `查看 ${group.classes.length} 个班级`
            }}
          </el-button>
        </template>
      </el-table-column>
      <el-table-column label="章节" min-width="160">
        <template #default="{ row: group }">
          <span :title="group.paper.chapters?.join('、')">{{
            group.paper.chapters?.slice(0, 2).join('、') || '未标注'
          }}</span>
          <span v-if="group.paper.chapters?.length > 2" class="muted"> 等</span>
        </template>
      </el-table-column>
      <el-table-column label="交卷进度" min-width="110">
        <template #default="{ row: group }">
          {{ sumParticipation(group, 'submitted_count') }} /
          {{ sumParticipation(group, 'student_count') }} 已交卷
        </template>
      </el-table-column>
      <el-table-column label="试卷操作" min-width="135">
        <template #default="{ row: group }">
          <el-button
            v-if="group.paper.paper_editable"
            link
            type="primary"
            :disabled="openingEditor"
            @click="openEditor(group)"
            >修改试卷</el-button
          >
          <span
            v-else
            class="muted"
            title="仅发布人或管理员可修改无人开答、未结束且无补测或订正的原卷"
            >不可修改</span
          >
        </template>
      </el-table-column>
    </el-table>
    <el-pagination
      v-if="filteredGroups.length > pageSize"
      v-model:current-page="page"
      class="publication-pagination"
      background
      layout="prev, pager, next"
      :page-size="pageSize"
      :total="filteredGroups.length"
    />
  </section>
  <el-dialog
    v-model="closeOpen"
    :title="closingTask?.mode === 'exam' ? '结束本班考试？' : '结束本班练习？'"
    width="600"
    :close-on-click-modal="false"
    :close-on-press-escape="!closeBusy"
    :show-close="!closeBusy"
    @closed="finishCloseConfirmation"
  >
    <template v-if="closingTask && closePreview">
      <p class="close-task-name">
        <strong>{{ closingTask.class_name }}</strong> · {{ closingTask.title }}
      </p>
      <dl class="close-task-counts" aria-label="本班交卷情况">
        <div>
          <dt>已交卷</dt>
          <dd>
            {{ closePreview.counts.submitted }} <small>人</small>
            <span>已交卷的记录保留</span>
          </dd>
        </div>
        <div :class="{ 'close-task-working': closePreview.counts.working > 0 }">
          <dt>正在作答</dt>
          <dd>
            {{ closePreview.counts.working }} <small>人</small>
            <span>结束后不能再交卷</span>
          </dd>
        </div>
        <div>
          <dt>未开始</dt>
          <dd>
            {{ closePreview.counts.not_started }} <small>人</small>
            <span>结束后不能进入</span>
          </dd>
        </div>
      </dl>
      <p
        v-if="closePreview.counts.awaiting_timeout || closePreview.counts.closed"
        class="close-task-extra muted"
      >
        <span v-if="closePreview.counts.awaiting_timeout"
          >另有 {{ closePreview.counts.awaiting_timeout }} 人已到时，仍按到时规则结算。</span
        >
        <span v-if="closePreview.counts.closed"
          >另有 {{ closePreview.counts.closed }} 人的答卷已关闭。</span
        >
      </p>
      <div class="close-task-note">
        <TriangleAlert :size="18" aria-hidden="true" />
        <div>
          <strong>只结束本班，其他班不受影响。结束后不能撤销。</strong>
          <p v-if="closingTask.mode === 'exam'">
            尚未到时的答卷不会自动提交或计分；个人延时也会停止。
          </p>
          <p v-else>未交卷且尚未到时的答卷不会自动提交或计分。</p>
        </div>
      </div>
      <section class="close-task-results" aria-labelledby="close-results-title">
        <h3 id="close-results-title">已交卷的学生，结束后能看到什么？</h3>
        <dl v-if="closeResultRows.length">
          <div v-for="row in closeResultRows" :key="row.label">
            <dt>{{ row.label }}</dt>
            <dd :class="{ 'close-result-hidden': row.state === 'not_shown' }">
              {{ closeVisibilityLabels[row.state] }}
            </dd>
          </div>
        </dl>
        <p v-else class="muted">是否显示成绩、排名与解析，以本班的发布设置为准。</p>
      </section>
      <p class="close-task-timestamp muted">
        人数为打开窗口时的统计，确认结束时以最新交卷状态为准。
      </p>
    </template>
    <template #footer>
      <el-button :disabled="closeBusy" @click="closeOpen = false">暂不结束</el-button>
      <el-button type="danger" :loading="closeBusy" :disabled="!closePreview" @click="confirmClose">
        {{ closingTask?.mode === 'exam' ? '结束本班考试' : '结束本班练习' }}
      </el-button>
    </template>
  </el-dialog>
  <AssessmentCloseReceiptDialog
    v-if="receiptTask && closeReceipt"
    v-model="receiptOpen"
    :task="receiptTask"
    :receipt="closeReceipt"
    :refreshing="!!loadingReceiptId"
    @refresh="refreshReceipt"
    @roster="followReceipt('roster')"
    @makeup="followReceipt('makeup')"
    @closed="finishReceipt"
  />
  <el-dialog
    v-model="dialogOpen"
    :destroy-on-close="true"
    :title="editPaper ? '修改已发布试卷' : '组卷与发布'"
    width="1000"
    top="3vh"
    :close-on-click-modal="false"
    @open="paperDialogActive = true"
    @opened="paperDialogReady = true"
    @close="paperDialogReady = false"
    @closed="paperDialogActive = false"
    ><el-form label-position="top"
      ><el-alert
        v-if="editPaper"
        type="info"
        :closable="false"
        title="保存后，以下班级将使用更新后的试卷。"
        :description="editPaper.classNames.join('、') + '。班级名单和开放时间不变。'"
        class="publication-edit-note"
      />
      <el-alert
        v-if="
          !editPaper &&
          guideActive &&
          (guideProgress?.step === 'publish' || guideProgress?.step === 'review')
        "
        class="publication-edit-note"
        type="success"
        :closable="false"
        :title="
          previewCurrent
            ? '试卷已预览。继续核对各班的发布信息。'
            : '先填写任务名称，选择班级并设置开放时间，再勾选需要的题目。'
        "
      />
      <el-form-item v-if="!editPaper" label="试卷来源">
        <el-select
          v-model="draftId"
          clearable
          :disabled="loadingDraft"
          placeholder="从题库选题，也可选择已保存的草稿"
          @change="loadDraft"
        >
          <el-option
            v-for="draft in drafts"
            :key="draft.id"
            :value="draft.id"
            :label="`${draft.title} · ${draft.question_count} 题 / ${draft.maximum_score} 分`"
          />
        </el-select>
      </el-form-item>
      <div class="publication-fields">
        <el-form-item label="任务名称"
          ><el-input
            v-model="form.title"
            maxlength="120"
            placeholder="例如：第3课 文件管理练习" /></el-form-item
        ><el-form-item v-if="!editPaper" label="发布班级"
          ><el-select
            v-model="classIds"
            multiple
            filterable
            aria-label="发布班级"
            placeholder="选择一个或多个班级"
            ><el-option
              v-for="row in classes"
              :key="row.id"
              :label="row.name"
              :value="row.id" /></el-select
        ></el-form-item>
      </div>
      <div v-if="!editPaper" class="publication-fields publication-time-fields">
        <el-form-item label="模式"
          ><el-radio-group v-model="form.mode"
            ><el-radio-button value="practice">练习</el-radio-button
            ><el-radio-button value="exam">考试</el-radio-button></el-radio-group
          ></el-form-item
        ><el-form-item :label="classIds.length > 1 ? '统一开放开始' : '开放开始'"
          ><el-date-picker
            v-model="form.opensAt"
            type="datetime"
            placeholder="开放时间" /></el-form-item
        ><el-form-item :label="classIds.length > 1 ? '统一开放结束' : '开放结束'"
          ><el-date-picker
            v-model="form.closesAt"
            type="datetime"
            placeholder="截止时间" /></el-form-item
        ><el-form-item v-if="!editPaper" label="作答时长（分钟）"
          ><el-input-number v-model="form.durationMinutes" :min="1" :max="180" :precision="0"
        /></el-form-item>
      </div>
      <PracticeFeedbackSelect
        v-if="!editPaper && form.mode === 'practice'"
        v-model="form.practiceFeedback"
      />
      <details v-if="!editPaper" class="publication-grade-thresholds">
        <summary>
          学情分析分档
          <small v-if="gradeThresholdsReady">
            及格 {{ form.gradeThresholds.pass }}% · 优秀 {{ form.gradeThresholds.excellent }}% ·
            满分档 {{ form.gradeThresholds.top }}%
          </small>
        </summary>
        <p class="muted">
          按试卷满分的百分比计算。例如：满分 50 分，默认及格线为 30
          分。分档只影响学情统计，不改变学生得分。
        </p>
        <div class="publication-grade-fields">
          <el-form-item label="及格线（%）">
            <el-input-number
              v-model="form.gradeThresholds.pass"
              :min="1"
              :max="98"
              :precision="0"
              aria-label="及格线百分比"
            />
          </el-form-item>
          <el-form-item label="优秀线（%）">
            <el-input-number
              v-model="form.gradeThresholds.excellent"
              :min="2"
              :max="99"
              :precision="0"
              aria-label="优秀线百分比"
            />
          </el-form-item>
          <el-form-item label="满分档线（%）">
            <el-input-number
              v-model="form.gradeThresholds.top"
              :min="3"
              :max="100"
              :precision="0"
              aria-label="满分档线百分比"
            />
          </el-form-item>
          <el-button link @click="form.gradeThresholds = { ...defaultGradeThresholds }"
            >恢复默认</el-button
          >
        </div>
        <p v-if="!gradeThresholdsReady" class="publication-warning" role="alert">
          请填写整数，且及格线须低于优秀线，优秀线须低于满分档线。
        </p>
        <small v-else-if="form.gradeThresholds.top !== 100" class="muted"
          >低于 100% 时，报表会显示「满分档占比」，不把它称为满分率。</small
        >
      </details>
      <ExamReleaseFields
        v-if="!editPaper && form.mode === 'exam'"
        v-model:score="form.examScoreRelease"
        v-model:review="form.examReviewRelease"
        v-model:grade-check="form.requireGradeReview"
      />
      <div v-if="!editPaper && (classIds.length > 1 || separateSchedules)" class="class-schedules">
        <el-checkbox v-model="separateSchedules">为各班设置不同的开放时间</el-checkbox>
        <div v-if="separateSchedules" class="class-schedule-list">
          <div v-for="row in chosenClasses" :key="row.id" class="class-schedule-row">
            <strong>{{ row.name }}</strong>
            <el-date-picker
              type="datetime"
              :model-value="scheduleFor(row.id).opensAt"
              :aria-label="`${row.name}开放开始`"
              placeholder="开放开始"
              @update:model-value="updateSchedule(row.id, 'opensAt', $event)"
            />
            <el-date-picker
              type="datetime"
              :model-value="scheduleFor(row.id).closesAt"
              :aria-label="`${row.name}开放结束`"
              placeholder="开放结束"
              @update:model-value="updateSchedule(row.id, 'closesAt', $event)"
            />
          </div>
        </div>
      </div>
      <el-alert
        v-if="!editPaper"
        :title="
          form.mode === 'practice'
            ? '练习允许暂停和重做；交卷前不显示任何反馈。'
            : '考试只允许提交一次；交卷前隐藏答案和解析，限时结束自动交卷。'
        "
        description="题目随机；判断题选项固定为「正确、错误」，其他选项按题目设置排列。开答后固定。"
        :closable="false"
        type="info"
      />
      <div class="publication-selection">
        <strong>{{ loadedDraft && !replaceDraftQuestions ? '草稿题目' : '选择题目' }}</strong
        ><el-button v-if="editPaper" link type="primary" @click="restorePublishedPaper"
          >恢复原卷题目</el-button
        >
        <el-button v-if="loadedDraft" link type="primary" @click="changeDraftQuestions">{{
          replaceDraftQuestions ? '恢复草稿题目' : '从题库重新选题'
        }}</el-button
        ><span>已选 {{ chosen.length }} 题 · 满分 {{ selectedPoints }} 分</span>
      </div>
      <div v-if="form.mode === 'exam' && !editPaper && !loadedDraft" class="paper-selection-mode">
        <el-radio-group v-model="smartMode" aria-label="考试组卷方式">
          <el-radio-button :value="false">手动选题</el-radio-button>
          <el-radio-button :value="true">智能组卷</el-radio-button>
        </el-radio-group>
      </div>
      <div
        v-if="!loadedDraft || replaceDraftQuestions"
        class="publication-filters question-filters"
        aria-label="组卷题库"
      >
        <el-select v-model="paperScope" aria-label="组卷题库范围" @change="changePaperSource">
          <el-option value="personal" label="个人题库" />
          <el-option value="shared" label="同科共享" />
          <el-option v-if="appState.user?.role === 'admin'" value="school" label="校内题库" />
        </el-select>
        <el-select v-model="paperSource" aria-label="组卷科目" @change="changePaperSource">
          <el-option v-if="!paperShared" value="unassigned" label="待归类（旧题）" />
          <el-option
            v-for="course in paperCourses"
            :key="course.id"
            :value="course.id"
            :label="course.name"
          />
        </el-select>
      </div>
      <SmartPaperBuilder
        v-if="smartMode"
        :grades="questionGrades"
        :course-id="paperSource"
        :shared="paperShared"
        :mine="paperMine"
        @invalidate="smartSelection = []"
        @generated="applySmartPaper"
      />
      <div
        v-if="!smartMode && (!loadedDraft || replaceDraftQuestions)"
        class="publication-filters question-filters"
        role="group"
        aria-label="筛选组卷题目"
      >
        <el-select
          v-model="questionFilters.grade"
          clearable
          filterable
          placeholder="全部年级"
          aria-label="题目年级"
          @change="questionFilters.chapter = ''"
        >
          <el-option v-for="grade in questionGrades" :key="grade" :label="grade" :value="grade" />
        </el-select>
        <el-select
          v-model="questionFilters.chapter"
          clearable
          filterable
          placeholder="全部章节"
          aria-label="题目章节"
        >
          <el-option
            v-for="chapter in questionChapters"
            :key="chapter"
            :label="chapter"
            :value="chapter"
          />
        </el-select>
        <el-input
          v-model="search"
          clearable
          placeholder="搜索题干、章节或知识点"
          aria-label="搜索组卷题目"
        />
      </div>
      <el-table
        v-if="!smartMode && (!loadedDraft || replaceDraftQuestions)"
        :key="`${paperScope}:${paperSource}`"
        :data="available"
        max-height="330"
        row-key="id"
        @selection-change="updateSelection"
        ><el-table-column
          v-if="!editPaper"
          type="selection"
          :reserve-selection="true"
          width="45"
        /><el-table-column label="题型" width="75"
          ><template #default="{ row }">{{
            questionTypeLabel(row.body.type)
          }}</template></el-table-column
        ><el-table-column label="题干" min-width="280"
          ><template #default="{ row }"
            >{{ row.body.prompt || '图片题'
            }}<el-tag v-if="hasQuestionImage(row.body)" size="small" type="info"
              >含图</el-tag
            ></template
          ></el-table-column
        ><el-table-column prop="grade" label="年级" width="100" /><el-table-column
          prop="chapter"
          label="章节"
          width="140"
        /><el-table-column prop="body.score" label="分值" width="65" />
        <el-table-column v-if="editPaper" label="操作" width="85">
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              :disabled="alreadyInPaper(row)"
              @click="addToPaper(row)"
              >{{ alreadyInPaper(row) ? '已选' : '加入' }}</el-button
            >
          </template>
        </el-table-column>
      </el-table>
      <el-table
        v-if="chosen.length"
        :data="chosen"
        max-height="260"
        row-key="id"
        class="publication-config"
      >
        <el-table-column label="题号" type="index" width="62" />
        <el-table-column label="已选题目" min-width="280" show-overflow-tooltip>
          <template #default="{ row }">
            {{
              (editPaper ? (contentEdits[row.id]?.prompt ?? row.body.prompt) : row.body.prompt) ||
              '图片题'
            }}
            <el-tag v-if="hasQuestionImage(row.body)" size="small" type="info">含图</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="分值" width="125">
          <template #default="{ row }">
            <el-input-number
              v-model="settings[row.id].score"
              :disabled="
                smartMode || row.body.python?.grading === 'auto' || row.body.type === 'diagram'
              "
              :min="1"
              :max="100"
              :precision="0"
              size="small"
              :aria-label="`第 ${chosen.findIndex((item) => item.id === row.id) + 1} 题分值`"
            />
          </template>
        </el-table-column>
        <el-table-column label="锁定选项顺序" width="155">
          <template #default="{ row }">
            <el-checkbox
              v-if="row.body.type === 'single'"
              v-model="settings[row.id].fixedOptionOrder"
              >锁定选项</el-checkbox
            >
            <span v-else class="muted">{{
              row.body.type === 'judgment'
                ? '固定：正确、错误'
                : row.body.type === 'python'
                  ? '空格顺序固定'
                  : row.body.type === 'diagram'
                    ? '词条随机，空位固定'
                    : '排序步骤随机'
            }}</span>
          </template>
        </el-table-column>
        <el-table-column v-if="editPaper" label="操作" width="142">
          <template #default="{ row }">
            <el-button
              v-if="row.body.type !== 'python' && row.body.type !== 'diagram'"
              link
              type="primary"
              @click="openQuestionEdit(row.id, row.body)"
              >改题</el-button
            >
            <el-button link type="danger" @click="removeFromPaper(row.id)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div v-if="previewCurrent" class="publication-preview-status">
        <p>已核对 {{ preview?.questions.length }} 道题 · 满分 {{ preview?.maximumScore }} 分</p>
        <p v-for="warning in preview?.warnings" :key="warning" class="publication-warning">
          {{ warning }}
        </p>
      </div>
    </el-form>
    <p v-if="composeError" class="publication-inline-error" role="alert">{{ composeError }}</p>
    <p v-else-if="nextPublicationStep" class="publication-next-step">{{ nextPublicationStep }}</p>
    <template #footer
      ><el-button :disabled="publishing" @click="dialogOpen = false">取消</el-button
      ><el-button
        v-if="!editPaper"
        :loading="savingDraft"
        :disabled="
          !form.title.trim() ||
          !chosen.length ||
          loadingDraft ||
          publishing ||
          !gradeThresholdsReady
        "
        @click="saveDraft"
      >
        {{ loadedDraft ? '更新试卷草稿' : '保存试卷草稿' }} </el-button
      ><el-button
        data-assessment-spotlight="publish-preview"
        :loading="previewing"
        :disabled="!chosen.length || loadingDraft || publishing"
        @click="previewPaper"
        >学生视角预览</el-button
      ><el-button
        data-assessment-spotlight="publish-review"
        type="primary"
        :loading="publishing || reviewing"
        :disabled="
          !form.title.trim() ||
          (!editPaper && !schedulesReady) ||
          (!editPaper && !gradeThresholdsReady) ||
          !chosen.length ||
          !previewCurrent ||
          savingDraft
        "
        @click="openReview"
        >{{ editPaper ? '保存试卷修改' : '下一步：核对发布' }}</el-button
      ></template
    ></el-dialog
  >
  <el-dialog
    v-model="reviewOpen"
    title="发布前核对"
    width="min(940px, 94vw)"
    append-to-body
    :close-on-click-modal="false"
    :close-on-press-escape="!publishing"
    :show-close="!publishing"
    @open="reviewDialogActive = true"
    @opened="reviewDialogReady = true"
    @close="reviewDialogReady = false"
    @closed="reviewDialogActive = false"
  >
    <div v-if="preflight" class="publication-preflight">
      <el-alert
        v-if="guideActive && !spotlightEnabled"
        class="publication-edit-note"
        type="success"
        :closable="false"
        title="确认前看三项：班级是否正确、何时开放、还有多少学生暂不可登录。"
      />
      <div>
        <strong
          >{{ form.title }} · {{ form.mode === 'exam' ? '考试' : '练习' }} ·
          {{ preview?.questions.length }} 题</strong
        >
        <p class="muted">
          {{ preflight.classes.length }} 个班级 · {{ preflight.eligible }} 人次可登录 ·
          {{ preflight.unavailable }} 人次暂不可登录<span v-if="form.mode === 'exam'">
            · 限时 {{ form.durationMinutes }} 分钟</span
          >
        </p>
      </div>
      <p class="muted">
        学情分档：及格 ≥ {{ form.gradeThresholds.pass }}% · 优秀 ≥
        {{ form.gradeThresholds.excellent }}% · 满分档 ≥ {{ form.gradeThresholds.top }}%
      </p>
      <p v-if="form.mode === 'exam'">
        成绩：{{ examScoreReleaseLabels[form.examScoreRelease]
        }}{{
          form.requireGradeReview && form.examScoreRelease !== 'on_submit' ? '（须教师核对）' : ''
        }}
        · 答案与解析：{{ examReviewReleaseLabels[form.examReviewRelease] }}
      </p>
      <p v-else>交卷后：{{ practiceFeedbackLabels[form.practiceFeedback] }}</p>
      <el-table
        :data="preflight.classes"
        max-height="320"
        aria-label="各班发布前核对"
        empty-text="未选择班级"
      >
        <el-table-column prop="className" label="班级" min-width="118" />
        <el-table-column prop="total" label="名单" width="62" />
        <el-table-column prop="eligible" label="可登录" width="73" />
        <el-table-column prop="unprovisioned" label="未开通" width="75" />
        <el-table-column prop="disabled" label="停用" width="66" />
        <el-table-column label="开放时间（北京时间）" min-width="240">
          <template #default="{ row }"
            >{{ assessmentTime(row.opensAt) }} 至 {{ assessmentTime(row.closesAt) }}</template
          >
        </el-table-column>
      </el-table>
      <el-alert
        v-if="preflight.blocked"
        data-assessment-spotlight="publish-blocked"
        title="至少一个班级没有可登录的学生，请先开通账号或调整目标班级。"
        type="error"
        :closable="false"
      />
      <template v-else-if="preflight.unavailable">
        <el-alert
          title="名单会完整保存，但未开通或停用账号的学生暂时不能作答。"
          type="warning"
          :closable="false"
        />
        <el-checkbox
          v-model="acknowledgeUnavailable"
          data-assessment-spotlight="publish-unavailable"
          >已了解暂不可登录的人数，仍要发布</el-checkbox
        >
      </template>
      <p v-if="!currentReview" class="publication-warning">发布设置已变更，请返回后重新核对。</p>
    </div>
    <p v-if="reviewError" class="publication-inline-error" role="alert">{{ reviewError }}</p>
    <template #footer>
      <el-button :disabled="publishing" @click="reviewOpen = false">返回修改</el-button>
      <el-button :disabled="publishing || !previewCurrent" @click="previewOpen = true"
        >再看学生视角</el-button
      >
      <el-button
        type="primary"
        :loading="publishing"
        data-assessment-spotlight="publish-confirm"
        :disabled="
          !currentReview ||
          preflight?.blocked ||
          (!!preflight?.unavailable && !acknowledgeUnavailable)
        "
        @click="publish"
        >确认发布</el-button
      >
    </template>
  </el-dialog>
  <el-dialog
    v-model="questionEditOpen"
    title="修改本试卷中的题目"
    width="640"
    append-to-body
    @closed="editingQuestion = undefined"
  >
    <el-form v-if="editingQuestion" label-position="top">
      <p class="muted">只修改本批次的试卷，不修改题库；题图和选项图片会保留。</p>
      <el-form-item label="题干"
        ><el-input
          v-model="editingQuestion.form.prompt"
          type="textarea"
          :rows="3"
          maxlength="5000"
          aria-label="修改题干"
      /></el-form-item>
      <template v-if="editingQuestion.question.type !== 'judgment'">
        <el-form-item
          v-for="(option, index) in editingQuestion.question.options"
          :key="option.id"
          :label="`选项 / 步骤 ${option.id}`"
        >
          <el-input v-model="editingQuestion.form.optionTexts[index]" maxlength="2000" />
        </el-form-item>
      </template>
      <el-form-item label="正确答案">
        <el-input
          v-if="editingQuestion.question.type === 'ordering'"
          v-model="correctOrder"
          placeholder="按正确顺序输入编号，以逗号分隔"
        />
        <el-select v-else v-model="editingQuestion.form.correct">
          <el-option
            v-for="(option, index) in editingQuestion.question.options"
            :key="option.id"
            :value="option.id"
            :label="`${option.id} · ${editingQuestion.form.optionTexts[index] || '图片选项'}`"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="解析"
        ><el-input
          v-model="editingQuestion.form.explanation"
          type="textarea"
          :rows="3"
          maxlength="5000"
      /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="questionEditOpen = false">取消</el-button>
      <el-button type="primary" @click="stageQuestionEdit">应用到试卷</el-button>
    </template>
  </el-dialog>
  <el-dialog
    v-model="previewOpen"
    title="学生视角预览"
    width="1000"
    top="5vh"
    append-to-body
    @open="previewDialogActive = true"
    @closed="previewDialogActive = false"
  >
    <div v-if="preview && previewQuestion" class="publication-student-preview">
      <header>
        <div>
          <strong>{{ form.title || '未命名试卷' }}</strong>
          <p>
            仅预览，不保存作答或成绩 · {{ preview.questions.length }} 道题 · 满分
            {{ preview.maximumScore }} 分<span v-if="form.mode === 'exam'">
              · 限时 {{ form.durationMinutes }} 分钟</span
            >
          </p>
        </div>
        <div class="preview-navigation">
          <span v-if="pictureQuestionNumbers.length" class="preview-picture-count">
            <Image :size="16" aria-hidden="true" /> {{ pictureQuestionNumbers.length }} 道图片题
          </span>
          <el-button
            v-if="
              pictureQuestionNumbers.length &&
              (!isPicturePreview || pictureQuestionNumbers.length > 1)
            "
            link
            type="primary"
            @click="jumpToPictureQuestion"
            >{{ isPicturePreview ? '下一道图片题' : '查看图片题' }}</el-button
          >
          <el-select v-model="previewNumber" aria-label="预览题号">
            <el-option
              v-for="(question, index) in preview.questions"
              :key="question.id"
              :label="`第 ${index + 1} 题${hasQuestionImage(question) ? ' · 含图' : ''}`"
              :value="index + 1"
            />
          </el-select>
        </div>
      </header>
      <p v-for="warning in preview.warnings" :key="warning" class="publication-warning">
        {{ warning }}
      </p>
      <AnswerQuestionCard
        :key="previewQuestion.id"
        :question="previewQuestion"
        :index="previewNumber - 1"
        :response="previewResponses[previewQuestion.id]"
        :excluded-options="previewExclusions[previewQuestion.id] ?? []"
        :marked="!!previewMarks[previewQuestion.id]"
        :reviewed="false"
        :readonly="false"
        @answer="previewResponses[previewQuestion.id] = $event"
        @exclude="excludePreviewOption(previewQuestion.id, $event)"
        @mark="previewMarks[previewQuestion.id] = !previewMarks[previewQuestion.id]"
      />
    </div>
    <template #footer>
      <el-button
        :disabled="pdfBusy || !previewCurrent || !!editPaper"
        @click="downloadPaperPdf('blank')"
        >下载 A4 试卷</el-button
      >
      <el-button
        :disabled="pdfBusy || !previewCurrent || !!editPaper"
        @click="downloadPaperPdf('key')"
        >下载参考答案</el-button
      >
      <el-button @click="previewOpen = false">返回组卷</el-button>
    </template>
  </el-dialog>
  <el-dialog
    v-model="feedbackDialog"
    title="修改交卷反馈"
    width="580"
    :close-on-click-modal="false"
  >
    <p v-if="feedbackTask">{{ feedbackTask.title }} · {{ feedbackTask.class_name }}</p>
    <el-form label-position="top">
      <PracticeFeedbackSelect v-model="editedFeedback" />
    </el-form>
    <p class="muted">
      更改会应用到本班这次练习的所有答卷；学生已经看到的内容无法收回。教师端仍可查看完整成绩。
    </p>
    <template #footer>
      <el-button :disabled="feedbackSaving" @click="feedbackDialog = false">取消</el-button>
      <el-button type="primary" :loading="feedbackSaving" @click="saveFeedback">保存</el-button>
    </template>
  </el-dialog>
  <AssessmentFollowupDialog
    v-if="makeupOpen && makeupSource"
    v-model="makeupOpen"
    :source="makeupSource"
    :preselected-student-ids="makeupStudents"
    kind="makeup"
    @created="load"
  />
  <AssessmentMonitorDialog
    v-if="monitorOpen && monitorTask"
    v-model="monitorOpen"
    :publication="monitorTask"
    :show-unsubmitted-on-open="monitorUnsubmitted"
    @records="emit('records', monitorTask.id, 'list')"
  />
  <AssessmentDisplayDialog
    v-if="displayOpen && displayTask"
    v-model="displayOpen"
    :publication-id="displayTask.id"
    :title="displayTask.title"
    :class-name="displayTask.class_name"
  />
  <ExamGradeReviewDialog
    v-if="gradeReviewOpen && gradeReviewTask"
    v-model="gradeReviewOpen"
    :publication="gradeReviewTask"
    @changed="load"
  />
</template>
<style scoped>
.publication-inline-error {
  margin: 12px 0 0;
  padding: 8px 12px;
  border: 1px solid #ead8cd;
  border-radius: 8px;
  background: #fbf0ea;
  color: #853d32;
  font-size: 13px;
}
.publication-next-step {
  margin: 12px 0 0;
  color: #575e56;
  font-size: 13px;
}
.publication-grade-thresholds {
  margin: 10px 0 14px;
  padding: 10px 13px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 9px;
}
.publication-grade-thresholds summary {
  cursor: pointer;
  font-weight: 650;
}
.publication-grade-thresholds summary small {
  margin-left: 8px;
  font-weight: 400;
  color: var(--el-text-color-secondary);
}
.publication-grade-thresholds p {
  margin: 8px 0;
  font-size: 12px;
}
.publication-grade-fields {
  display: flex;
  align-items: end;
  flex-wrap: wrap;
  gap: 8px 16px;
}
.publication-grade-fields .el-input-number {
  width: 112px;
}
.publication-grade-fields .el-form-item {
  margin-bottom: 6px;
}
.publication-grade-fields > .el-button {
  margin-bottom: 6px;
}
.publication-state-list {
  display: grid;
  gap: 6px;
  margin: 5px 0;
}
.publication-state-list > div {
  display: grid;
  grid-template-columns: 65px 1fr;
  gap: 8px;
  align-items: baseline;
}
.publication-state-list dt,
.publication-state-list small {
  color: var(--el-text-color-secondary);
}
.publication-state-list dd {
  margin: 0;
  font-weight: 600;
}
.publication-state-list small {
  display: block;
  font-weight: 400;
}
.close-task-name {
  margin: 0 0 12px;
}
.close-task-counts {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin: 0 0 16px;
}
.close-task-counts > div {
  background: var(--el-fill-color-light);
  border-radius: 10px;
  padding: 10px 12px;
}
.close-task-counts dt {
  font-size: 13px;
}
.close-task-counts dd {
  margin: 3px 0 0;
  color: var(--el-text-color-primary);
  font-size: 24px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.close-task-counts small {
  font-size: 12px;
  font-weight: 400;
}
.close-task-counts span {
  display: block;
  margin-top: 4px;
  color: var(--el-text-color-regular);
  font-size: 12px;
  font-weight: 400;
  line-height: 1.5;
}
.close-task-counts .close-task-working {
  background: var(--el-color-warning-light-9);
}
.close-task-note {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 12px 14px;
  background: var(--el-color-danger-light-9);
  border-radius: 8px;
}
.close-task-note svg {
  flex: none;
  margin-top: 2px;
  color: var(--el-color-danger-dark-2);
}
.close-task-note strong {
  color: var(--el-text-color-primary);
}
.close-task-note p {
  margin: 4px 0 0;
  line-height: 1.6;
}
.close-task-extra {
  margin: -5px 0 10px;
  line-height: 1.6;
}
.close-task-results {
  margin-top: 13px;
  padding: 11px 13px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
}
.close-task-results h3 {
  margin: 0 0 5px;
  color: var(--el-text-color-primary);
  font-size: 14px;
}
.close-task-results :is(dl, p, dd) {
  margin: 0;
}
.close-task-results dl > div {
  display: grid;
  grid-template-columns: minmax(78px, 1fr) minmax(0, 2fr);
  gap: 8px;
  align-items: start;
  padding: 5px 0;
}
.close-task-results dl > div + div {
  border-top: 1px solid var(--el-border-color-lighter);
}
.close-task-results dd {
  color: var(--el-text-color-primary);
  font-weight: 600;
  text-align: right;
}
.close-task-results .close-result-hidden {
  color: var(--el-text-color-secondary);
  font-weight: 400;
}
.close-task-timestamp {
  margin: 8px 0 0;
  font-size: 12px;
  line-height: 1.55;
}
.publication-review-block {
  margin: 5px 0 0;
  color: #81531e;
  font-size: 12px;
  line-height: 1.55;
}
.publication-preflight {
  display: grid;
  gap: 12px;
}
.publication-preflight p {
  margin: 0;
}
</style>
<style scoped>
.publication-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin: 8px 0 16px;
}
.publication-filters > .el-select {
  width: 155px;
}
.publication-filters > .el-input {
  width: min(280px, 100%);
}
.publication-count {
  margin-left: auto;
  font-size: 13px;
}
.publication-class-details {
  padding: 10px 16px 16px 34px;
  background: var(--surface-subtle);
}
.publication-class-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}
.publication-pagination {
  justify-content: flex-end;
  margin-top: 16px;
}
.publication-edit-note {
  margin-bottom: 16px;
}
.class-schedules {
  margin: -4px 0 18px;
}
.class-schedule-list {
  display: grid;
  gap: 9px;
  padding: 13px;
  border-radius: 8px;
  border: 1px solid var(--border);
  background: var(--surface-subtle);
}
.class-schedule-row {
  display: grid;
  grid-template-columns: minmax(100px, 1fr) repeat(2, minmax(0, 1.6fr));
  align-items: center;
  gap: 12px;
}
.class-schedule-row :deep(.el-date-editor) {
  width: 100%;
}
.class-schedule-row strong {
  font-size: 13px;
}
.publication-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 10px;
}
.publication-actions .el-button {
  margin-left: 0;
}
.publication-config {
  margin-top: 12px;
}
.publication-preview-status {
  margin-top: 12px;
  font-size: 13px;
  color: var(--muted);
}
.publication-warning {
  margin: 6px 0;
  padding: 7px 10px;
  border-radius: 6px;
  background: #fff3df;
  color: #764b1d;
  font-size: 13px;
}
.publication-student-preview {
  --answer-paper: #fff;
  --answer-paper-border: #e2e7f2;
  --answer-ink: #222b44;
  --answer-muted: #59647e;
  --answer-line: #e2e7f2;
  --answer-accent: #524abd;
  --answer-accent-soft: #eeedfa;
  --answer-hover: #f5f6fb;
  --answer-font-size: 16px;
  display: grid;
  gap: 12px;
}
.publication-student-preview > header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 15px;
}
.publication-student-preview > header p {
  margin: 4px 0 0;
  color: var(--muted);
  font-size: 13px;
}
.preview-navigation {
  display: flex;
  flex: none;
  align-items: center;
  gap: 12px;
}
.preview-navigation .el-select {
  width: 154px;
}
.preview-picture-count {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--answer-muted);
  font-size: 13px;
}
.publication-panel {
  padding: 24px;
}
.publication-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  margin-bottom: 24px;
}
.publication-toolbar h2 {
  font-size: 21px;
  margin-bottom: 8px;
}
.publication-toolbar p,
.el-table p {
  font-size: 12px;
  line-height: 1.8;
  margin-top: 6px;
}
.publication-fields {
  display: grid;
  grid-template-columns: 1.3fr 1fr;
  gap: 24px;
}
.publication-time-fields {
  grid-template-columns: 1fr 1fr 1fr 1fr;
  gap: 16px;
}
.publication-time-fields :deep(.el-date-editor) {
  width: 100%;
}
.publication-time-fields :deep(.el-input-number) {
  width: 130px;
}
.publication-selection {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  margin: 24px 0 15px;
}
.publication-selection .el-input {
  max-width: 360px;
}
.publication-selection > span {
  color: var(--muted);
  font-size: 13px;
}
</style>
