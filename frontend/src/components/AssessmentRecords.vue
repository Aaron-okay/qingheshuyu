<script setup lang="ts">
import {
  computed,
  defineAsyncComponent,
  onBeforeUnmount,
  onMounted,
  reactive,
  ref,
  watch,
} from 'vue';
import { Download, Flag, ArrowLeft, ChevronRight, Users, BookOpen } from 'lucide-vue-next';
import { request, runAction, downloadFile, SessionExpiredError } from '../api';
import { feedback } from '../uiFeedback';
import { appState } from '../store';
import {
  assessmentTime,
  submissionReasonLabel,
  type AssessmentRecord,
  type Publication,
} from '../assessment/managementTypes';
import {
  formatQuestionTime,
  responseIsCorrect,
  type AnswerSession,
} from '../assessment/answerModel';
import type { AssessmentChartOption } from '../assessment/analysisCharts';
import AnswerQuestionCard from './AnswerQuestionCard.vue';
import AssessmentBarChart from './AssessmentBarChart.vue';
import { afterDialogReturn, useRememberedTabScroll } from './useRememberedTabScroll';
const AssessmentAnalysis = defineAsyncComponent(() => import('./AssessmentAnalysis.vue'));
const props = defineProps<{ publicationId?: string; active?: boolean }>();
const section = defineModel<'list' | 'analysis'>('view', { default: 'list' });
const analysisVisited = ref(section.value === 'analysis');
watch(section, (view) => {
  if (view === 'analysis') analysisVisited.value = true;
});
useRememberedTabScroll(section, () => !!props.active);
const filters = reactive({
  classId: '',
  date: '',
  student: '',
  publicationId: props.publicationId ?? '',
});
const classes = computed(() =>
  appState.catalogs.classes.filter((row) => row.term_id === appState.termId),
);
const records = ref<AssessmentRecord[]>([]),
  loading = ref(false),
  saving = ref(false),
  detail = ref<AnswerSession>(),
  selected = ref<AssessmentRecord>();
const publications = ref<Publication[]>([]);
const rowsError = ref('');
const noteError = ref('');
let returnFromDetail: (() => void) | undefined;
let returnFromNote: (() => void) | undefined;
const appliedPublication = ref('');
const expandedStudents = ref<string[]>([]);
const studentGroups = computed(() => {
  const groups = new Map<string, AssessmentRecord[]>();
  for (const record of records.value) {
    if (!groups.has(record.student_id)) groups.set(record.student_id, []);
    groups.get(record.student_id)!.push(record);
  }
  return [...groups].map(([id, attempts]) => {
    attempts.sort(
      (first, second) =>
        first.started_at.localeCompare(second.started_at) || Number(first.id) - Number(second.id),
    );
    const submitted = attempts
      .filter((record) => record.status === 'submitted')
      .sort(
        (first, second) =>
          (first.submitted_at ?? '').localeCompare(second.submitted_at ?? '') ||
          Number(first.id) - Number(second.id),
      );
    const first = submitted[0];
    const latest = submitted[submitted.length - 1];
    const scores = submitted
      .map((record) => record.total_score)
      .filter((score): score is number => score !== null);
    return {
      id,
      name: attempts[0].student_name,
      studentNo: attempts[0].student_no,
      attempts,
      submitted,
      first,
      latest,
      highest: scores.length ? Math.max(...scores) : null,
    };
  });
});
const summary = computed(() => {
  const students = studentGroups.value;
  const scores = students
    .map((student) => student.latest?.total_score)
    .filter((score): score is number => score != null);
  return {
    participated: students.length,
    submitted: students.filter((student) => student.submitted.length).length,
    attempts: students.reduce((count, student) => count + student.submitted.length, 0),
    average: scores.length
      ? Math.round((scores.reduce((sum, score) => sum + score, 0) / scores.length) * 10) / 10
      : null,
  };
});
const selectedPublication = computed(() =>
  publications.value.find((item) => item.id === appliedPublication.value),
);
function trendOption(attempts: AssessmentRecord[]): AssessmentChartOption {
  return {
    animation: false,
    grid: { left: 40, right: 20, top: 20, bottom: 30 },
    xAxis: {
      type: 'category',
      data: attempts.map((attempt) => assessmentTime(attempt.submitted_at)),
      axisTick: { show: false },
      axisLabel: { hideOverlap: true },
    },
    yAxis: {
      type: 'value',
      min: 0,
      max: attempts[0]?.maximum_score || 100,
      splitLine: { lineStyle: { color: '#e8eceb' } },
    },
    tooltip: { trigger: 'axis', confine: true },
    series: [
      {
        type: 'line',
        data: attempts.map((record) => record.total_score),
        symbol: 'circle',
        symbolSize: 8,
        lineStyle: { color: '#168078', width: 2 },
        itemStyle: { color: '#168078' },
      },
    ],
  };
}
const browseMode = ref<'class' | 'task'>('class');
const browseClass = ref<string | null>(null);
const browseBatch = ref<string | null>(null);
const completedPublications = computed(() =>
  publications.value.filter((item) => (item.started_count ?? 0) > 0),
);
const classGroups = computed(() => {
  const groups = new Map<string, { id: string; name: string; tasks: Publication[] }>();
  for (const item of completedPublications.value) {
    if (!item.class_id) continue;
    if (!groups.has(item.class_id))
      groups.set(item.class_id, { id: item.class_id, name: item.class_name, tasks: [] });
    groups.get(item.class_id)!.tasks.push(item);
  }
  return [...groups.values()].sort((a, b) =>
    a.name.localeCompare(b.name, 'zh-CN', { numeric: true }),
  );
});
const taskGroups = computed(() => {
  const groups = new Map<string, Publication[]>();
  for (const item of completedPublications.value) {
    const key = item.publication_batch_id
      ? `batch-${item.publication_batch_id}-${item.paper_version}`
      : `publication-${item.id}`;
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key)!.push(item);
  }
  return [...groups].map(([key, tasks]) => ({
    key,
    title: tasks[0].title,
    releasedAt: tasks[0].created_at ?? tasks[0].opens_at,
    version: tasks[0].paper_version?.slice(0, 8),
    tasks,
  }));
});
const currentClass = computed(() =>
  classGroups.value.find((item) => item.id === browseClass.value),
);
const currentTask = computed(() => taskGroups.value.find((item) => item.key === browseBatch.value));
async function loadPublications() {
  await runAction(async () => {
    publications.value = await request('/assessment/publications');
  });
}
function selectPublication(item: Publication) {
  filters.publicationId = item.id;
}
const appliedQuery = ref('');
const filterQuery = computed(() => {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(filters)) {
    if (value?.trim()) query.set(key, value.trim());
  }
  return query.toString();
});
const filterPublication = computed(() =>
  publications.value.find((item) => item.id === filters.publicationId),
);
let searchRevision = 0;
let studentTimer: ReturnType<typeof setTimeout> | undefined;
const detailOpen = ref(false),
  detailTitle = ref(''),
  noteOpen = ref(false),
  note = ref(''),
  marked = ref(false);
