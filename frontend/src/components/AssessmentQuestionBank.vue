<script setup lang="ts">
import StudyAccess from "./StudyAccess.vue"
import { useAssessmentGuide } from '../assessment/useAssessmentGuide';
import type { AssessmentSpotlight } from '../assessment/assessmentSpotlight';
import {
  chapterAfterQuestionImport,
  defaultQuestionImportSubject,
  questionImportTarget,
} from '../assessment/questionImportSubject';
import { exampleImage, voicePaperExample } from '../assessment/diagramPaperExample';
import PythonQuestionEditor from './PythonQuestionEditor.vue';
import DiagramQuestionEditor from './DiagramQuestionEditor.vue';
import DiagramPlacementFields from './DiagramPlacementFields.vue';
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import {
  Plus,
  ImagePlus,
  Folder,
  FolderOpen,
  ShieldCheck,
  Image,
  ChevronRight,
  ChevronDown,
  Search,
  Trash2,
  Ellipsis,
} from 'lucide-vue-next';
import { request, runAction, downloadFile } from '../api';
import { questionTypeLabel, type BankQuestion } from '../assessment/managementTypes';
import { vLiquidQuestion } from '../assessment/liquidQuestion';
import FileDropZone from './FileDropZone.vue';
import QuestionVisibilityFields from './QuestionVisibilityFields.vue';
import { appState } from '../store';
const courses = ref<{ id: string; name: string }[]>([]);
type BankView = 'personal' | 'shared' | 'school';
const bankView = ref<BankView>('personal');
const scopeByView = reactive<Record<BankView, string>>({ personal: '', shared: '', school: '' });
const courseScope = computed({
  get: () => scopeByView[bankView.value],
  set: (courseId: string) => {
    scopeByView[bankView.value] = courseId;
  },
});
const sharedView = computed(() => bankView.value === 'shared');
const personalView = computed(() => bankView.value === 'personal');
const sharedPreview = ref<BankQuestion>();
const sharedPreviewOpen = ref(false);
const belongsToCourse = computed(() => !!courseScope.value && courseScope.value !== 'unassigned');
const defaultCourse = () =>
  belongsToCourse.value ? courseScope.value : defaultQuestionImportSubject(courses.value).courseId;
let coursesRequest: Promise<boolean> | undefined;
function loadSubjectChoices() {
  if (!coursesRequest) {
    coursesRequest = runAction(async () => {
      courses.value = await request('/assessment/questions/courses');
    }).finally(() => {
      coursesRequest = undefined;
    });
  }
  return coursesRequest;
}
function setBankView(view: BankView) {
  if (view === bankView.value) return;
  if (view === 'shared' && !courses.value.some(({ id }) => id === scopeByView.shared))
    scopeByView.shared =
      courses.value.find(({ id }) => id === courseScope.value)?.id ?? courses.value[0]?.id ?? '';
  bankView.value = view;
  resetQuestionFilters();
  if (view === 'shared' && !scopeByView.shared)
    void loadSubjectChoices().then(() => {
      if (bankView.value === 'shared' && !scopeByView.shared)
        scopeByView.shared = courses.value[0]?.id ?? '';
    });
}
const questions = ref<BankQuestion[]>([]),
  loading = ref(false),
  saving = ref(false),
  query = ref('');
const selectedChapter = ref<string | null>(null);
const deletingQuestionId = ref<string | null>(null);
const selectedIds = ref(new Set<string>());
const questionType = ref<BankQuestion['body']['type'] | ''>('');
const difficulty = ref('');
const difficultyOrder = ref<'ascending' | 'descending' | 'none'>('none');
const managingBank = ref(false);
const renameDialogOpen = ref(false);
const renameTarget = ref<ChapterSummary>();
const renamedTitle = ref('');
interface ChapterSummary {
  name: string;
  count: number;
  single_course_id: string | null;
  course_count: number;
}
const chapterSummaries = ref<ChapterSummary[]>([]);
const totalQuestions = computed(() =>
  chapterSummaries.value.reduce((total, chapter) => total + chapter.count, 0),
);
const currentChapter = computed(() =>
  chapterSummaries.value.find((chapter) => chapter.name === selectedChapter.value),
);
const chapterLabel = (name: string) => name || '未分类（无名称）';
const chapterName = (row: BankQuestion) => row.chapter?.trim() || '';
const chapters = computed(() =>
  [...chapterSummaries.value].sort((first, second) => {
    if (!first.name) return 1;
    if (!second.name) return -1;
    return first.name.localeCompare(second.name, 'zh-CN', { numeric: true });
  }),
);
const visible = computed(() => {
  const matches = questions.value.filter(
    (row) =>
      (selectedChapter.value === null || chapterName(row) === selectedChapter.value) &&
      (!questionType.value || row.body.type === questionType.value) &&
      (!difficulty.value || Number(row.difficulty) === Number(difficulty.value)) &&
      [row.body.prompt, row.grade, row.chapter, row.knowledge]
        .join(' ')
        .toLowerCase()
        .includes(query.value.trim().toLowerCase()),
  );
  if (difficultyOrder.value === 'none') return matches;
  const multiplier = difficultyOrder.value === 'ascending' ? 1 : -1;
  return matches.sort(
    (first, second) => multiplier * (Number(first.difficulty) - Number(second.difficulty)),
  );
});
const selectedQuestions = computed(() =>
  visible.value.filter(({ id }) => selectedIds.value.has(id)),
);
const allSelected = computed(
  () => !!visible.value.length && selectedQuestions.value.length === visible.value.length,
);
const filterActive = computed(
  () => !!(query.value.trim() || questionType.value || difficulty.value),
);
const bankTotal = computed(() => currentChapter.value?.count ?? totalQuestions.value);
const bankTitle = computed(() =>
  selectedChapter.value === null ? '全部题库' : chapterLabel(selectedChapter.value),
);
const actionPending = computed(() => managingBank.value || deletingQuestionId.value !== null);

function selectChapter(name: string | null) {
  if (name === selectedChapter.value) return;
  resetQuestionFilters();
  selectedChapter.value = name;
}

function resetQuestionFilters() {
  query.value = '';
  questionType.value = '';
  difficulty.value = '';
  difficultyOrder.value = 'none';
}

function setQuestionSelection(id: string, checked: boolean) {
  if (checked) selectedIds.value.add(id);
  else selectedIds.value.delete(id);
}

function toggleAll(checked: boolean) {
  selectedIds.value = new Set(checked ? visible.value.map(({ id }) => id) : []);
}

function toggleDifficultyOrder() {
  difficultyOrder.value =
    difficultyOrder.value === 'none'
      ? 'ascending'
      : difficultyOrder.value === 'ascending'
        ? 'descending'
        : 'none';
}

function chapterIcon(name: string, selected: boolean) {
  if (selected) return FolderOpen;
  if (/安全|网络/.test(name)) return ShieldCheck;
  if (/图[像形片]|绘图/.test(name)) return Image;
  return Folder;
}

let loadSequence = 0;
let choseInitialChapter = false;
let keepChapterOnScopeChange = false;
async function load() {
  const sequence = ++loadSequence;
  const chapter = selectedChapter.value;
  if (sharedView.value && !belongsToCourse.value) {
    questions.value = [];
    chapterSummaries.value = [];
    loading.value = false;
    return;
  }
  loading.value = true;
  const scope = new URLSearchParams({
    courseId: courseScope.value,
    shared: String(sharedView.value),
    mine: String(personalView.value),
  });
  const questionScope = new URLSearchParams(scope);
  if (chapter !== null) questionScope.set('chapter', chapter);
  try {
    const [rows, groups] = await Promise.all([
      request<BankQuestion[]>('/assessment/questions?' + questionScope),
      request<ChapterSummary[]>('/assessment/questions/chapters?' + scope),
    ]);
    if (sequence === loadSequence) {
      chapterSummaries.value = groups;
      if (!choseInitialChapter) {
        choseInitialChapter = true;
        if (chapters.value.length && chapter === null) {
          selectChapter(chapters.value[0].name);
          return;
        }
      }
      questions.value = rows;
    }
  } catch (error) {
    if (sequence === loadSequence)
      ElMessage.error(error instanceof Error ? error.message : '无法加载题库');
  } finally {
    if (sequence === loadSequence) loading.value = false;
  }
}
function clearSelection() {
  selectedIds.value = new Set();
}
watch([query, questionType, difficulty], clearSelection, { flush: 'sync' });
watch([courseScope, bankView], () => {
  if (keepChapterOnScopeChange) {
    keepChapterOnScopeChange = false;
    return;
  }
  choseInitialChapter = false;
  selectedChapter.value = null;
});
watch([selectedChapter, courseScope, bankView], () => {
  clearSelection();
  questions.value = [];
  void load();
});