const wrongOnly = ref(false);
const detailQuestions = computed(() => {
  const attempt = detail.value;
  if (!attempt) return [];
  return attempt.questions
    .map((question, index) => ({ question, index }))
    .filter(({ question }) => {
      if (!wrongOnly.value) return true;
      const response = attempt.responses[question.id];
      if (
        response == null ||
        question.manualGradePending ||
        question.gradeAdjustment === 'exclude' ||
        question.gradeAdjustment === 'award'
      )
        return false;
      if (question.earnedScore != null && question.score != null)
        return question.earnedScore < question.score;
      return !responseIsCorrect(question, response);
    });
});
async function load() {
  clearTimeout(studentTimer);
  const revision = ++searchRevision;
  const query = filterQuery.value;
  const publicationId = filters.publicationId;
  const path = publicationId
    ? `/assessment/records/publication/${publicationId}`
    : '/assessment/records';
  loading.value = true;
  rowsError.value = '';
  try {
    const rows = await request<AssessmentRecord[]>(`${path}?${query}`);
    if (revision !== searchRevision) return;
    records.value = rows;
    if (appliedQuery.value !== query) expandedStudents.value = [];
    appliedPublication.value = publicationId;
    appliedQuery.value = query;
  } catch (error) {
    if (revision === searchRevision) {
      records.value = [];
      appliedPublication.value = publicationId;
      if (!(error instanceof SessionExpiredError))
        rowsError.value = error instanceof Error ? error.message : '答卷记录加载失败';
    }
  } finally {
    if (revision === searchRevision) loading.value = false;
  }
}
watch(
  [
    () => filters.publicationId,
    () => filters.classId,
    () => filters.date,
    () => filters.student.trim(),
  ],
  ([publication, schoolClass, date, student], [oldPublication, oldClass, oldDate]) => {
    if (
      publication !== oldPublication ||
      schoolClass !== oldClass ||
      date !== oldDate ||
      !student
    ) {
      void load();
      return;
    }
    clearTimeout(studentTimer);
    searchRevision += 1;
    loading.value = true;
    studentTimer = setTimeout(load, 300);
  },
);
watch(
  () => props.publicationId,
  (value) => {
    filters.publicationId = value ?? '';
  },
);
async function view(attemptId: string, name: string, title: string) {
  const returnToRow = afterDialogReturn();
  if (
    await runAction(async () => {
      detail.value = await request(`/assessment/records/${attemptId}`);
      detailTitle.value = `${name} · ${title}`;
    })
  ) {
    wrongOnly.value = false;
    returnFromDetail = returnToRow;
    detailOpen.value = true;
  }
}
const pythonScores = ref<Record<string, number | undefined>>({});
const gradingQuestion = ref('');
async function savePythonGrade(questionId: string) {
  const active = detail.value;
  const score = pythonScores.value[questionId];
  if (!active || score == null || gradingQuestion.value) return;
  gradingQuestion.value = questionId;
  try {
    const saved = await runAction(async () => {
      const updated = await request<AnswerSession>(
        `/assessment/records/${active.id}/python-grade`,
        'PUT',
        {
          questionId,
          score,
          revision: active.revision,
        },
      );
      if (detail.value?.id === updated.id) detail.value = updated;
      delete pythonScores.value[questionId];
    }, '已保存本题评分');
    if (saved) await load();
  } finally {
    gradingQuestion.value = '';
  }
}
watch(
  () => detail.value?.id,
  () => {
    pythonScores.value = {};
  },
);
function editNote(row: AssessmentRecord) {
  returnFromNote = afterDialogReturn();
  noteError.value = '';
  selected.value = row;
  note.value = row.teacher_note ?? '';
  marked.value = !!row.teacher_marked;
  noteOpen.value = true;
}
async function saveNote() {
  if (!selected.value) return;
  saving.value = true;
  noteError.value = '';
  try {
    await request(`/assessment/records/${selected.value.id}/note`, 'PUT', {
      revision: selected.value.note_revision,
      note: note.value,
      marked: marked.value,
    });
    feedback.success('标记和备注已保存');
    noteOpen.value = false;
    await load();
  } catch (error) {
    if (!(error instanceof SessionExpiredError))
      noteError.value = error instanceof Error ? error.message : '备注未保存，请重试。';
  } finally {
    saving.value = false;
  }
}
async function exportRecords() {
  await runAction(() =>
    downloadFile(`/assessment/records/export?${appliedQuery.value}`, '答题记录.xlsx'),
  );
}
const pdfBusy = ref(false);
async function downloadResultPdf(kind: 'grade' | 'answer') {
  if (!detail.value || pdfBusy.value) return;
  pdfBusy.value = true;
  try {
    await runAction(() =>
      downloadFile(
        `/assessment/records/${detail.value?.id}/pdf?kind=${kind}`,
        kind === 'grade' ? '个人成绩单（A4）.pdf' : '已作答卷（A4）.pdf',
      ),
    );
  } finally {
    pdfBusy.value = false;
  }
}
onMounted(() => {
  void load();
  void loadPublications();
});
onBeforeUnmount(() => {
  clearTimeout(studentTimer);
  searchRevision += 1;
});
const browseMotion = ref(false);
function selectBrowseMode(mode: 'class' | 'task', event: MouseEvent) {
  if (browseMode.value === mode) return;
  browseMotion.value = event.detail > 0;
  browseMode.value = mode;
}
</script>
<template>
  <el-tabs v-model="section" class="assessment-record-tabs">
    <el-tab-pane label="答卷列表" name="list">
      <section class="panel assessment-records">
        <div class="record-toolbar">
          <div>
            <h2>答题记录</h2>
            <p class="muted">历史答卷保留原始题目、答案与分值，教师关注和备注独立保存。</p>
          </div>
          <el-button
            :disabled="loading || !records.length || appliedQuery !== filterQuery"
            @click="exportRecords"
            ><Download :size="16" />导出当前结果</el-button
          >
        </div>
        <div class="record-browser">
          <div class="browse-heading">
            <div>
              <strong>浏览答题情况</strong>
              <p>选择班级或任务，查看有学生参与的记录</p>
            </div>
            <div
              class="browse-switch"
              :data-mode="browseMode"
              :data-motion="browseMotion"
              role="group"
              aria-label="浏览方式"
            >
              <span class="browse-lens" aria-hidden="true">
                <span class="browse-lens-left">
                  <span class="browse-lens-counter">
                    <span class="browse-lens-right">
                      <span class="browse-lens-surface"><span class="browse-liquid-glint" /></span>
                    </span>
                  </span>
                </span>
              </span>
              <button
                type="button"
                :class="{ active: browseMode === 'class' }"
                :aria-pressed="browseMode === 'class'"
                @click="selectBrowseMode('class', $event)"
              >
                按班级
              </button>
              <button
                type="button"
                :class="{ active: browseMode === 'task' }"
                :aria-pressed="browseMode === 'task'"
                @click="selectBrowseMode('task', $event)"
              >
                按任务
              </button>
            </div>
          </div>
          <template v-if="browseMode === 'class'">
            <template v-if="browseClass === null">
              <div v-if="classGroups.length" class="browse-grid">
                <button
                  v-for="group in classGroups"
                  :key="group.id"
                  type="button"
                  class="browse-card"
                  @click="browseClass = group.id"
                >
                  <span class="browse-icon"><Users :size="19" /></span
                  ><span class="browse-card-text"
                    ><strong>{{ group.name }}</strong
                    ><small>{{ group.tasks.length }} 个任务有学生参与</small></span
                  ><ChevronRight :size="17" />
                </button>
              </div>
              <p v-else class="browse-empty">暂时没有学生参与的任务。</p>
            </template>
            <template v-else>
              <div class="browse-path">
                <button type="button" @click="browseClass = null">
                  <ArrowLeft :size="15" />全部班级</button
                ><ChevronRight :size="14" /><strong>{{ currentClass?.name }}</strong>
              </div>
              <div class="browse-rows">
                <button
                  v-for="item in currentClass?.tasks"
                  :key="item.id"
                  type="button"
                  @click="selectPublication(item)"
                >
                  <span
                    ><strong>{{ item.title }}</strong
                    ><small
                      >{{ item.mode === 'exam' ? '考试' : '练习' }} · 开放
                      {{ assessmentTime(item.opens_at) }}</small
                    ></span
                  ><span
                    >{{ item.started_count }} 人参与 · {{ item.submitted_count }} 人交卷
                    <ChevronRight :size="16"
                  /></span>
                </button>
              </div>
            </template>
          </template>
          <template v-else>
            <template v-if="browseBatch === null">
              <div v-if="taskGroups.length" class="browse-grid">
                <button
                  v-for="group in taskGroups"
                  :key="group.key"
                  type="button"
                  class="browse-card"
                  @click="browseBatch = group.key"
                >
                  <span class="browse-icon"><BookOpen :size="19" /></span
                  ><span class="browse-card-text"
                    ><strong>{{ group.title }}</strong
                    ><small
                      >{{ group.tasks.length }} 个班级有作答 ·
                      {{ assessmentTime(group.releasedAt) }} 发布</small
                    >
                    <small v-if="group.version">试卷版本 {{ group.version }}</small></span
                  ><ChevronRight :size="17" />
                </button>
              </div>
              <p v-else class="browse-empty">暂时没有学生参与的任务。</p>
            </template>
            <template v-else>
              <div class="browse-path">
                <button type="button" @click="browseBatch = null">
                  <ArrowLeft :size="15" />全部任务</button
                ><ChevronRight :size="14" /><strong>{{ currentTask?.title }}</strong>
              </div>
              <p v-if="currentTask" class="browse-hint">
                {{ assessmentTime(currentTask.releasedAt) }} 发布<span v-if="currentTask.version">
                  · 试卷版本 {{ currentTask.version }}</span
                >
              </p>
              <div class="browse-rows">
                <button
                  v-for="item in currentTask?.tasks"
                  :key="item.id"
                  type="button"
                  @click="selectPublication(item)"
                >
                  <span
                    ><strong>{{ item.class_name }}</strong
                    ><small
                      >{{ item.mode === 'exam' ? '考试' : '练习' }} · 开放
                      {{ assessmentTime(item.opens_at) }}</small
                    ></span
                  ><span
                    >{{ item.started_count }} 人参与 · {{ item.submitted_count }} 人交卷
                    <ChevronRight :size="16"
                  /></span>
                </button>
              </div>
            </template>
          </template>
          <p v-if="publications.length === 500" class="browse-hint">
            浏览范围为最近 500 次任务发布。
          </p>
        </div>
        <div class="record-filters">
          <el-select
            v-model="filters.classId"
            clearable
            filterable
            placeholder="全部班级"
            aria-label="答题记录班级"
            ><el-option
              v-for="row in classes"
              :key="row.id"
              :value="row.id"
              :label="row.name" /></el-select
          ><el-date-picker
            v-model="filters.date"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="作答日期"
            :show-confirm="false"
          /><el-input
            v-model="filters.student"
            clearable
            placeholder="姓名或答题编号"
            aria-label="搜索答题学生"
            @keyup.enter="load"
          /><el-button
            v-if="filters.publicationId"
            @click="filters.publicationId = ''"
            :aria-label="
              filterPublication
                ? `清除任务筛选：${filterPublication.title}（${filterPublication.class_name}）`
                : '清除任务筛选'
            "
            >{{
              filterPublication
                ? `${filterPublication.title} · ${filterPublication.class_name} ×`
                : '清除任务筛选'
            }}</el-button
          >
        </div>
        <p v-if="rowsError" class="record-inline-error" role="alert">
          {{ rowsError }} <el-button link type="primary" @click="load">重试当前筛选</el-button>
        </p>
        <div v-else-if="appliedPublication" v-loading="loading" class="student-overview">
          <div class="overview-heading">
            <div>
              <h3>
                {{ selectedPublication?.class_name }} ·
                {{ selectedPublication?.title || '答题任务' }}
              </h3>
              <p>按当前筛选结果汇总，展开可查看符合条件的答卷。</p>
            </div>
          </div>
          <div class="overview-metrics">
            <div>
              <span>参与学生</span><strong>{{ summary.participated }}<small> 人</small></strong>
            </div>
            <div>
              <span>已交卷学生</span><strong>{{ summary.submitted }}<small> 人</small></strong>
            </div>
            <div>
              <span>已交答卷</span><strong>{{ summary.attempts }}<small> 份</small></strong>
            </div>
            <div>
              <span>最近成绩平均</span
              ><strong
                >{{ summary.average ?? '—'
                }}<small v-if="summary.average !== null"> 分</small></strong
              >
            </div>
          </div>
          <el-table
            :data="studentGroups"
            row-key="id"
            v-model:expand-row-keys="expandedStudents"
            empty-text="没有符合条件的答卷。"
          >
            <el-table-column type="expand"
              ><template #default="{ row }">
                <div class="attempt-expanded">
                  <div class="attempt-history">
                    <h4>历次答卷</h4>
                    <div
                      v-for="(attempt, index) in row.attempts"
                      :key="attempt.id"
                      class="attempt-row"
                    >
                      <span>第 {{ index + 1 }} 次</span
                      ><span>{{
                        attempt.status === 'submitted'
                          ? assessmentTime(attempt.submitted_at)
                          : attempt.status === 'closed'
                            ? '已结束 · 未交卷'
                            : '作答中'
                      }}</span>
                      <strong>{{
                        attempt.total_score === null
                          ? attempt.status === 'submitted'
                            ? '待批改'
                            : '—'
                          : `${attempt.total_score} / ${attempt.maximum_score} 分`
                      }}</strong>
                      <span>{{ formatQuestionTime(attempt.active_milliseconds) }}</span>
                      <el-button
                        link
                        type="primary"
                        @click="view(attempt.id, attempt.student_name, attempt.title)"
                        >{{
                          attempt.status === 'submitted' && attempt.total_score === null
                            ? '批改答卷'
                            : '查看答卷'
                        }}</el-button
                      >
                      <el-button link @click="editNote(attempt)">标记 / 备注</el-button>
                    </div>
                  </div>
                  <div class="attempt-trend">
                    <h4>成绩变化</h4>
                    <AssessmentBarChart
                      v-if="row.submitted.length >= 2"
                      :option="trendOption(row.submitted)"
                      :description="`${row.name}的历次交卷成绩`"
                    />
                    <p v-else>交卷两次后显示成绩变化。</p>
                  </div>
                </div>
              </template></el-table-column
            >
            <el-table-column label="学生" min-width="150"
              ><template #default="{ row }"
                ><strong>{{ row.name }}</strong>
                <p class="muted">{{ row.studentNo }}</p></template
              ></el-table-column
            >
            <el-table-column label="作答次数" width="105"
              ><template #default="{ row }">{{ row.attempts.length }} 次</template></el-table-column
            >
            <el-table-column label="首次得分" width="105"
              ><template #default="{ row }">{{
                row.first?.total_score ?? '—'
              }}</template></el-table-column
            >
            <el-table-column label="最近得分" width="105"
              ><template #default="{ row }">{{
                row.latest ? (row.latest.total_score ?? '待批改') : '—'
              }}</template></el-table-column
            >
            <el-table-column label="最高分" width="90"
              ><template #default="{ row }">{{ row.highest ?? '—' }}</template></el-table-column
            >
            <el-table-column label="最近交卷" min-width="130"
              ><template #default="{ row }">{{
                assessmentTime(row.latest?.submitted_at ?? null)
              }}</template></el-table-column
            >
            <el-table-column label="操作" width="100"
              ><template #default="{ row }"
                ><el-button
                  link
                  type="primary"
                  @click="
                    expandedStudents = expandedStudents.includes(row.id)
                      ? expandedStudents.filter((id) => id !== row.id)
                      : [...expandedStudents, row.id]
                  "
                  >{{ expandedStudents.includes(row.id) ? '收起' : '查看详情' }}</el-button
                ></template
              ></el-table-column
            >
          </el-table>
          <p class="overview-note">
            人数按学生去重，答卷数包含重复练习。平均分按每位学生最近一次交卷计算，用时为记录到的作答时间。
          </p>
        </div>
        <el-table
          v-else
          v-loading="loading"
          :data="records"
          empty-text="没有匹配的答卷。学生开始答题后会显示在这里。"
          ><el-table-column label="学生" width="150"
            ><template #default="{ row }"
              ><strong>{{ row.student_name }}</strong>
              <p class="muted">{{ row.student_no }}</p></template
            ></el-table-column
          ><el-table-column label="任务 / 班级" min-width="210"
            ><template #default="{ row }"
              >{{ row.title }}
              <p class="muted">
                {{ row.class_name }}<span v-if="row.purpose === 'makeup'"> · 补测</span
                ><span v-else-if="row.purpose === 'correction'"> · 订正</span>
              </p>
              <p v-if="row.source_title" class="muted">原任务 · {{ row.source_title }}</p></template
            ></el-table-column
          ><el-table-column label="分数" width="95"
            ><template #default="{ row }">{{
              row.total_score === null ? '—' : `${row.total_score} / ${row.maximum_score}`
            }}</template></el-table-column
          ><el-table-column label="状态 / 交卷方式" width="135"
            ><template #default="{ row }"
              ><el-tag
                :type="
                  row.status === 'submitted' && row.total_score !== null ? 'success' : 'warning'
                "
                >{{
                  row.status === 'submitted'
                    ? row.total_score === null
                      ? '待批改'
                      : '已交卷'
                    : row.status === 'closed'
                      ? '已结束 · 未交卷'
                      : '作答中'
                }}</el-tag
              >
              <p v-if="row.status === 'submitted'" class="muted">
                {{ submissionReasonLabel(row.submission_reason) }}
              </p></template
            ></el-table-column
          ><el-table-column label="开始 / 交卷" min-width="150"
            ><template #default="{ row }"
              >{{ assessmentTime(row.started_at) }}
              <p class="muted">{{ assessmentTime(row.submitted_at) }}</p></template
            ></el-table-column
          ><el-table-column label="教师关注" min-width="180"
            ><template #default="{ row }"
              ><span class="record-mark" v-if="row.teacher_marked"><Flag :size="14" />已关注</span>
              <p class="record-note">{{ row.teacher_note || '—' }}</p></template
            ></el-table-column
          ><el-table-column label="操作" width="170"
            ><template #default="{ row }"
              ><el-button link type="primary" @click="view(row.id, row.student_name, row.title)">{{
                row.status === 'submitted' && row.total_score === null ? '批改答卷' : '查看答卷'
              }}</el-button
              ><el-button link @click="editNote(row)">标记 / 备注</el-button></template
            ></el-table-column
          ></el-table
        >
        <p v-if="records.length >= 500" class="muted">
          导出及普通列表最多包含最近 500 份答卷，请缩小筛选范围。
        </p>
      </section>
    </el-tab-pane>
    <el-tab-pane label="学情分析" name="analysis">
      <AssessmentAnalysis
        v-if="analysisVisited"
        :publication-id="publicationId"
        @view="view"
        @back="section = 'list'"
      />
    </el-tab-pane>
  </el-tabs>
  <el-dialog
    v-model="noteOpen"
    title="教师关注与备注"
    width="560"
    :close-on-click-modal="false"
    @closed="returnFromNote?.()"
    ><p class="record-student">{{ selected?.student_name }} · {{ selected?.title }}</p>
    <el-checkbox v-model="marked">需要后续跟进</el-checkbox
    ><el-input
      v-model="note"
      type="textarea"
      :rows="5"
      maxlength="1000"
      show-word-limit
      placeholder="例如：第3题需要再讲解，下节课检查订正。"
    />
    <p v-if="noteError" class="record-inline-error" role="alert">
      {{ noteError }} 已保留你填写的内容。
    </p>
    <template #footer
      ><el-button :disabled="saving" @click="noteOpen = false">取消</el-button
      ><el-button type="primary" :loading="saving" @click="saveNote">保存</el-button></template
    ></el-dialog
  >
  <el-dialog
    v-model="detailOpen"
    :title="detailTitle"
    width="1100"
    top="3vh"
    @closed="returnFromDetail?.()"
    ><div v-if="detail" class="assessment-answer-review">
      <div class="record-review-summary">
        {{
          detail.closedByTeacher
            ? '已结束，未交卷'
            : detail.submittedAt === null
              ? '作答中，仅供教师查看'
              : detail.gradingPending
                ? '已交卷 · 待批改'
                : '已交卷'
        }}
        ·
        <span v-if="detail.submissionReason"
          >{{ submissionReasonLabel(detail.submissionReason) }} ·
        </span>
        {{ detail.totalScore ?? '—' }} / {{ detail.maximumScore }} 分 · 答对
        {{ detail.correctCount ?? '—' }} / {{ detail.questions.length }} 题
      </div>
      <div v-if="detail.submittedAt !== null" class="record-wrong-filter">
        <el-checkbox v-model="wrongOnly">只看错题</el-checkbox>
        <span v-if="wrongOnly">不包括未答、未批改或已送分的题目。</span>
        <el-button
          v-if="detail.scoreAvailable"
          :disabled="pdfBusy"
          @click="downloadResultPdf('grade')"
          >下载 A4 成绩单</el-button
        >
        <el-button :disabled="pdfBusy" @click="downloadResultPdf('answer')"
          >下载 A4 已作答卷</el-button
        >
      </div>
      <p v-if="wrongOnly && !detailQuestions.length" class="muted">这份答卷没有可显示的错题。</p>
      <div v-for="{ question, index } in detailQuestions" :key="question.id">
        <AnswerQuestionCard
          :question="question"
          :index="index"
          :response="detail.responses[question.id]"
          :marked="detail.markedIds.includes(question.id)"
          :reviewed="detail.submittedAt !== null"
          :show-score="!question.manualGradePending"
          :readonly="true"
        />
        <div v-if="question.manualGradePending" class="python-grade-row">
          <strong>人工批改 · 第 {{ index + 1 }} 题</strong>
          <el-input-number
            v-model="pythonScores[question.id]"
            :min="0"
            :max="question.score ?? 10"
            :precision="0"
            :disabled="!!gradingQuestion"
            :aria-label="`第 ${index + 1} 题得分`"
          />
          <span>/ {{ question.score }} 分</span>
          <el-button
            type="primary"
            :loading="gradingQuestion === question.id"
            :disabled="pythonScores[question.id] == null || !!gradingQuestion"
            @click="savePythonGrade(question.id)"
            >保存评分</el-button
          >
        </div>
      </div>
    </div></el-dialog
  >