function chapterSuggestions(input: string) {
  const normalized = input.trim().toLowerCase();
  return chapters.value
    .filter(({ name }) => name && name.toLowerCase().includes(normalized))
    .slice(0, 30)
    .map(({ name }) => ({ value: name }));
}

function openRename(chapter: ChapterSummary) {
  renameTarget.value = chapter;
  renamedTitle.value = chapter.name;
  renameDialogOpen.value = true;
}

async function renameChapter() {
  const target = renameTarget.value;
  const newName = renamedTitle.value.trim();
  if (!target || !newName || newName === target.name || managingBank.value) return;
  const courseId = courseScope.value;
  const mine = personalView.value;
  managingBank.value = true;
  try {
    const success = await runAction(async () => {
      const scope = new URLSearchParams({ courseId, shared: 'false', mine: String(mine) });
      const latest = await request<ChapterSummary[]>('/assessment/questions/chapters?' + scope);
      if (latest.find((chapter) => chapter.name === target.name)?.count !== target.count)
        throw new Error('原题库的题目数量已变更，请核对后重新保存。');
      const destination = latest.find((chapter) => chapter.name === newName);
      if (destination) {
        try {
          await ElMessageBox.confirm(
            `目前【${newName}】已存在，确认后会合并题库。「${chapterLabel(target.name)}」的 ${target.count} 道题将并入目标，合并后共 ${target.count + destination.count} 道。现有题目不会被覆盖或删除。`,
            '确认合并题库',
            {
              type: 'warning',
              confirmButtonText: '确认合并',
              cancelButtonText: '返回修改',
              closeOnClickModal: false,
            },
          );
        } catch {
          return;
        }
      }
      const result = await request<{ name: string; merged: boolean; totalCount: number }>(
        '/assessment/questions/chapters/rename',
        'PUT',
        {
          chapter: target.name,
          newName,
          count: target.count,
          courseId,
          mine,
          ...(destination ? { mergeTargetCount: destination.count } : {}),
        },
      );
      renameDialogOpen.value = false;
      clearSelection();
      if (result.merged) resetQuestionFilters();
      if (
        (result.merged || selectedChapter.value === target.name) &&
        selectedChapter.value !== result.name
      )
        selectChapter(result.name);
      else await load();
      ElMessage.success(
        result.merged ? `题库已合并，共 ${result.totalCount} 道题。` : '题库已重命名',
      );
    });
    if (!success) {
      await load();
      const refreshed = chapterSummaries.value.find((chapter) => chapter.name === target.name);
      if (refreshed) renameTarget.value = refreshed;
      else renameDialogOpen.value = false;
    }
  } finally {
    managingBank.value = false;
  }
}

async function deleteChapter(target: ChapterSummary) {
  if (managingBank.value || deletingQuestionId.value !== null) return;
  try {
    await ElMessageBox.confirm(
      `确定删除「${chapterLabel(target.name)}」下的全部 ${target.count} 道题吗？这不受当前搜索条件限制。已发布试卷及历史记录保留。`,
      '删除整个题库',
      {
        type: 'warning',
        confirmButtonText: '删除整个题库',
        cancelButtonText: '取消',
        confirmButtonClass: 'el-button--danger',
        closeOnClickModal: false,
      },
    );
  } catch {
    return;
  }
  managingBank.value = true;
  const success = await runAction(
    () =>
      request('/assessment/questions/chapters/delete', 'POST', {
        chapter: target.name,
        count: target.count,
        courseId: courseScope.value,
        mine: personalView.value,
      }).then(async () => {
        clearSelection();
        if (selectedChapter.value === target.name) {
          query.value = '';
          selectedChapter.value = null;
        } else await load();
      }),
    '题库已删除',
  );
  managingBank.value = false;
  if (!success) await load();
}

async function deleteSelectedQuestions() {
  if (managingBank.value || deletingQuestionId.value !== null || !selectedQuestions.value.length)
    return;
  const items = selectedQuestions.value.map(({ id, revision }) => ({ id, revision }));
  try {
    await ElMessageBox.confirm(
      `确定删除选中的 ${items.length} 道题吗？已发布试卷及历史记录保留。`,
      '批量删除题目',
      {
        type: 'warning',
        confirmButtonText: '确认批量删除',
        cancelButtonText: '取消',
        confirmButtonClass: 'el-button--danger',
        closeOnClickModal: false,
      },
    );
  } catch {
    return;
  }
  managingBank.value = true;
  await runAction(
    () => request('/assessment/questions/batch-delete', 'POST', { items }),
    `已删除 ${items.length} 道题目`,
  );
  managingBank.value = false;
  clearSelection();
  await load();
}
const blankBody = (): BankQuestion['body'] => ({
  id: '',
  type: 'single',
  prompt: '',
  image: null,
  options: ['A', 'B', 'C', 'D'].map((id) => ({ id, text: '', image: null })),
  correct: 'A',
  explanation: '',
  score: 10,
});
const editor = reactive<{
  id?: string;
  revision: number;
  grade: string;
  chapter: string;
  knowledge: string;
  difficulty: number;
  courseId: string;
  shared: boolean;
  body: BankQuestion['body'];
}>({
  revision: 1,
  grade: '',
  chapter: '',
  knowledge: '',
  difficulty: 3,
  courseId: '',
  shared: true,
  body: blankBody(),
});
const editorOpen = ref(false),
  orderAnswer = ref('A,B,C,D');
watch(
  () => editor.body.type,
  (type, previous) => {
    if (type === 'diagram') {
      if (!editor.body.diagram) {
        editor.body.diagram = { slots: [] };
        editor.body.correct = [];
        editor.body.options = ['A', 'B', 'C'].map((id) => ({ id, text: '' }));
      }
      return;
    }
    if (previous === 'diagram' && editor.body.diagram) {
      delete editor.body.diagram;
      editor.body.options = blankBody().options;
      editor.body.correct = 'A';
      editor.body.score = 10;
    }
    if (type === 'python') {
      editor.body.python ??= {
        grading: 'auto',
        template: '',
        blanks: [{ number: 1, points: editor.body.score ?? 10, accepted: [] }],
      };
      return;
    }
    if (type === 'judgment') {
      editor.body.options = [
        { id: 'true', text: '正确', image: null },
        { id: 'false', text: '错误', image: null },
      ];
      if (!['true', 'false'].includes(String(editor.body.correct))) editor.body.correct = 'true';
    } else if (
      !editor.body.options.length ||
      editor.body.options.some((option) => option.id === 'true')
    ) {
      editor.body.options = ['A', 'B', 'C', 'D'].map((id) => ({ id, text: '', image: null }));
      editor.body.correct = 'A';
    }
    if (type === 'ordering' && !Array.isArray(editor.body.correct))
      orderAnswer.value = editor.body.options.map((option) => option.id).join(',');
    if (type !== 'ordering' && Array.isArray(editor.body.correct))
      editor.body.correct = editor.body.options[0].id;
  },
);
const pythonAutoPoints = computed(() =>
  (editor.body.python?.blanks ?? []).reduce((sum, blank) => sum + (blank.points || 0), 0),
);
const diagramPoints = computed(() =>
  (editor.body.diagram?.slots ?? []).reduce((sum, slot) => sum + (slot.points || 0), 0),
);
function edit(row?: BankQuestion, duplicate = false) {
  const courseId = row?.course_id ?? (row ? '' : defaultCourse());
  Object.assign(editor, {
    id: duplicate ? undefined : row?.id,
    revision: row?.revision ?? 1,
    grade: row?.grade ?? '',
    chapter: row?.chapter ?? selectedChapter.value ?? '',
    knowledge: row?.knowledge ?? '',
    difficulty: row?.difficulty ?? 3,
    courseId,
    shared: row && !duplicate ? !!row.shared_to_course : !!courseId,
    body: row ? JSON.parse(JSON.stringify(row.body)) : blankBody(),
  });
  orderAnswer.value = Array.isArray(editor.body.correct)
    ? editor.body.correct.join(',')
    : editor.body.options.map((option) => option.id).join(',');
  editorOpen.value = true;
}
function addOption() {
  const id = 'ABCDEFGH'
    .split('')
    .find((letter) => !editor.body.options.some((option) => option.id === letter));
  if (id) editor.body.options.push({ id, text: '', image: null });
}
async function storeQuestionImage(file: File) {
  const form = new FormData();
  form.append('file', file);
  return request<{ url: string }>('/assessment/images', 'POST', form);
}
async function loadPaperExample() {
  if (saving.value || editor.id || editor.body.type !== 'diagram') return;
  if (
    editor.body.prompt.trim() ||
    editor.body.image ||
    editor.body.explanation.trim() ||
    editor.body.options.some(({ text }) => text.trim())
  ) {
    try {
      await ElMessageBox.confirm(
        '载入后将替换当前草稿中的题干、底图、词条、空位和解析。不会修改题库里已保存的题目。',
        '载入原卷示例',
        { confirmButtonText: '载入示例', cancelButtonText: '继续编辑', type: 'warning' },
      );
    } catch {
      return;
    }
  }
  const current = editor.body;
  saving.value = true;
  try {
    const success = await runAction(async () => {
      const response = await fetch(exampleImage);
      if (!response.ok) throw new Error('示例底图暂时无法加载，请刷新后重试。');
      const file = new File([await response.blob()], '语音控制智能电灯-原卷底图.png', {
        type: 'image/png',
      });
      const image = await storeQuestionImage(file);
      if (editorOpen.value && editor.body === current)
        Object.assign(current, voicePaperExample(image.url));
    });
    if (success && editorOpen.value && editor.body === current)
      ElMessage.success('原卷示例已载入，保存后才会加入题库。');
  } finally {
    saving.value = false;
  }
}
async function uploadImage(event: Event, index = -1) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  if (!file) return;
  saving.value = true;
  await runAction(async () => {
    const image = await storeQuestionImage(file);
    if (index < 0) {
      if (editor.body.type === 'diagram' && editor.body.image !== image.url) {
        editor.body.diagram = { slots: [] };
        editor.body.correct = [];
      }
      editor.body.image = image.url;
    } else editor.body.options[index].image = image.url;
  });
  saving.value = false;
  input.value = '';
}
async function save() {
  if (editor.shared && !editor.courseId) return;
  saving.value = true;
  const success = await runAction(async () => {
    const body = JSON.parse(JSON.stringify(editor));
    if (editor.body.type === 'python' && editor.body.python) {
      const python = editor.body.python;
      if (python.grading === 'auto') body.body.score = pythonAutoPoints.value;
      body.body.options = [];
      body.body.correct = null;
      body.body.python.blanks = python.blanks.map((blank) => ({
        ...blank,
        accepted: blank.accepted?.filter((variant) => variant.trim()) ?? [],
      }));
    } else {
      delete body.body.python;
    }
    if (editor.body.type === 'diagram') {
      body.body.score = diagramPoints.value;
      if (!editor.body.image || !editor.body.diagram?.slots.length)
        throw new Error('请上传示意图底图，并至少框选一个空位。');
      if (diagramPoints.value > 100) throw new Error('所有空位分值合计不得超过 100 分。');
      const words = editor.body.options.map(({ text }) => text.trim());
      if (words.some((word) => !word) || new Set(words).size !== words.length)
        throw new Error('请填写所有待选词条，词条文字不能重复。');
      if (
        !Array.isArray(editor.body.correct) ||
        editor.body.correct.length !== editor.body.diagram.slots.length ||
        editor.body.correct.some((answer) => !answer)
      )
        throw new Error('请为每个空位选择正确词条。');
    } else {
      delete body.body.diagram;
    }
    if (body.body.type === 'ordering')
      body.body.correct = orderAnswer.value
        .replaceAll('，', ',')
        .split(',')
        .map((value: string) => value.trim())
        .filter(Boolean);
    await request(
      `/assessment/questions${editor.id ? '/' + editor.id : ''}`,
      editor.id ? 'PUT' : 'POST',
      body,
    );
  }, '题目已保存');
  saving.value = false;
  if (success) {
    editorOpen.value = false;
    if (sharedView.value) bankView.value = 'personal';
    courseScope.value = editor.courseId || 'unassigned';
    await load();
  }
}
async function deleteQuestion(row: BankQuestion) {
  if (deletingQuestionId.value !== null || managingBank.value) return;
  const prompt = row.body.prompt.trim();
  const title = prompt.length > 48 ? prompt.slice(0, 48) + '…' : prompt || '图片题';
  try {
    await ElMessageBox.confirm(
      `确定从题库删除「${title}」？已发布试卷和历史答卷不会受到影响。`,
      '删除题目',
      {
        type: 'warning',
        confirmButtonText: '确认删除',
        confirmButtonClass: 'el-button--danger',
        cancelButtonText: '取消',
        closeOnClickModal: false,
      },
    );
  } catch {
    return;
  }
  deletingQuestionId.value = row.id;
  const deleted = await runAction(
    () => request(`/assessment/questions/${row.id}`, 'DELETE'),
    '题目已从题库删除',
  );
  deletingQuestionId.value = null;
  if (deleted) {
    clearSelection();
    await load();
  }
}
const importOpen = ref(false),
  importFilename = ref(''),
  importing = ref(false);