</template>
<style scoped>
.record-wrong-filter {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin: 12px 0;
  color: #4e5c53;
}
.record-inline-error {
  padding: 8px 12px;
  border: 1px solid #ead8cd;
  border-radius: 8px;
  background: #fbf0ea;
  color: #853d32;
  font-size: 13px;
}
.python-grade-row {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  align-items: center;
  margin: 8px 0 18px;
  padding: 12px 16px;
  border: 1px solid #d6e1d8;
  border-radius: 9px;
  background: #f2f6f1;
}
.assessment-record-tabs :deep(.el-tabs__header) {
  padding-inline: 10px;
}
.assessment-records {
  padding: 24px;
}
.overview-heading {
  margin: 25px 0 16px;
}
.overview-heading h3 {
  font-size: 18px;
  margin: 0;
}
.overview-heading p,
.overview-note {
  margin: 7px 0 0;
  font-size: 12px;
  color: var(--muted);
}
.overview-metrics {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--surface-subtle);
  margin-bottom: 20px;
}
.overview-metrics > div {
  display: grid;
  gap: 8px;
  padding: 17px 20px;
}
.overview-metrics > div + div {
  border-left: 1px solid var(--border);
}
.overview-metrics span {
  color: var(--muted);
  font-size: 13px;
}
.overview-metrics strong {
  font-size: 24px;
  color: var(--brand);
}
.overview-metrics small {
  font-size: 13px;
  font-weight: 400;
}
.attempt-expanded {
  display: grid;
  grid-template-columns: minmax(0, 1.5fr) minmax(260px, 1fr);
  gap: 18px;
  padding: 18px;
  background: var(--surface-subtle);
}
.attempt-history,
.attempt-trend {
  min-width: 0;
  padding: 16px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 9px;
}
.attempt-history h4,
.attempt-trend h4 {
  margin: 0 0 12px;
  font-size: 14px;
}
.attempt-row {
  display: grid;
  grid-template-columns: 70px minmax(100px, 1fr) 80px 70px auto auto;
  align-items: center;
  gap: 8px;
  padding: 10px 0;
  border-top: 1px solid var(--border);
  font-size: 12px;
}
.attempt-row strong {
  font-size: 13px;
}
.attempt-trend {
  --assessment-chart-height: 190px;
}
.attempt-trend p {
  color: var(--muted);
  font-size: 13px;
}
.record-browser {
  margin: 0 0 26px;
  padding: 20px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--surface-subtle);
}
.browse-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 18px;
  margin-bottom: 16px;
}
.browse-heading strong {
  font-size: 16px;
}
.browse-heading p,
.browse-hint {
  margin: 5px 0 0;
  color: var(--muted);
  font-size: 12px;
}
.browse-switch {
  --browse-gutter: 4px;
  --browse-gap: 3px;
  --browse-travel: calc(50% + var(--browse-gap) / 2);
  --browse-out: cubic-bezier(0.23, 1, 0.32, 1);
  --browse-leading: 160ms;
  --browse-trailing: 250ms;
  --browse-left-duration: var(--browse-leading);
  --browse-right-duration: var(--browse-trailing);
  position: relative;
  isolation: isolate;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  padding: var(--browse-gutter);
  gap: var(--browse-gap);
  overflow: hidden;
  border-radius: 13px;
  background: linear-gradient(152deg, #edf3f0, #dce9e2);
  border: 1px solid #bdd3c5;
  box-shadow:
    inset 0 1px 1px #65877924,
    0 2px 5px #264b3707;
}
.browse-lens {
  pointer-events: none;
  position: absolute;
  z-index: 0;
  inset: var(--browse-gutter);
}
.browse-lens-left,
.browse-lens-counter,
.browse-lens-right {
  position: absolute;
  inset: 0;
  transform: translate3d(0, 0, 0);
}
.browse-lens-left,
.browse-lens-right {
  overflow: hidden;
}
.browse-lens-left {
  border-radius: 999px 0 0 999px;
}
.browse-lens-right {
  border-radius: 0 999px 999px 0;
  transform: translate3d(calc(-1 * var(--browse-travel)), 0, 0);
}
.browse-switch[data-mode='task'] {
  --browse-left-duration: var(--browse-trailing);
  --browse-right-duration: var(--browse-leading);
}
.browse-switch[data-mode='task'] .browse-lens-left {
  transform: translate3d(var(--browse-travel), 0, 0);
}
/* Cancel the outer position so the opposite edge can follow independently, even on reversal. */
.browse-switch[data-mode='task'] .browse-lens-counter {
  transform: translate3d(calc(-1 * var(--browse-travel)), 0, 0);
}
.browse-switch[data-mode='task'] .browse-lens-right {
  transform: translate3d(0, 0, 0);
}
.browse-switch[data-motion='true'] :is(.browse-lens-left, .browse-lens-counter) {
  transition: transform var(--browse-left-duration) var(--browse-out);
}
.browse-switch[data-motion='true'] .browse-lens-right {
  transition: transform var(--browse-right-duration) var(--browse-out);
}
.browse-lens-surface {
  position: relative;
  box-sizing: border-box;
  display: block;
  width: 100%;
  height: 100%;
  background:
    linear-gradient(180deg, #ffffff99 0%, #ffffff00 45%),
    linear-gradient(156deg, #d5f3db 13%, #a5d9b9 68%, #91cbb0 100%);
  box-shadow:
    inset 0 1px 1px #fbfffc,
    inset 0 -2px 4px #4f997454;
}
.browse-liquid-glint {
  position: absolute;
  inset: 1px 0 auto;
  height: 57%;
  background:
    radial-gradient(ellipse at 26% 0, #fffdf5, transparent 34%),
    radial-gradient(ellipse at 76% 0, #fffdf5, transparent 34%);
}
.browse-switch button {
  position: relative;
  z-index: 1;
  border: 0;
  border-radius: 9px;
  background: transparent;
  padding: 8px 15px;
  min-height: 35px;
  color: #4f675e;
  white-space: nowrap;
  font: 570 14px/1.3 var(--classroom-typeset, 'Microsoft YaHei UI', sans-serif);
  cursor: pointer;
}
@media (hover: hover) and (pointer: fine) {
  .browse-switch button:hover {
    color: #194c37;
  }
}
.browse-switch button.active {
  color: #164030;
}
.browse-switch button:focus-visible {
  outline: 2px solid #367654;
  outline-offset: -2px;
}
@media (prefers-reduced-motion: reduce) {
  .browse-switch[data-motion='true']
    :is(.browse-lens-left, .browse-lens-counter, .browse-lens-right) {
    transition: none;
  }
}
.browse-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(250px, 1fr));
  gap: 12px;
}
.browse-card {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  text-align: left;
  padding: 15px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: var(--surface);
  color: var(--ink);
  cursor: pointer;
}
.browse-card:hover,
.browse-rows button:hover {
  border-color: var(--brand);
}
.browse-card:focus-visible,
.browse-rows button:focus-visible,
.browse-path button:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}
.browse-icon {
  width: 38px;
  height: 38px;
  border-radius: 9px;
  display: grid;
  place-items: center;
  flex: none;
  background: var(--brand-soft);
  color: var(--brand);
}
.browse-card-text {
  flex: 1;
  min-width: 0;
  display: grid;
  gap: 6px;
}
.browse-card-text strong,
.browse-rows strong {
  overflow-wrap: anywhere;
}
.browse-card-text small,
.browse-rows small,
.browse-empty {
  color: var(--muted);
  font-size: 12px;
}
.browse-path {
  display: flex;
  align-items: center;
  gap: 9px;
  margin-bottom: 12px;
  font-size: 13px;
  color: var(--muted);
}
.browse-path strong {
  color: var(--ink);
}
.browse-path button {
  display: flex;
  align-items: center;
  gap: 5px;
  border: 0;
  padding: 0;
  background: none;
  color: var(--brand);
  cursor: pointer;
}
.browse-rows {
  display: grid;
  gap: 8px;
  margin-top: 12px;
}
.browse-rows button {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 15px;
  padding: 13px 15px;
  text-align: left;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--surface);
  color: var(--ink);
  cursor: pointer;
}
.browse-rows button > span:first-child {
  display: grid;
  gap: 5px;
}
.browse-rows button > span:last-child {
  display: flex;
  align-items: center;
  gap: 7px;
  color: var(--muted);
  font-size: 12px;
  white-space: nowrap;
}
.browse-empty {
  padding: 18px 0;
}
.record-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  margin-bottom: 24px;
}
.record-toolbar h2 {
  font-size: 21px;
  margin-bottom: 8px;
}
.record-toolbar p,
.el-table p {
  font-size: 12px;
  line-height: 1.8;
  margin-top: 5px;
}
.record-filters {
  display: flex;
  gap: 12px;
  margin-bottom: 22px;
}
.record-filters > .el-select,
.record-filters > .el-input {
  max-width: 210px;
}
.record-filters :deep(.el-date-editor) {
  width: 175px;
}
.record-mark {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #ac792c;
}
.record-note {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.record-student {
  margin-bottom: 20px;
  color: var(--muted);
}
.record-student + .el-checkbox {
  margin-bottom: 12px;
}
.assessment-answer-review {
  --answer-paper: var(--surface);
  --answer-paper-border: var(--border-light);
  --answer-ink: var(--ink);
  --answer-muted: var(--muted);
  --answer-line: var(--border-light);
  --answer-accent: var(--brand);
  --answer-accent-soft: var(--brand-soft);
  --answer-hover: var(--surface-subtle);
  --answer-review-soft: var(--surface-subtle);
  --answer-font-size: 15px;
  display: grid;
  gap: 16px;
}
.record-review-summary {
  padding: 16px;
  border-radius: 8px;
  background: var(--surface-subtle);
  font-size: 14px;
  color: var(--muted);
}
</style>