const importFile = ref<File>();
const importCompleted = ref<number>();
const downloadingFailedQuestions = ref(false);
const importCourse = ref('');
const importShared = ref(true);
const importNeedsSubject = ref(false);
const importSubjectMissing = computed(
  () => (importNeedsSubject.value || importShared.value) && !importCourse.value,
);
interface ImportPreview {
  token: string | null;
  acceptedCount: number;
  failedCount: number;
  retryArchive: boolean;
  rows: Array<{
    row?: number;
    body?: BankQuestion['body'];
    grade?: string;
    chapter?: string;
    difficulty?: number;
    [key: string]: unknown;
  }>;
  errors: Array<{ row: number; column: string; message: string }>;
}
const preview = ref<ImportPreview>();
const emit = defineEmits<{ 'ready-to-compose': [] }>();
const {
  active: guideActive,
  progress: guideProgress,
  advance: advanceGuide,
} = useAssessmentGuide();
const importDialogActive = ref(false);
const importDialogReady = ref(false);
let importedForGuide = false;
const importSpotlight = computed<AssessmentSpotlight | undefined>(() => {
  if (!importOpen.value || !importDialogReady.value || importing.value) return;
  if (!preview.value) return 'import-file';
  if (preview.value.failedCount && (!preview.value.token || importCompleted.value !== undefined))
    return 'import-repair';
  if (importSubjectMissing.value) return 'import-visibility';
  return 'import-confirm';
});
function resetImport() {
  importFilename.value = '';
  importFile.value = undefined;
  importCompleted.value = undefined;
  preview.value = undefined;
}
function finishImportDialog() {
  resetImport();
  importDialogActive.value = false;
  if (importedForGuide) emit('ready-to-compose');
  importedForGuide = false;
}
async function downloadQuestionTemplate() {
  const downloaded = await runAction(() =>
    downloadFile('/assessment/imports/template', '题目导入模板.xlsx'),
  );
  if (downloaded) advanceGuide({ type: 'template-ready' });
}
defineExpose({
  chapterCount: computed(() => chapters.value.length),
  totalQuestions,
  importDialogActive,
  importSpotlight,
  downloadQuestionTemplate,
  openImport: async () => {
    if (importDialogActive.value || !(await loadSubjectChoices()) || importDialogActive.value)
      return;
    const defaults = questionImportTarget(courses.value, courseScope.value, currentChapter.value);
    importCourse.value = defaults.courseId;
    importShared.value = defaults.shared;
    importNeedsSubject.value = defaults.needsCourse;
    importDialogActive.value = true;
    importOpen.value = true;
  },
  openEditor: async () => {
    if (await loadSubjectChoices()) edit();
  },
});
async function previewImport(file: File) {
  if (importing.value) return;
  const expectedRows =
    importCompleted.value !== undefined && preview.value?.failedCount
      ? new Set(preview.value.errors.map((issue) => issue.row))
      : undefined;
  if (preview.value?.token && preview.value.failedCount && importCompleted.value === undefined) {
    try {
      await ElMessageBox.confirm(
        '本次通过的题目还未保存。换文件会放弃这次预览；如果只修失败行，请先保存通过的题目。',
        '替换本次预览？',
        { type: 'warning', confirmButtonText: '替换文件', cancelButtonText: '返回检查' },
      );
    } catch {
      return;
    }
  }
  importing.value = true;
  await runAction(async () => {
    const data = new FormData();
    data.append('file', file);
    data.append('allowPartial', 'true');
    const result = await request<ImportPreview>('/assessment/imports/preview', 'POST', data);
    if (
      expectedRows &&
      [
        ...result.rows.map((row) => Number(row.row ?? row._row)),
        ...result.errors.map((issue) => issue.row),
      ].some((row) => !expectedRows.has(row))
    )
      throw new Error('当前只接收本次失败行。请上传「下载失败行」生成的修正表，不要重传原文件。');
    preview.value = result;
    importFilename.value = file.name;
    importFile.value = file;
    importCompleted.value = undefined;
  });
  importing.value = false;
}
async function downloadFailedQuestions() {
  const file = importFile.value;
  if (!file || !preview.value?.failedCount || downloadingFailedQuestions.value) return;
  const data = new FormData();
  data.append('file', file);
  downloadingFailedQuestions.value = true;
  try {
    await runAction(() =>
      downloadFile(
        '/assessment/imports/retry-file',
        `题库-失败行.${preview.value?.retryArchive ? 'zip' : 'xlsx'}`,
        data,
      ),
    );
  } finally {
    downloadingFailedQuestions.value = false;
  }
}
async function confirmImport() {
  if (
    importing.value ||
    importCompleted.value !== undefined ||
    !preview.value?.token ||
    importSubjectMissing.value
  )
    return;
  const batch = preview.value;
  const courseId = importCourse.value || '';
  let importedChapters: string[] = [];
  importing.value = true;
  const success = await runAction(async () => {
    const result = await request<{ count: number; chapters: string[] }>(
      `/assessment/imports/${batch.token}/confirm`,
      'POST',
      { courseId, shared: importShared.value },
    );
    importCompleted.value = result.count;
    importedChapters = result.chapters ?? [];
    const wasPreparingImport =
      guideProgress.value?.step === 'template' || guideProgress.value?.step === 'import';
    advanceGuide({ type: 'imported', count: result.count, courseId });
    if (wasPreparingImport && result.count > 0) importedForGuide = true;
    ElMessage.success(`已追加 ${result.count} 道题目，原题已保留。`);
  });
  importing.value = false;
  if (success) {
    if (!batch.failedCount) {
      importOpen.value = false;
      resetImport();
    }
    const nextScope = courseId || 'unassigned';
    const nextChapter = chapterAfterQuestionImport(selectedChapter.value, importedChapters);
    const scopeChanged = !personalView.value || courseScope.value !== nextScope;
    const locationChanged = scopeChanged || selectedChapter.value !== nextChapter;
    keepChapterOnScopeChange = scopeChanged;
    choseInitialChapter = true;
    clearSelection();
    resetQuestionFilters();
    bankView.value = 'personal';
    courseScope.value = nextScope;
    selectedChapter.value = nextChapter;
    if (!locationChanged) await load();
  }
}
onMounted(() => {
  void load();
  void loadSubjectChoices();
});
</script>
<template>
  <div class="bank-sharing-toolbar">
    <StudyAccess v-if="personalView" :selected="selectedQuestions" />
    <div class="bank-scope-switch" role="group" aria-label="题库范围">
      <button type="button" :aria-pressed="personalView" @click="setBankView('personal')">
        我的题库
      </button>
      <button type="button" :aria-pressed="sharedView" @click="setBankView('shared')">
        同科共享
      </button>
      <button
        v-if="appState.user?.role === 'admin'"
        type="button"
        :aria-pressed="bankView === 'school'"
        @click="setBankView('school')"
      >
        校内题库
      </button>
    </div>
    <el-select v-model="courseScope" aria-label="按科目筛选题库" placeholder="选择科目">
      <el-option v-if="!sharedView" label="全部科目" value="" />
      <el-option v-if="!sharedView" label="待归类" value="unassigned" />
      <el-option
        v-for="course in courses"
        :key="course.id"
        :label="course.name"
        :value="course.id"
      />
    </el-select>
    <span class="muted">{{
      sharedView
        ? '可查看和组卷；修改自己的题目请返回「我的题库」'
        : personalView
          ? '显示本人上传的题目，包括已共享的题目'
          : '按科目查找和管理校内题目'
    }}</span>
  </div>
  <div class="bank-workspace">
    <section
      class="bank-directory"
      aria-labelledby="bank-directory-title"
      v-loading="loading && !chapters.length"
    >
      <header class="directory-header">
        <h2 id="bank-directory-title">题库目录</h2>
        <button
          v-if="chapters.length"
          type="button"
          class="bank-text-button all-banks"
          :aria-pressed="selectedChapter === null"
          @click="selectChapter(null)"
        >
          全部题库
        </button>
      </header>

      <div class="chapter-grid">
        <article
          v-for="chapter in chapters"
          :key="chapter.name"
          class="chapter-tile card-border-beam"
          :class="{ 'chapter-selected': selectedChapter === chapter.name }"
        >
          <button
            type="button"
            class="chapter-card"
            :aria-pressed="selectedChapter === chapter.name"
            @click="selectChapter(chapter.name)"
          >
            <component
              :is="chapterIcon(chapter.name, selectedChapter === chapter.name)"
              :size="23"
              :stroke-width="1.65"
              aria-hidden="true"
            />
            <span class="chapter-copy">
              <strong>{{ chapterLabel(chapter.name) }}</strong>
              <small>{{ chapter.count }} 道题</small>
            </span>
          </button>
          <el-dropdown
            v-if="!sharedView && courseScope"
            trigger="click"
            placement="bottom-end"
            class="chapter-card-menu"
            @command="
              (command: string) =>
                command === 'rename' ? openRename(chapter) : deleteChapter(chapter)
            "
          >
            <button
              type="button"
              class="bank-icon-button"
              :disabled="actionPending"
              :aria-label="`管理${chapterLabel(chapter.name)}`"
            >
              <Ellipsis :size="19" aria-hidden="true" />
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="rename">重命名题库</el-dropdown-item>
                <el-dropdown-item command="delete" divided>删除题库</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </article>
        <p v-if="!loading && !chapters.length" class="chapter-empty">
          {{
            sharedView
              ? '当前科目还没有共享题目，或未分配题库科目。'
              : '还没有题库。新建或批量导入题目即可建立题库。'
          }}
        </p>
      </div>
    </section>

    <section class="bank-results" aria-labelledby="current-bank-title" :aria-busy="loading">
      <header class="bank-results-header">
        <h2 id="current-bank-title">{{ bankTitle }}</h2>
        <span v-if="!loading || bankTotal" class="bank-count-pill">{{ bankTotal }} 道题</span>
      </header>
      <div class="bank-filters" aria-label="题目筛选">
        <el-input
          v-model="query"
          clearable
          :aria-label="selectedChapter === null ? '搜索全部题库' : '搜索本题库'"
          :placeholder="selectedChapter === null ? '搜索全部题库' : '搜索本题库'"
        >
          <template #prefix><Search :size="19" :stroke-width="1.7" /></template>
        </el-input>
        <el-select v-model="questionType" aria-label="题型" placeholder="全部题型">
          <el-option label="全部题型" value="" />
          <el-option label="单选题" value="single" />
          <el-option label="判断题" value="judgment" />
          <el-option label="排序题" value="ordering" />
          <el-option label="Python 补全题" value="python" />
          <el-option label="示意图填空" value="diagram" />
        </el-select>
        <el-select v-model="difficulty" aria-label="难度" placeholder="全部难度">
          <el-option label="全部难度" value="" />
          <el-option
            v-for="level in 5"
            :key="level"
            :label="`难度 ${level}`"
            :value="String(level)"
          />
        </el-select>
      </div>

      <div class="bank-table-scroll" v-loading="loading">
        <table class="bank-question-table" :aria-label="`${bankTitle}题目`">
          <colgroup>
            <col class="bank-col-selection" />
            <col />
            <col class="bank-col-type" />
            <col class="bank-col-difficulty" />
            <col class="bank-col-score" />
            <col class="bank-col-actions" />
          </colgroup>
          <thead>
            <tr>
              <th scope="col" aria-label="选择">
                <el-checkbox
                  v-if="!sharedView"
                  aria-label="全选当前结果"
                  :model-value="allSelected"
                  :indeterminate="!!selectedQuestions.length && !allSelected"
                  :disabled="!visible.length || loading || actionPending"
                  @change="toggleAll($event === true)"
                />
              </th>
              <th scope="col">题干</th>
              <th scope="col">题型</th>
              <th scope="col" :aria-sort="difficultyOrder">
                <button
                  type="button"
                  class="bank-sort"
                  aria-label="按难度排序"
                  @click="toggleDifficultyOrder"
                >
                  难度<ChevronDown
                    v-if="difficultyOrder !== 'none'"
                    :size="14"
                    :class="{ 'ascending-order': difficultyOrder === 'ascending' }"
                    aria-hidden="true"
                  />
                </button>
              </th>
              <th scope="col">分值</th>
              <th scope="col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="row in visible"
              :key="row.id"
              :class="{ 'bank-row-selected': selectedIds.has(row.id) }"
            >
              <td>
                <el-checkbox
                  v-if="!sharedView"
                  :aria-label="`选择题目：${row.body.prompt || '图片题'}`"
                  :model-value="selectedIds.has(row.id)"
                  :disabled="loading || actionPending"
                  @change="setQuestionSelection(row.id, $event === true)"
                />
              </td>
              <td>
                <div v-liquid-question class="bank-question-cell">
                  <el-image
                    v-if="row.body.image"
                    :src="row.body.image"
                    fit="contain"
                    :alt="row.body.prompt || '题干图片'"
                    :preview-src-list="[row.body.image]"
                    preview-teleported
                  />
                  <div class="bank-stem">
                    <span :title="row.body.prompt">{{ row.body.prompt || '图片题' }}</span>
                    <small v-if="row.shared_to_course"
                      ><span class="bank-shared-label">同科共享</span></small
                    >
                    <small v-if="selectedChapter === null || row.grade || row.knowledge">
                      {{
                        [
                          selectedChapter === null ? chapterLabel(chapterName(row)) : '',
                          row.grade,
                          row.knowledge,
                        ]
                          .filter(Boolean)
                          .join(' · ')
                      }}
                    </small>
                  </div>
                </div>
              </td>
              <td>
                <span class="bank-type-tag" :class="`bank-type-${row.body.type}`">{{
                  questionTypeLabel(row.body.type)
                }}</span>
              </td>
              <td class="bank-numeric">{{ row.difficulty }}</td>
              <td class="bank-numeric">{{ row.body.score ?? 10 }} 分</td>
              <td>
                <button
                  v-if="sharedView"
                  type="button"
                  class="bank-text-button"
                  @click="
                    sharedPreview = row;
                    sharedPreviewOpen = true;
                  "
                >
                  查看
                </button>
                <div v-else class="bank-row-actions">
                  <button
                    type="button"
                    class="bank-text-button"
                    :disabled="actionPending"
                    @click="edit(row)"
                  >
                    编辑
                  </button>
                  <el-dropdown
                    trigger="click"
                    placement="bottom-end"
                    @command="
                      (command: string) =>
                        command === 'copy' ? edit(row, true) : deleteQuestion(row)
                    "
                  >
                    <button
                      type="button"
                      class="bank-icon-button"
                      :disabled="actionPending"
                      :aria-label="`题目操作：${row.body.prompt || '图片题'}`"
                    >
                      <Ellipsis :size="18" aria-hidden="true" />
                    </button>
                    <template #dropdown>
                      <el-dropdown-menu
                        ><el-dropdown-item command="copy">复制题目</el-dropdown-item
                        ><el-dropdown-item command="delete" divided
                          >删除题目</el-dropdown-item
                        ></el-dropdown-menu
                      >
                    </template>
                  </el-dropdown>
                </div>
              </td>
            </tr>
            <tr v-if="!loading && !visible.length" class="bank-empty-row">
              <td colspan="6">
                <p>{{ filterActive ? '没有符合当前条件的题目。' : '这里还没有题目。' }}</p>
                <button
                  v-if="!filterActive && !sharedView"
                  type="button"
                  class="bank-text-button"
                  @click="edit()"
                >
                  新建第一道题 <ChevronRight :size="15" aria-hidden="true" />
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <p v-if="bankTotal > 1000" class="bank-limit-note">
        当前列表仅载入最近 1000 道题，搜索和全选基于当前列表；整库删除不受此限制。
      </p>
      <footer v-if="!sharedView" class="bank-batch-actions" aria-label="批量操作">
        <strong aria-live="polite">已选 {{ selectedQuestions.length }} 题</strong>
        <button
          type="button"
          class="bank-text-button"
          :disabled="!selectedQuestions.length || actionPending"
          @click="clearSelection"
        >
          清空选择
        </button>
        <el-button
          type="danger"
          plain
          :icon="Trash2"
          :loading="managingBank && !!selectedQuestions.length"
          :disabled="!selectedQuestions.length || loading || actionPending"
          @click="deleteSelectedQuestions"
          >批量删除</el-button
        >
        <span class="bank-footer-total">
          <template v-if="filterActive">匹配 {{ visible.length }} / </template>共
          {{ bankTotal }} 道题
        </span>
      </footer>
    </section>
  </div>
  <el-dialog
    v-model="sharedPreviewOpen"
    title="共享题目 · 只读"
    width="640"
    @closed="sharedPreview = undefined"
  >
    <div v-if="sharedPreview" class="shared-question-preview">
      <h3 v-if="sharedPreview.body.diagram?.layout !== 'paper'">
        {{ sharedPreview.body.prompt || '图片题' }}
      </h3>
      <DiagramPlacementFields
        v-if="sharedPreview.body.diagram"
        :question="sharedPreview.body"
        :response="
          Array.isArray(sharedPreview.body.correct) ? sharedPreview.body.correct : undefined
        "
        readonly
        show-reference
      />
      <template v-else>
        <img v-if="sharedPreview.body.image" :src="sharedPreview.body.image" alt="题干图片" />
        <ol>
          <li v-for="option in sharedPreview.body.options" :key="option.id">
            {{ option.id }} · {{ option.text
            }}<img v-if="option.image" :src="option.image" alt="选项图片" />
          </li>
        </ol>
        <p>
          <strong>标准答案：</strong
          >{{
            Array.isArray(sharedPreview.body.correct)
              ? sharedPreview.body.correct.join(' → ')
              : sharedPreview.body.correct
          }}
        </p>
      </template>
      <p v-if="sharedPreview.body.explanation">
        <strong>解析：</strong>{{ sharedPreview.body.explanation }}
      </p>
    </div>
  </el-dialog>
  <el-dialog
    v-model="renameDialogOpen"
    title="重命名题库"
    width="510"
    :close-on-click-modal="false"
    :close-on-press-escape="!managingBank"
    :show-close="!managingBank"
  >
    <form class="bank-rename-form" @submit.prevent="renameChapter">
      <label for="bank-rename-title">新题库名称</label>
      <el-input
        id="bank-rename-title"
        v-model="renamedTitle"
        maxlength="100"
        show-word-limit
        :disabled="managingBank"
      />
      <p>
        题库目录、筛选、新建题目和从题库重新选题时会使用新名称。已经保存的试卷草稿、发布记录和历史答卷保留原名称。
      </p>
      <p>旧 Excel 或已预览但未确认的导入仍含原名称，导入前请修改表格后重新预览。</p>
      <div class="bank-dialog-actions">
        <el-button :disabled="managingBank" @click="renameDialogOpen = false">取消</el-button>
        <el-button
          native-type="submit"
          type="primary"
          :loading="managingBank"
          :disabled="!renamedTitle.trim() || renamedTitle.trim() === renameTarget?.name"
          >保存名称</el-button
        >
      </div>
    </form>
  </el-dialog>
  <el-dialog
    v-model="editorOpen"
    :title="editor.id ? '编辑题目' : '新建题目'"
    width="900"
    top="3vh"
    :close-on-click-modal="false"
    ><el-form label-position="top" @submit.prevent="save"
      ><QuestionVisibilityFields
        v-model:course="editor.courseId"
        v-model:shared="editor.shared"
        :courses="courses"
        :disabled="saving" />
      <div class="bank-fields bank-primary-fields">
        <el-form-item label="题型"
          ><el-select v-model="editor.body.type" :disabled="saving"
            ><el-option label="单选题" value="single" /><el-option
              label="判断题"
              value="judgment" /><el-option label="排序题" value="ordering" /><el-option
              label="Python 补全题"
              value="python" /><el-option
              label="示意图填空"
              value="diagram" /></el-select></el-form-item
        ><el-form-item label="分值"
          ><span v-if="editor.body.type === 'python' && editor.body.python?.grading === 'auto'">
            {{ pythonAutoPoints }} 分（各空合计） </span
          ><span v-else-if="editor.body.type === 'diagram'">{{ diagramPoints }} 分（各空合计）</span
          ><el-input-number
            v-else
            v-model="editor.body.score"
            :min="1"
            :max="100"
            :precision="0"
            :disabled="saving" /></el-form-item
        ><el-form-item label="难度（5 最难）"
          ><el-select v-model="editor.difficulty" :disabled="saving"
            ><el-option
              v-for="level in 5"
              :key="level"
              :label="String(level)"
              :value="level" /></el-select></el-form-item
        ><el-form-item label="年级（选填）"
          ><el-input v-model="editor.grade" maxlength="40"
        /></el-form-item>
      </div>
      <el-form-item label="题干"
        ><el-input
          v-model="editor.body.prompt"
          type="textarea"
          :rows="editor.body.diagram?.layout === 'paper' ? 6 : 3"
          maxlength="5000"
          :disabled="saving"
          placeholder="输入题目文字，也可以配合图片出题。"
      /></el-form-item>
      <div class="bank-picture-row">
        <el-button
          v-if="editor.body.type === 'diagram' && !editor.id"
          type="primary"
          plain
          :disabled="saving"
          @click="loadPaperExample"
          >载入原卷示例</el-button
        >
        <label class="bank-upload"
          ><ImagePlus :size="17" />{{
            editor.body.type === 'diagram' ? '上传示意图底图' : '上传题干图片'
          }}<input
            type="file"
            :accept="
              editor.body.type === 'diagram'
                ? 'image/png,image/jpeg'
                : 'image/png,image/jpeg,image/gif'
            "
            :disabled="saving"
            @change="uploadImage($event)" /></label
        ><span class="muted">{{
          editor.body.type === 'diagram'
            ? 'PNG / JPG，单张小于 4 MB；更换底图后需重新框选'
            : 'PNG / JPG / GIF，单张小于 4 MB'
        }}</span
        ><el-image
          v-if="editor.body.image && editor.body.type !== 'diagram'"
          :src="editor.body.image"
          :preview-src-list="[editor.body.image]"
          preview-teleported
          fit="contain"
        /><el-button
          v-if="editor.body.image"
          :disabled="saving"
          link
          @click="editor.body.image = null"
          >移除图片</el-button
        >
      </div>
      <PythonQuestionEditor
        v-if="editor.body.type === 'python' && editor.body.python"
        v-model="editor.body.python"
        :disabled="saving" />
      <DiagramQuestionEditor
        v-if="editor.body.type === 'diagram' && editor.body.diagram"
        :question="editor.body"
        :disabled="saving" />
      <div v-if="!['python', 'diagram'].includes(editor.body.type)" class="bank-option-heading">
        <strong>{{ editor.body.type === 'ordering' ? '排序步骤' : '选项' }}</strong
        ><el-button
          v-if="editor.body.type !== 'judgment'"
          link
          :disabled="editor.body.options.length >= 8"
          @click="addOption"
          >添加一项</el-button
        >
      </div>
      <div
        v-for="(option, index) in ['python', 'diagram'].includes(editor.body.type)
          ? []
          : editor.body.options"
        :key="option.id"
        class="bank-edit-option"
      >
        <span>{{
          editor.body.type === 'judgment' ? (option.id === 'true' ? '正确' : '错误') : option.id
        }}</span
        ><el-input
          v-model="option.text"
          :disabled="editor.body.type === 'judgment'"
          maxlength="2000"
          :placeholder="`填写${editor.body.type === 'ordering' ? '步骤' : '选项'}文字或上传图片`"
        /><label v-if="editor.body.type !== 'judgment'" class="bank-upload"
          >配图<input
            type="file"
            accept="image/png,image/jpeg,image/gif"
            :disabled="saving"
            @change="uploadImage($event, index)" /></label
        ><el-image
          v-if="option.image"
          :src="option.image"
          :preview-src-list="[option.image]"
          preview-teleported
          fit="contain"
        /><el-button v-if="option.image" link @click="option.image = null">去图</el-button
        ><el-button
          v-if="editor.body.type !== 'judgment'"
          link
          type="danger"
          :disabled="editor.body.options.length <= 2"
          @click="editor.body.options.splice(index, 1)"
          >移除</el-button
        >
      </div>
      <div class="bank-fields bank-answer-fields">
        <el-form-item
          v-if="!['python', 'diagram'].includes(editor.body.type)"
          :label="editor.body.type === 'ordering' ? '正确顺序（用逗号分隔选项编号）' : '标准答案'"
          ><el-input
            v-if="editor.body.type === 'ordering'"
            v-model="orderAnswer"
            placeholder="例如 B,C,A,D" /><el-select v-else v-model="editor.body.correct"
            ><el-option
              v-for="option in editor.body.options"
              :key="option.id"
              :value="option.id"
              :label="
                editor.body.type === 'judgment' ? option.text : option.id
              " /></el-select></el-form-item
        ><el-form-item label="题库 / 章节（选填）"
          ><el-autocomplete
            v-model="editor.chapter"
            :fetch-suggestions="chapterSuggestions"
            maxlength="100"
            placeholder="选现有题库，或输入新名称" /></el-form-item
        ><el-form-item label="知识点（选填）"
          ><el-input v-model="editor.knowledge" maxlength="100"
        /></el-form-item>
      </div>
      <el-form-item label="解析（选填）"
        ><el-input
          v-model="editor.body.explanation"
          type="textarea"
          :rows="2"
          maxlength="5000" /></el-form-item></el-form
    ><template #footer
      ><el-button :disabled="saving" @click="editorOpen = false">取消</el-button
      ><el-button
        type="primary"
        :loading="saving"
        :disabled="editor.shared && !editor.courseId"
        @click="save"
        >保存题目</el-button
      ></template
    ></el-dialog
  >
  <el-dialog
    v-model="importOpen"
    title="批量导入题目"
    width="960"
    top="4vh"
    :close-on-click-modal="false"
    :close-on-press-escape="!importing"
    :show-close="!importing"
    @opened="importDialogReady = true"
    @close="importDialogReady = false"
    @closed="finishImportDialog"
  >
    <el-alert
      v-if="
        guideActive &&
        (guideProgress?.step === 'template' || guideProgress?.step === 'import' || importCompleted)
      "
      :title="
        importCompleted
          ? '通过的题目已入库。可以修正剩余行，也可以关闭窗口后继续组卷。'
          : '选择科目和共享范围后上传文件。确认导入前，预览内容不会写入题库。'
      "
      class="first-import-guide"
      type="success"
      :closable="false"
    />
    <QuestionVisibilityFields
      data-assessment-spotlight="import-visibility"
      v-model:course="importCourse"
      v-model:shared="importShared"
      :courses="courses"
      :disabled="importing"
    />
    <el-alert
      v-if="importNeedsSubject && !importCourse"
      title="这个章节名存在于多个学科，请先选择要追加到哪个学科。"
      type="warning"
      :closable="false"
      class="bank-import-append-note"
    />
    <p class="bank-import-append-note muted">
      同一学科下的同名章节会追加新题，原题保持不变；不同学科的章节分开保存。
    </p>
    <el-alert
      title="有图片时，将题目.xlsx和图片文件夹一起压缩为ZIP；图片栏填写文件名。整个文件不超过5MB。"
      type="info"
      :closable="false"
    />
    <div class="bank-import-controls">
      <FileDropZone
        data-assessment-spotlight="import-file"
        accept=".xlsx,.zip"
        :busy="importing"
        :filename="importFilename"
        @file="previewImport"
        @invalid="ElMessage.warning($event)"
        >支持 .xlsx 或含图片的 .zip，最大 5 MB。<br />难度填写 1～5，5 最难；留空默认
        3。</FileDropZone
      >
      <el-button link type="primary" @click="downloadQuestionTemplate">下载题目导入模板</el-button>
    </div>
    <template v-if="preview"
      ><el-alert
        :type="preview.failedCount ? 'warning' : 'success'"
        :title="
          preview.failedCount
            ? importCompleted !== undefined
              ? `已保存 ${importCompleted} 道题目；还有 ${preview.failedCount} 行未保存。`
              : `${preview.acceptedCount} 道通过，${preview.failedCount} 行待修正，当前尚未保存。`
            : `预览通过，共 ${preview.rows.length} 道题目。确认后才会写入题库。`
        "
        :closable="false" />
      <template v-if="preview.failedCount">
        <div class="bank-import-repair" data-assessment-spotlight="import-repair">
          <el-button :loading="downloadingFailedQuestions" @click="downloadFailedQuestions"
            >下载失败行</el-button
          >
          <span class="muted">{{
            preview.token && importCompleted === undefined
              ? '先保存通过的题目，再上传修正表；不要重复上传原文件。'
              : '修正表只含失败行；修改后从上方上传，不要改动原始行号。'
          }}</span>
        </div>
        <el-table :data="preview.errors" max-height="240">
          <el-table-column prop="row" label="原始行号" width="110" />
          <el-table-column prop="column" label="问题列" width="155" />
          <el-table-column prop="message" label="失败原因" min-width="240" />
        </el-table>
      </template>
      <el-table v-else :data="preview.rows" max-height="360"
        ><el-table-column prop="row" label="行号" width="65" /><el-table-column
          label="题型"
          width="80"
          ><template #default="{ row }">{{
            questionTypeLabel(row.body.type)
          }}</template></el-table-column
        ><el-table-column label="题干" min-width="280"
          ><template #default="{ row }"
            >{{ row.body.prompt || '图片题'
            }}<el-image
              v-if="row.body.image"
              :src="row.body.image"
              class="bank-import-thumb"
              :preview-src-list="[row.body.image]"
              preview-teleported
              fit="contain" /></template></el-table-column
        ><el-table-column prop="body.score" label="分值" width="70" /><el-table-column
          prop="difficulty"
          label="难度"
          width="70" /><el-table-column prop="grade" label="年级" width="90" /><el-table-column
          prop="chapter"
          label="章节"
          min-width="100" /></el-table></template
    ><template #footer
      ><el-button :disabled="importing" @click="importOpen = false">关闭</el-button
      ><el-button
        v-if="importCompleted === undefined"
        data-assessment-spotlight="import-confirm"
        type="primary"
        :loading="importing"
        :disabled="!preview?.token || importSubjectMissing"
        @click="confirmImport"
        >{{
          preview?.failedCount ? `仅追加通过的 ${preview.acceptedCount} 道` : '确认导入'
        }}</el-button
      ></template
    ></el-dialog
  >
</template>
<style scoped>
.first-import-guide {
  margin-bottom: 12px;
}
.bank-import-append-note {
  margin: 0 0 10px;
}
.bank-import-repair {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 12px;
  margin-block: 10px;
}
.bank-sharing-toolbar {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 0 0 14px;
  flex-wrap: wrap;
}
.bank-sharing-toolbar .el-select {
  width: 180px;
}
.bank-scope-switch {
  display: flex;
  align-items: center;
  gap: 4px;
  border: 1px solid #d9e3d9;
  border-radius: 10px;
  background: #f5f7f2;
  padding: 3px;
}
.bank-scope-switch button {
  border: 0;
  background: transparent;
  padding: 6px 12px;
  border-radius: 7px;
  color: #334e41;
  cursor: pointer;
  transition: background-color 0.16s;
}
.bank-scope-switch button[aria-pressed='true'] {
  background: #dfece0;
  color: #143d29;
  font-weight: 650;
}
.bank-scope-switch button:focus-visible {
  outline: 2px solid #347756;
  outline-offset: 1px;
}
.bank-shared-label {
  color: #246544;
}
.shared-question-preview img {
  display: block;
  max-width: 100%;
  max-height: 320px;
  margin: 8px 0;
}
.shared-question-preview li {
  margin-bottom: 8px;
}
@media (prefers-reduced-motion: reduce) {
  .bank-scope-switch button {
    transition: none;
  }
}
.bank-workspace {
  display: grid;
  grid-template-columns: clamp(200px, 20.25vw, 302px) minmax(0, 1fr);
  gap: clamp(9px, 0.7vw, 12px);
  min-height: max(530px, calc(100dvh - 318px));
}
.bank-directory,
.bank-results {
  min-width: 0;
  border: 1px solid #fff;
  border-radius: 21px;
  background: var(--bank-paper);
  box-shadow: 0 8px 23px #386c5519;
}
.bank-directory {
  padding: clamp(17px, 1.61vw, 24px) clamp(10px, 0.94vw, 14px);
}
.directory-header,
.bank-results-header {
  display: flex;
  align-items: center;
  gap: 12px;
}
.directory-header {
  justify-content: space-between;
  gap: 5px;
  margin: 0 6px clamp(16px, 1.9vw, 28px);
}
.directory-header h2,
.bank-results-header h2 {
  margin: 0;
  color: #143732;
  font-size: clamp(20px, 1.61vw, 24px);
  line-height: 1.35;
  font-weight: 625;
}
.directory-header h2 {
  white-space: nowrap;
  font-size: clamp(18px, 1.5vw, 22px);
}
.directory-header .all-banks {
  font-size: 12px;
  white-space: nowrap;
}
.all-banks[aria-pressed='true'] {
  text-decoration: underline;
  text-underline-offset: 4px;
  font-weight: 650;
}
.chapter-grid {
  display: grid;
  align-content: start;
  gap: 11px;
}
.chapter-tile {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 32px;
  align-items: center;
  min-width: 0;
  padding-right: 10px;
  border: 1px solid #d9e4dd;
  border-radius: 11px;
  background: #fffefa;
  color: #2e5a47;
  transition:
    opacity 0.16s ease,
    box-shadow 0.18s ease;
}
.chapter-tile:hover {
  box-shadow: 0 5px 14px #21463813;
}
.chapter-selected {
  border-color: transparent;
  background:
    linear-gradient(#eaf4eb, #eaf4eb) padding-box,
    conic-gradient(
        from 77deg,
        #e3c465 0deg,
        #b4cbb9 32deg,
        #a9c8ba 260deg,
        #73a594 331deg,
        #eee0a0 355deg
      )
      border-box;
}
.chapter-card {
  display: flex;
  align-items: center;
  width: 100%;
  gap: clamp(7px, 0.9vw, 13px);
  min-width: 0;
  min-height: clamp(62px, 5.5vw, 82px);
  padding: 12px 5px 12px clamp(8px, 1.05vw, 15px);
  border: 0;
  border-radius: inherit;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.chapter-card > svg {
  flex: none;
}
.chapter-card:focus-visible {
  outline-offset: -3px;
}
.chapter-copy {
  min-width: 0;
}
.chapter-copy strong,
.chapter-copy small {
  display: block;
}
.chapter-copy strong {
  color: #1d3f36;
  font-size: clamp(14px, 1.1vw, 16px);
  font-weight: 570;
  overflow-wrap: anywhere;
}
.chapter-copy small {
  margin-top: 4px;
  color: var(--bank-muted);
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}
.chapter-card-menu {
  justify-self: end;
}
.chapter-empty {
  margin: 8px 6px;
  color: var(--bank-muted);
  font-size: 14px;
  line-height: 1.65;
}
.bank-icon-button,
.bank-text-button,
.bank-sort {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #285f49;
  font: inherit;
  font-weight: 500;
  cursor: pointer;
}
.bank-text-button {
  padding: 5px 1px;
  font-size: 14px;
}
.bank-text-button:hover:not(:disabled) {
  text-decoration: underline;
  text-underline-offset: 4px;
}
.bank-icon-button {
  width: 31px;
  height: 31px;
  padding: 0;
  color: #48625a;
}
.bank-icon-button:hover:not(:disabled) {
  background: #e4f0e8;
  color: #20563e;
}
.bank-text-button:disabled,
.bank-icon-button:disabled {
  opacity: 0.48;
  cursor: default;
}
.bank-results {
  display: flex;
  flex-direction: column;
  padding: clamp(16px, 1.55vw, 23px) clamp(12px, 1.1vw, 16px) 19px;
}
.bank-results-header {
  padding-inline: 7px;
}
.bank-results-header h2 {
  overflow-wrap: anywhere;
}
.bank-count-pill {
  display: inline-grid;
  place-items: center;
  flex-shrink: 0;
  min-height: 28px;
  padding-inline: 10px;
  border-radius: 999px;
  color: #395d50;
  background: #eaf2e9;
  font-size: 13px;
  white-space: nowrap;
}
.bank-filters {
  display: grid;
  grid-template-columns: minmax(140px, 1fr) clamp(92px, 10.3vw, 153px) clamp(101px, 11.3vw, 168px);
  gap: clamp(8px, 0.9vw, 13px);
  align-items: center;
  margin: clamp(17px, 1.7vw, 25px) 6px clamp(16px, 1.5vw, 22px);
}
.bank-filters :deep(.el-input__wrapper),
.bank-filters :deep(.el-select__wrapper) {
  min-height: 45px;
  border-radius: 9px;
  background: var(--bank-paper);
}
.bank-filters :deep(.el-input__wrapper:not(.is-focus)),
.bank-filters :deep(.el-select__wrapper:not(.is-focused)) {
  box-shadow: 0 0 0 1px #c8d4cd inset;
}
.bank-filters :deep(.el-input__inner),
.bank-filters :deep(.el-select__selected-item) {
  font: inherit;
  font-size: 15px;
}
.bank-filters :deep(.is-transparent) {
  color: #677b72;
}
.bank-table-scroll {
  position: relative;
  max-height: min(
    clamp(315px, calc(100dvh - 460px), 480px),
    calc(clamp(42px, 3.3vw, 49px) + 6 * clamp(49px, 4.2vw, 62px))
  );
  min-height: 135px;
  overflow: auto;
  scrollbar-width: thin;
  border-radius: 8px;
}
.bank-question-table {
  width: 100%;
  table-layout: fixed;
  border-collapse: separate;
  border-spacing: 0;
  color: var(--bank-ink);
  font-size: clamp(14px, 1.08vw, 16px);
}
.bank-col-selection {
  width: clamp(39px, 3.56vw, 53px);
}
.bank-col-type {
  width: clamp(58px, 6.52vw, 97px);
}
.bank-col-difficulty {
  width: clamp(58px, 5.58vw, 83px);
}
.bank-col-score {
  width: clamp(57px, 5.65vw, 84px);
}
.bank-col-actions {
  width: clamp(85px, 8.34vw, 124px);
}
.bank-question-table th,
.bank-question-table td {
  padding: 0 clamp(4px, 0.6vw, 9px);
  text-align: left;
}
.bank-question-table th:first-child,
.bank-question-table td:first-child {
  padding-left: clamp(8px, 1.07vw, 16px);
}
.bank-question-table thead th {
  position: sticky;
  z-index: 2;
  top: 0;
  height: clamp(42px, 3.3vw, 49px);
  background: #edf4ed;
  color: #3e5a50;
  font-weight: 550;
  font-size: 14px;
}
.bank-question-table td {
  height: clamp(49px, 4.2vw, 62px);
  border-bottom: 1px solid #e7ece7;
}
.bank-question-table tbody tr:hover {
  background: #f7faf5;
}
.bank-question-table tbody .bank-row-selected {
  background: #edf5ed;
}
.bank-row-selected td:first-child {
  border-radius: 8px 0 0 8px;
}
.bank-row-selected td:last-child {
  border-radius: 0 8px 8px 0;
}
.bank-question-table :deep(.el-checkbox) {
  --el-checkbox-input-width: 19px;
  --el-checkbox-input-height: 19px;
}
.bank-question-table :deep(.el-checkbox__inner) {
  border-radius: 4px;
}
.bank-sort {
  padding: 2px 0;
  color: inherit;
}
.ascending-order {
  transform: rotate(180deg);
}
.bank-numeric,
.bank-count-pill,
.bank-footer-total {
  font-variant-numeric: tabular-nums;
}
.bank-type-tag {
  display: inline-grid;
  place-items: center;
  min-width: 43px;
  height: 26px;
  padding-inline: 7px;
  border-radius: 6px;
  font-size: 13px;
  font-weight: 500;
  background: #e1eee2;
  color: #2c614b;
  white-space: nowrap;
}
.bank-type-judgment {
  background: #f6edd1;
  color: #675427;
}
.bank-type-ordering {
  background: #e1edf3;
  color: #345c6a;
}
.bank-question-cell {
  display: flex;
  align-items: center;
  gap: 9px;
  border-radius: 7px;
  min-width: 0;
}
.bank-question-cell :deep(.el-image) {
  flex: none;
  width: 51px;
  height: 39px;
  background: #edf4ed;
  border-radius: 6px;
}
.bank-stem {
  min-width: 0;
  padding: 4px 0;
}
.bank-stem > span {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  line-height: 1.55;
}
.bank-stem > small {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--bank-muted);
  font-size: 12px;
  margin-top: 2px;
}
.bank-row-actions {
  display: flex;
  align-items: center;
  gap: clamp(5px, 1.05vw, 16px);
}
.bank-empty-row td {
  height: 124px;
  text-align: center;
  color: var(--bank-muted);
}
.bank-empty-row p {
  margin: 0 0 8px;
}
.bank-limit-note {
  margin: 10px 0;
  color: var(--bank-muted);
  font-size: 12px;
}
.bank-batch-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: clamp(9px, 1.15vw, 17px);
  min-height: 68px;
  margin-top: auto;
  padding: 10px 14px;
  border: 1px solid #dbe6dd;
  border-radius: 13px;
  background: #f6f8f2;
  font-size: 14px;
}
.bank-batch-actions strong {
  font-weight: 550;
  white-space: nowrap;
}
.bank-batch-actions .el-button {
  --el-button-text-color: #984738;
  --el-button-border-color: #d1a69a;
  --el-button-bg-color: #fffaf7;
  min-height: 37px;
  margin: 0;
}
.bank-batch-actions .el-button.is-disabled {
  opacity: 0.68;
}
.bank-footer-total {
  margin-left: auto;
  color: var(--bank-muted);
}
.bank-rename-form {
  display: grid;
  gap: 11px;
}
.bank-rename-form label {
  font-weight: 650;
}
.bank-rename-form p {
  margin: 0;
  color: var(--muted);
  line-height: 1.6;
}
.bank-dialog-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 9px;
}
.bank-caption {
  margin: 16px 0 22px;
  font-size: 12px;
  line-height: 1.8;
}
@media (max-width: 1250px) {
  .bank-col-selection {
    width: 39px;
  }
  .bank-col-type {
    width: 60px;
  }
  .bank-col-difficulty,
  .bank-col-score {
    width: 58px;
  }
  .bank-col-actions {
    width: 83px;
  }
  .bank-filters {
    margin-inline: 0;
  }
}
.bank-fields {
  display: grid;
  grid-template-columns: 1fr 1fr 1fr;
  gap: 20px;
}
.bank-primary-fields {
  grid-template-columns: repeat(4, minmax(0, 1fr));
}
.bank-picture-row {
  display: flex;
  align-items: center;
  gap: 15px;
  margin: 4px 0 24px;
  font-size: 12px;
}
.bank-upload {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border: 1px solid var(--border);
  padding: 8px 11px;
  border-radius: 7px;
  cursor: pointer;
  white-space: nowrap;
  font-size: 12px;
}
.bank-upload input {
  display: none;
}
.bank-picture-row > .el-image {
  width: 110px;
  height: 70px;
  background: var(--surface-subtle);
}
.bank-option-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}
.bank-edit-option {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 10px 0;
}
.bank-edit-option > span {
  min-width: 30px;
  color: var(--muted);
  font-size: 13px;
}
.bank-edit-option .el-input {
  flex: 1;
}
.bank-edit-option > .el-image {
  width: 65px;
  height: 42px;
  flex-shrink: 0;
}
.bank-answer-fields {
  margin-top: 24px;
}
.bank-import-controls {
  display: grid;
  justify-items: stretch;
  gap: 9px;
  margin: 16px 0;
}
.bank-import-controls > .el-button {
  justify-self: end;
}
.bank-import-thumb {
  width: 70px;
  height: 46px;
  vertical-align: middle;
  margin-left: 14px;
}
</style>
