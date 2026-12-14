<script setup lang="ts">
import MasteryMap from "./MasteryMap.vue";
import TeachingReport from '../components/TeachingReport.vue';
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import {
  ArrowRight,
  ChevronRight,
  ClipboardCheck,
  ClipboardList,
  Lightbulb,
  RefreshCw,
  Target,
} from 'lucide-vue-next';
import { request } from '../api';
import {
  optionChart,
  fieldnotesChartPalette,
  knowledgeChart,
  questionChart,
  scoreBandLabels,
  scoreChart,
  mostSelectedWrongOption,
  type AnalysisStudent,
  type AssessmentAnalysisReport,
} from '../assessment/analysisCharts';
import { summarizeTopics, topicAttempts, type AnalysisTopic } from '../assessment/analysisReview';
import { assessmentTime, questionTypeLabel, type Publication } from '../assessment/managementTypes';
import AssessmentBarChart from './AssessmentBarChart.vue';
import AssessmentGradeOverview from './AssessmentGradeOverview.vue';
import { defaultGradeThresholds, summarizeGrades } from '../assessment/gradeThresholds';
import AssessmentClassComparison from './AssessmentClassComparison.vue';
import AssessmentFollowupDialog from './AssessmentFollowupDialog.vue';
import AssessmentStudentFollowup from './AssessmentStudentFollowup.vue';

const props = defineProps<{ publicationId?: string }>();
const emit = defineEmits<{ view: [attemptId: string, name: string, title: string]; back: [] }>();
const publications = ref<Publication[]>([]);
const classId = ref('');
const taskId = ref('');
const listPending = ref(true);
const reportPending = ref(false);
const listError = ref('');
const reportError = ref('');
const refreshKey = ref(0);
const report = ref<AssessmentAnalysisReport>();
const practiceBasis = ref<'first' | 'latest'>('first');
const scoreBand = ref<number | null>(null);
const topicKey = ref('');
const questionNumber = ref(1);
const submissionFilter = ref<'all' | 'submitted' | 'missing'>('all');
const studentHeading = ref<HTMLElement>();
const page = ref(1);
const studentOrder = ref<'number' | 'ascending' | 'descending'>('number');
const pageSize = 8;
const correctionOpen = ref(false);
const crossClass = ref(false);
const followupStudent = ref<AnalysisStudent>();
const followupOpen = ref(false);
const analysisSheetOpen = ref(false);
const analysisSheet = ref<'score' | 'question'>('question');
let lastReportKey = '';

const classChoices = computed(() => {
  const names = new Map<string, string>();
  for (const task of publications.value) {
    if (task.class_id) names.set(task.class_id, task.class_name);
  }
  return Array.from(names, ([id, name]) => ({ id, name }));
});
const taskChoices = computed(() =>
  publications.value.filter((task) => task.class_id === classId.value),
);
const currentTask = computed(() => taskChoices.value.find((task) => task.id === taskId.value));
const requestedBasis = computed(() =>
  currentTask.value?.mode === 'exam' ? 'latest' : practiceBasis.value,
);
function chooseTask(id?: string) {
  const task = publications.value.find((candidate) => candidate.id === id) ?? publications.value[0];
  classId.value = task?.class_id ?? '';
  taskId.value = task?.id ?? '';
}
function chooseClass() {
  taskId.value = taskChoices.value[0]?.id ?? '';
}
async function loadPublications(preferred?: string) {
  listPending.value = true;
  listError.value = '';
  try {
    publications.value = await request<Publication[]>('/assessment/publications');
    chooseTask(preferred || props.publicationId);
  } catch (error) {
    listError.value = error instanceof Error ? error.message : '无法获取测评任务';
  } finally {
    listPending.value = false;
  }
}
onMounted(() => loadPublications());
watch(
  () => props.publicationId,
  (id) => {
    if (id) crossClass.value = false;
    chooseTask(id);
  },
);
watch(
  [taskId, requestedBasis, refreshKey, crossClass],
  async ([id, basis, , cross], [previousId], onCleanup) => {
    let current = true;
    onCleanup(() => {
      current = false;
    });
    if (id !== previousId) {
      scoreBand.value = null;
      topicKey.value = '';
      submissionFilter.value = 'all';
      page.value = 1;
      followupOpen.value = false;
      followupStudent.value = undefined;
    }
    report.value = undefined;
    reportError.value = '';
    reportPending.value = !!id && !cross;
    if (!id || cross) return;
    try {
      const result = await request<AssessmentAnalysisReport>(
        `/assessment/publications/${id}/analysis?attemptBasis=${basis}`,
      );
      if (!current) return;
      const reportKey = `${id}:${basis}`;
      if (lastReportKey !== reportKey) {
        lastReportKey = reportKey;
        topicKey.value = '';
        const topQuestion = result.questionCounts.reduce(
          (leading, entry, index, counts) =>
            entry.wrong > counts[leading].wrong ? index : leading,
          0,
        );
        questionNumber.value = topQuestion + 1;
        topicKey.value =
          summarizeTopics(result.questions, result.questionCounts).find((topic) =>
            topic.questionIndexes.includes(topQuestion),
          )?.key ?? '';
      }
      report.value = result;
    } catch (error) {
      if (current) reportError.value = error instanceof Error ? error.message : '无法读取分析数据';
    } finally {
      if (current) reportPending.value = false;
    }
  },
);

const classTotal = computed(() => report.value?.students.length ?? 0);
const missingCount = computed(() => classTotal.value - (report.value?.submitted ?? 0));
const coverage = computed(() =>
  classTotal.value ? Math.round(((report.value?.submitted ?? 0) * 100) / classTotal.value) : 0,
);
const scopes = computed(() => report.value?.scoreBands.map((band) => band.count) ?? []);
const gradedCount = computed(() => scopes.value.reduce((total, count) => total + count, 0));
const gradeThresholds = computed(() => report.value?.gradeThresholds ?? defaultGradeThresholds);
const gradeSummary = computed(() =>
  summarizeGrades(
    report.value?.students.map(({ score }) => score) ?? [],
    report.value?.maximumScore ?? 0,
    gradeThresholds.value,
  ),
);
const passCount = computed(() => gradeSummary.value.total - gradeSummary.value.counts.below);
const passRate = computed(() =>
  gradedCount.value ? ((passCount.value / gradedCount.value) * 100).toFixed(1) : '—',
);
const currentBand = computed(() =>
  scoreBand.value === null ? undefined : report.value?.scoreBands[scoreBand.value],
);
const segmentCount = computed(() => currentBand.value?.count ?? gradedCount.value);
const scoreOptions = computed(() =>
  scoreChart(scopes.value, scoreBand.value, fieldnotesChartPalette),
);
const scoreDescription = computed(() =>
  scopes.value.map((count, index) => `${scoreBandLabels[index]}：${count} 人`).join('，'),
);
const questionCounts = computed(
  () => currentBand.value?.questions ?? report.value?.questionCounts ?? [],
);
const topics = computed(() =>
  summarizeTopics(report.value?.questions ?? [], report.value?.questionCounts ?? []),
);
const selectedTopic = computed(() => topics.value.find((topic) => topic.key === topicKey.value));
const shownTopics = computed(() => {
  const visible = topics.value.slice(0, 4);
  const selected = selectedTopic.value;
  return selected && !visible.includes(selected) ? [...visible.slice(0, 3), selected] : visible;
});
const knowledgeOptions = computed(() => knowledgeChart(shownTopics.value));
const topicCorrectRate = (topic: AnalysisTopic) =>
  topicAttempts(topic) ? `${Math.round((topic.correct / topicAttempts(topic)) * 100)}%` : '—';
const topicSummary = (topic: AnalysisTopic) =>
  `答对 ${topic.correct} · 答错 ${topic.wrong} · 未答 ${topic.unanswered} 题次`;
const knowledgeDescription = computed(() =>
  shownTopics.value.map((topic) => `${topic.label}：${topicSummary(topic)}`).join('；'),
);
const topicQuestionNumbers = computed(() =>
  selectedTopic.value?.questionIndexes.map((index) => index + 1),
);
const rankedQuestions = computed(() =>
  questionCounts.value
    .map((counts, index) => ({ ...counts, number: index + 1 }))
    .filter(
      (question) =>
        !topicQuestionNumbers.value || topicQuestionNumbers.value.includes(question.number),
    )
    .sort((first, second) => second.wrong - first.wrong || second.unanswered - first.unanswered)
    .slice(0, 8),
);
const questionOptions = computed(() =>
  questionChart(rankedQuestions.value, segmentCount.value, questionNumber.value),
);
const questionDescription = computed(() =>
  rankedQuestions.value
    .map(
      (question) =>
        `第 ${question.number} 题：答对 ${question.correct} 人、答错 ${question.wrong} 人、未答 ${question.unanswered} 人`,
    )
    .join('。'),
);
const selectedQuestion = computed(() => report.value?.questions[questionNumber.value - 1]);
const correctionQuestions = computed(
  () =>
    report.value?.questions.map((question, index) => ({
      id: question.id,
      label: `第 ${index + 1} 题 · ${(question.prompt || '图片题').slice(0, 48)}`,
    })) ?? [],
);
const recommendedQuestions = computed(() => {
  const counts = report.value?.questionCounts ?? [];
  return counts
    .map((entry, index) => ({ ...entry, id: correctionQuestions.value[index].id }))
    .filter(
      (_, index) => !topicQuestionNumbers.value || topicQuestionNumbers.value.includes(index + 1),
    )
    .filter((entry) => entry.wrong > 0)
    .sort((first, second) => second.wrong - first.wrong)
    .slice(0, 3)
    .map((entry) => entry.id);
});
const rate = (correct: number, total: number) => `${((correct / total) * 100).toFixed(1)}%`;
const selectedCounts = computed(() => questionCounts.value[questionNumber.value - 1]);
const reviewQuestionTitle = computed(() => {
  const question = selectedQuestion.value;
  if (!question) return '';
  return question.knowledge || question.chapter || questionTypeLabel(question.type);
});
const frequentWrong = computed(() => {
  const question = selectedQuestion.value;
  const counts = selectedCounts.value;
  if (!question || !counts || !['single', 'judgment'].includes(question.type)) return '';
  const index = mostSelectedWrongOption(question, counts);
  if (index < 0) return '';
  return `${counts.optionCounts[index]} 人选择了「${question.options[index].text || `图片选项 ${index + 1}`}」。`;
});
const detailOptions = computed(() =>
  selectedQuestion.value && selectedCounts.value
    ? optionChart(selectedQuestion.value, selectedCounts.value)
    : undefined,
);
const optionsDescription = computed(() => {
  const question = selectedQuestion.value;
  const counts = selectedCounts.value;
  if (!question || !counts) return '';
  return !['single', 'judgment'].includes(question.type)
    ? `答对 ${counts.correct} 人、${question.type === 'diagram' ? '未全对' : '答错'} ${counts.wrong} 人、未答 ${counts.unanswered} 人`
    : question.options
        .map(
          (option, index) =>
            `选项 ${index + 1}${option.id === question.correctOptionId ? '（正确）' : ''}：${counts.optionCounts[index]} 人`,
        )
        .join('，');
});
const advice = computed(() => {
  const question = selectedQuestion.value;
  const counts = selectedCounts.value;
  if (!segmentCount.value || !question || !counts) return '';
  if (counts.wrong === 0 && counts.unanswered === 0) return '当前统计范围内，这道题全部答对。';
  if (counts.unanswered > counts.wrong) {
    return `${counts.unanswered} 人未答。讲评前可先了解是否来不及作答。`;
  }
  if (question.type === 'ordering') {
    return `${counts.wrong} 人排序有误。可以先演示完整流程，再让学生说明步骤之间的先后关系。`;
  }
  if (question.type === 'python') {
    return `${counts.wrong} 人未得满分。讲评时可以逐空说明变量、表达式和缩进的作用。`;
  }
  if (question.type === 'diagram') {
    return `${counts.wrong} 人未答全对。讲评时可逐个回看空位，说明词条和图中环节的对应关系。`;
  }
  const topIncorrect = mostSelectedWrongOption(question, counts);
  if (topIncorrect < 0) return `${counts.wrong} 人答错。可以结合题干回顾解题思路。`;
  const label = question.options[topIncorrect].text || `选项 ${topIncorrect + 1}`;
  return `${counts.optionCounts[topIncorrect]} 人选择了「${label}」。讲评时可对照正确选项解释两者的区别。`;
});

const statusLabels = {
  submitted: '已交卷',
  grading_pending: '待批改',
  in_progress: '作答中',
  not_started: '未开始',
  closed: '结束未交卷',
};
const filteredStudents = computed(() => {
  const students = (report.value?.students ?? []).filter(
    (student) =>
      (scoreBand.value === null || student.scoreBand === scoreBand.value) &&
      (submissionFilter.value === 'all' ||
        (submissionFilter.value === 'submitted'
          ? ['submitted', 'grading_pending'].includes(student.status)
          : !['submitted', 'grading_pending'].includes(student.status))),
  );
  if (studentOrder.value === 'number') {
    return students.sort((first, second) =>
      first.studentNo.localeCompare(second.studentNo, 'zh-CN', { numeric: true }),
    );
  }
  const direction = studentOrder.value === 'ascending' ? 1 : -1;
  return students.sort((first, second) => {
    if (first.score === null) return second.score === null ? 0 : 1;
    if (second.score === null) return -1;
    return direction * (first.score - second.score);
  });
});
const pageStudents = computed(() =>
  filteredStudents.value.slice((page.value - 1) * pageSize, page.value * pageSize),
);
watch([scoreBand, studentOrder, submissionFilter], () => {
  page.value = 1;
});
watch(submissionFilter, (filter) => {
  if (filter === 'missing') scoreBand.value = null;
});
watch(scoreBand, (band) => {
  if (band !== null && submissionFilter.value === 'missing') submissionFilter.value = 'all';
});
watch(topicKey, () => {
  const visible = rankedQuestions.value;
  if (
    topicKey.value &&
    !topicQuestionNumbers.value?.includes(questionNumber.value) &&
    visible.length
  )
    questionNumber.value = visible[0].number;
});
watch(rankedQuestions, (visible) => {
  if (
    !analysisSheetOpen.value &&
    visible.length &&
    !visible.some((item) => item.number === questionNumber.value)
  )
    questionNumber.value = visible[0].number;
});
function selectBand(index: number) {
  if (scopes.value[index] === undefined) return;
  if (submissionFilter.value === 'missing') submissionFilter.value = 'all';
  scoreBand.value = scoreBand.value === index ? null : index;
}
async function focusSection(heading?: HTMLElement) {
  await nextTick();
  heading?.focus({ preventScroll: true });
  heading?.scrollIntoView({
    block: 'start',
    behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth',
  });
}
function chooseTopic(key: string) {
  topicKey.value = key;
  scoreBand.value = null;
  if (rankedQuestions.value[0]) {
    questionNumber.value = rankedQuestions.value[0].number;
  }
}
function selectChartTopic(index: number) {
  const topic = shownTopics.value[index];
  if (topic && topic.key !== topicKey.value) chooseTopic(topic.key);
}
function viewMissing() {
  submissionFilter.value = 'missing';
  void focusSection(studentHeading.value);
}
function selectQuestion(index: number) {
  if (rankedQuestions.value[index]) questionNumber.value = rankedQuestions.value[index].number;
}
function viewStudent(student: AnalysisStudent) {
  if (student.attemptId && report.value)
    emit('view', student.attemptId, student.name, report.value.title);
}
function openClassAnalysis(publicationId: string) {
  chooseTask(publicationId);
  crossClass.value = false;
}
function openStudentFollowup(student: AnalysisStudent) {
  followupStudent.value = student;
  followupOpen.value = true;
}
function openAnalysisSheet(type: 'score' | 'question') {
  analysisSheet.value = type;
  analysisSheetOpen.value = true;
}
</script>

<template>
  <section
    class="analysis-page"
    aria-labelledby="assessment-analysis-title"
    v-loading="listPending"
  >
    <nav class="analysis-path" aria-label="当前位置">
      <RouterLink :to="{ path: '/assessment', query: { ...$route.query, tab: undefined } }"
        >题库与测评</RouterLink
      >
      <ChevronRight :size="13" aria-hidden="true" />
      <button type="button" class="analysis-link" @click="emit('back')">答题记录</button>
      <ChevronRight :size="13" aria-hidden="true" />
      <strong aria-current="page">学情分析</strong>
      <button
        type="button"
        class="analysis-link analysis-refresh"
        :disabled="!taskId || reportPending"
        @click="refreshKey++"
      >
        <RefreshCw :size="14" aria-hidden="true" />刷新数据
      </button>
    </nav>
    <header class="analysis-header">
      <div>
        <h1 id="assessment-analysis-title">学情分析</h1>
        <p>看清学生答错在哪里，再决定讲什么、练什么。</p>
      </div>
      <div
        v-if="publications.length"
        class="analysis-view-switch"
        role="group"
        aria-label="学情分析视图"
      >
        <button type="button" :aria-pressed="!crossClass" @click="crossClass = false">
          本班讲评
        </button>
        <button type="button" :aria-pressed="crossClass" @click="crossClass = true">
          跨班对比
        </button>
      </div>
    </header>

    <div v-if="listError" class="analysis-state" role="alert">
      {{ listError }}
      <button type="button" class="analysis-link" @click="loadPublications()">重试</button>
    </div>
    <template v-else-if="publications.length">
      <div class="analysis-context" aria-label="测评范围">
        <div class="analysis-context-task">
          <span class="analysis-context-icon"><ClipboardList :size="18" aria-hidden="true" /></span>
          <div>
            <label class="analysis-task-label">
              <span class="analysis-visually-hidden">测评任务</span>
              <select v-model="taskId" aria-label="学情分析任务">
                <option v-for="task in taskChoices" :key="task.id" :value="task.id">
                  {{ task.title }} · {{ assessmentTime(task.opens_at) }}
                </option>
              </select>
            </label>
            <small v-if="currentTask">
              {{ currentTask.mode === 'exam' ? '考试' : '练习' }} ·
              {{ currentTask.question_count }} 道题 · 满分 {{ currentTask.maximum_score }}
            </small>
          </div>
        </div>
        <label class="analysis-context-field">
          {{ crossClass ? '参考班级' : '班级' }}
          <select v-model="classId" aria-label="学情分析班级" @change="chooseClass">
            <option v-for="entry in classChoices" :key="entry.id" :value="entry.id">
              {{ entry.name }}
            </option>
          </select>
        </label>
        <label v-if="currentTask?.mode === 'practice'" class="analysis-context-field">
          统计口径
          <select v-model="practiceBasis" aria-label="练习分析统计口径">
            <option value="first">首次交卷</option>
            <option value="latest">最近一次交卷</option>
          </select>
        </label>
        <span v-else-if="currentTask" class="analysis-scope-badge">最近一次交卷</span>
      </div>

      <AssessmentClassComparison
        v-if="crossClass"
        :publication-id="taskId"
        :attempt-basis="requestedBasis"
        :refresh-key="refreshKey"
        @open="openClassAnalysis"
      />
      <div v-else-if="reportError" class="analysis-state" role="alert">
        {{ reportError }}
        <button type="button" class="analysis-link" @click="refreshKey++">重试</button>
      </div>
      <div v-else-if="reportPending" class="analysis-state" role="status">正在汇总答卷…</div>
      <template v-else-if="report">
        <TeachingReport v-if="currentTask" kind="assessment" :source-id="currentTask.id" :basis="report.attemptBasis" />
        <dl class="analysis-metrics" aria-label="本次测评概况">
          <div class="analysis-metric">
            <dt>交卷进度</dt>
            <dd :title="`交卷率 ${coverage}%`">
              <strong>{{ report.submitted }}</strong
              ><span>/ {{ classTotal }} 人</span>
            </dd>
            <button
              v-if="missingCount"
              type="button"
              class="analysis-link analysis-missing-link"
              @click="viewMissing"
            >
              查看 {{ missingCount }} 人未交卷名单 <ArrowRight :size="13" aria-hidden="true" />
            </button>
            <small v-else>{{ classTotal ? '全班已交卷' : '暂无分配学生' }}</small>
          </div>
          <div class="analysis-metric">
            <dt>平均分</dt>
            <dd>
              <strong>{{ report.averageScore?.toFixed(1) ?? '—' }}</strong
              ><span v-if="gradedCount">分</span>
            </dd>
            <small>{{
              report.attemptBasis === 'first' ? '每人取首次交卷' : '每人取最近一次交卷'
            }}</small>
          </div>
          <div class="analysis-metric">
            <dt>及格率（≥ {{ gradeThresholds.pass }}%）</dt>
            <dd>
              <strong>{{ passRate }}</strong
              ><span v-if="gradedCount">%</span>
            </dd>
            <small>{{ passCount }} / {{ gradedCount }} 人已判分</small>
          </div>
        </dl>
        <MasteryMap v-if="gradedCount" :key="taskId+report.attemptBasis" :report="report" @review="chooseTopic"/>
        <AssessmentGradeOverview :thresholds="gradeThresholds" :summary="gradeSummary" />

        <div v-if="!report.submitted" class="analysis-state" role="status">
          还没有已交卷的答卷。交卷后会生成成绩和讲评图表。
        </div>
        <div v-else class="analysis-review-grid">
          <div class="analysis-lift-shell">
            <section
              class="analysis-panel analysis-lifted analysis-score-panel"
              aria-labelledby="analysis-score-heading"
            >
              <header class="analysis-panel-header">
                <div>
                  <h2 id="analysis-score-heading">成绩分布</h2>
                  <p>以满分为基准，查看每个分数段的人数。</p>
                </div>
                <span class="analysis-scope-badge">{{ gradedCount }} 人已判分</span>
              </header>
              <template v-if="gradedCount">
                <AssessmentBarChart
                  class="analysis-score-chart"
                  :option="scoreOptions"
                  :description="scoreDescription"
                  @select="selectBand"
                />
                <footer class="analysis-chart-footer">
                  <label class="analysis-context-field">
                    分数段
                    <select v-model="scoreBand" aria-label="概览分数段">
                      <option :value="null">全部分数</option>
                      <option v-for="(label, index) in scoreBandLabels" :key="label" :value="index">
                        {{ label }}
                      </option>
                    </select>
                  </label>
                  <button type="button" class="analysis-link" @click="focusSection(studentHeading)">
                    查看学生明细 <ArrowRight :size="14" aria-hidden="true" />
                  </button>
                </footer>
              </template>
              <p v-else class="analysis-chart-empty">已有答卷，但尚未生成可统计的成绩。</p>
            </section>
          </div>
          <div class="analysis-lift-shell">
            <section
              class="analysis-panel analysis-lifted analysis-knowledge"
              aria-labelledby="analysis-knowledge-heading"
            >
              <header class="analysis-panel-header">
                <div>
                  <h2 id="analysis-knowledge-heading">知识点作答</h2>
                  <p>优先显示易错知识点。点击可联动下方讲评。</p>
                </div>
                <ul class="analysis-legend" aria-label="图例">
                  <li>答对</li>
                  <li>答错</li>
                  <li>未答</li>
                </ul>
              </header>
              <div v-if="shownTopics.length" class="analysis-plot">
                <div class="analysis-plot-labels" role="group" aria-label="查看知识点">
                  <button
                    v-for="topic in shownTopics"
                    :key="topic.key"
                    type="button"
                    :aria-pressed="topic.key === topicKey"
                    :title="topic.chapter ? `${topic.label} · ${topic.chapter}` : topic.label"
                    @click="chooseTopic(topic.key)"
                  >
                    {{ topic.label }}
                  </button>
                </div>
                <AssessmentBarChart
                  class="analysis-knowledge-chart"
                  :style="{
                    '--assessment-chart-height': `${Math.max(155, shownTopics.length * 30 + 25)}px`,
                  }"
                  :option="knowledgeOptions"
                  :description="knowledgeDescription"
                  @select="selectChartTopic"
                />
                <div class="analysis-plot-values" aria-label="各知识点正确率">
                  <span v-for="topic in shownTopics" :key="topic.key">{{
                    topicCorrectRate(topic)
                  }}</span>
                </div>
              </div>
              <p v-else class="analysis-chart-empty">当前任务没有可统计的知识点数据。</p>
              <footer class="analysis-plot-foot">
                <small>按题次统计：同一学生可计入多道题。</small>
                <button type="button" class="analysis-link" @click="openAnalysisSheet('score')">
                  放大成绩分布 <ArrowRight :size="14" aria-hidden="true" />
                </button>
              </footer>
              <div v-if="topics.length > shownTopics.length" class="analysis-extra-topics">
                <label
                  >其他知识点
                  <select
                    :value="topicKey"
                    aria-label="筛选知识点"
                    @change="chooseTopic(($event.target as HTMLSelectElement).value)"
                  >
                    <option value="">全部题目</option>
                    <option v-for="topic in topics" :key="topic.key" :value="topic.key">
                      {{ topic.label }}{{ topic.chapter ? ` · ${topic.chapter}` : '' }}
                    </option>
                  </select>
                </label>
              </div>
            </section>
          </div>
          <div class="analysis-lift-shell">
            <section
              class="analysis-panel analysis-lifted analysis-question-panel"
              aria-labelledby="analysis-question-heading"
            >
              <header class="analysis-panel-header">
                <div>
                  <h2 id="analysis-question-heading">逐题作答</h2>
                  <p>按答错人数排序，最多展示 8 道。选中题目可查看讲评。</p>
                </div>
                <span v-if="scoreBand !== null" class="analysis-scope-badge">{{
                  scoreBandLabels[scoreBand]
                }}</span>
              </header>
              <template v-if="segmentCount && rankedQuestions.length">
                <AssessmentBarChart
                  :style="{
                    '--assessment-chart-height': `${Math.max(160, rankedQuestions.length * 24 + 58)}px`,
                  }"
                  :option="questionOptions"
                  :description="questionDescription"
                  @select="selectQuestion"
                />
                <footer class="analysis-chart-footer">
                  <label class="analysis-context-field">
                    讲评题目
                    <select v-model="questionNumber" aria-label="概览讲评题目">
                      <option
                        v-for="item in rankedQuestions"
                        :key="item.number"
                        :value="item.number"
                      >
                        第 {{ item.number }} 题
                      </option>
                    </select>
                  </label>
                  <button
                    v-if="selectedTopic"
                    type="button"
                    class="analysis-link"
                    @click="topicKey = ''"
                  >
                    查看全部题目
                  </button>
                </footer>
              </template>
              <p v-else class="analysis-chart-empty">当前范围没有可统计的作答。</p>
            </section>
          </div>
          <div class="analysis-lift-shell">
            <section
              class="analysis-panel analysis-lifted analysis-lecture"
              aria-labelledby="analysis-lecture-heading"
            >
              <header class="analysis-panel-header">
                <div>
                  <h2 id="analysis-lecture-heading">讲评重点</h2>
                  <p v-if="selectedQuestion" class="analysis-lecture-kicker">
                    第 {{ questionNumber }} 题 · {{ reviewQuestionTitle }}
                  </p>
                </div>
                <span class="analysis-lecture-icon"><Target :size="17" aria-hidden="true" /></span>
              </header>
              <template v-if="selectedQuestion && selectedCounts">
                <div class="analysis-question-copy">
                  <p>{{ selectedQuestion.prompt || '本题包含图片，点击「查看原题」查看。' }}</p>
                  <div v-if="segmentCount" class="analysis-evidence">
                    <span>{{ selectedCounts.correct }} 人答对</span>
                    <strong>{{ selectedCounts.wrong }} 人答错</strong>
                    <span>{{ selectedCounts.unanswered }} 人未答</span>
                    <span v-if="scoreBand !== null">· {{ scoreBandLabels[scoreBand] }} 分段</span>
                  </div>
                </div>
                <div class="analysis-distractor">
                  <strong>{{ frequentWrong ? '常见错选' : '讲评提示' }}</strong>
                  <p>{{ frequentWrong || advice || '该分数段没有作答可统计。' }}</p>
                </div>
                <footer class="analysis-lecture-actions">
                  <button
                    type="button"
                    class="analysis-button"
                    @click="openAnalysisSheet('question')"
                  >
                    查看原题
                  </button>
                  <button
                    v-if="currentTask"
                    type="button"
                    class="analysis-button analysis-primary"
                    @click="correctionOpen = true"
                  >
                    生成订正练习 <ArrowRight :size="14" aria-hidden="true" />
                  </button>
                </footer>
              </template>
              <p v-else class="analysis-muted">当前试卷没有可讲评的题目。</p>
            </section>
          </div>
        </div>

        <section
          v-if="report.comparison"
          class="analysis-panel analysis-comparison"
          aria-label="订正前后对比"
        >
          <header class="analysis-panel-header">
            <div>
              <h2>订正前后对比</h2>
              <p v-if="currentTask?.source_title">原任务 · {{ currentTask.source_title }}</p>
            </div>
            <span class="analysis-scope-badge"
              >{{ report.comparison.students }} 人两次均已交卷</span
            >
          </header>
          <div v-if="report.comparison.students" class="analysis-table-overflow">
            <table class="analysis-students">
              <thead>
                <tr>
                  <th scope="col">题目</th>
                  <th scope="col">原作答正确率</th>
                  <th scope="col">订正后正确率</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(question, index) in report.questions" :key="question.id">
                  <th scope="row">
                    <span class="analysis-compare-question"
                      >第 {{ index + 1 }} 题 · {{ question.prompt || '图片题' }}</span
                    >
                  </th>
                  <td>
                    {{ rate(report.comparison.beforeCorrect[index], report.comparison.students) }}
                  </td>
                  <td>
                    {{ rate(report.comparison.afterCorrect[index], report.comparison.students) }}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else class="analysis-muted">两次任务均交卷的学生才纳入比较。</p>
          <p class="analysis-muted">订正前取订正发布前最近一次原任务答卷；订正后按当前统计口径。</p>
        </section>

        <section
          class="analysis-panel analysis-student-panel"
          aria-labelledby="analysis-student-heading"
        >
          <header class="analysis-panel-header">
            <div>
              <h2 id="analysis-student-heading" ref="studentHeading" tabindex="-1">学生明细</h2>
              <p aria-live="polite">
                {{
                  submissionFilter === 'missing'
                    ? '未交卷名单'
                    : scoreBand === null
                      ? '班级名单'
                      : scoreBandLabels[scoreBand] + ' 分段'
                }}
                · {{ filteredStudents.length }} 人<span
                  v-if="submissionFilter === 'all' && scoreBand === null"
                >
                  · 点击「个人跟进」查看相关任务。</span
                >
              </p>
            </div>
            <div class="analysis-table-controls">
              <select v-model="studentOrder" aria-label="学生成绩排序">
                <option value="number">按答题编号</option>
                <option value="ascending">成绩从低到高</option>
                <option value="descending">成绩从高到低</option>
              </select>
              <div class="analysis-table-filters" role="group" aria-label="筛选交卷状态">
                <button
                  type="button"
                  :aria-pressed="submissionFilter === 'all'"
                  @click="submissionFilter = 'all'"
                >
                  全部学生
                </button>
                <button
                  type="button"
                  :aria-pressed="submissionFilter === 'submitted'"
                  @click="submissionFilter = 'submitted'"
                >
                  已交卷
                </button>
                <button
                  type="button"
                  :aria-pressed="submissionFilter === 'missing'"
                  @click="submissionFilter = 'missing'"
                >
                  未交卷 {{ missingCount }}
                </button>
              </div>
              <button
                v-if="scoreBand !== null"
                type="button"
                class="analysis-link"
                @click="scoreBand = null"
              >
                清除分数段
              </button>
            </div>
          </header>
          <div class="analysis-table-overflow">
            <table class="analysis-students">
              <thead>
                <tr>
                  <th scope="col">学生</th>
                  <th scope="col">得分</th>
                  <th scope="col">答对</th>
                  <th scope="col">答错</th>
                  <th scope="col">未答</th>
                  <th scope="col">交卷状态</th>
                  <th scope="col">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="student in pageStudents" :key="student.studentId">
                  <th scope="row">
                    <span class="analysis-student-name">
                      <button
                        v-if="student.attemptId"
                        type="button"
                        class="analysis-link"
                        :aria-label="`查看${student.name}的答卷`"
                        @click="viewStudent(student)"
                      >
                        {{ student.name }}
                      </button>
                      <span v-else>{{ student.name }}</span>
                      <small>{{ student.studentNo }}</small>
                    </span>
                  </th>
                  <td>{{ student.score ?? '—' }}</td>
                  <td>{{ student.score == null ? '—' : student.correct }}</td>
                  <td>{{ student.score == null ? '—' : student.wrong }}</td>
                  <td>{{ student.score == null ? '—' : student.unanswered }}</td>
                  <td>
                    <span class="analysis-status" :class="`status-${student.status}`">{{
                      statusLabels[student.status]
                    }}</span>
                  </td>
                  <td>
                    <button
                      type="button"
                      class="analysis-link"
                      :aria-label="`查看${student.name}的个人跟进`"
                      @click="openStudentFollowup(student)"
                    >
                      个人跟进 <ChevronRight :size="14" aria-hidden="true" />
                    </button>
                  </td>
                </tr>
                <tr v-if="!pageStudents.length">
                  <td colspan="7" class="analysis-table-empty">没有符合条件的学生。</td>
                </tr>
              </tbody>
            </table>
          </div>
          <el-pagination
            v-if="filteredStudents.length > pageSize"
            v-model:current-page="page"
            layout="prev, pager, next"
            :page-size="pageSize"
            :total="filteredStudents.length"
            small
            class="analysis-pagination"
          />
        </section>
      </template>
    </template>
    <p v-else-if="!listPending" class="analysis-state">
      <ClipboardCheck
        :size="22"
        aria-hidden="true"
      />还没有测评任务。发布练习或考试后可在这里查看分析。
    </p>
  </section>

  <el-dialog
    v-model="analysisSheetOpen"
    append-to-body
    destroy-on-close
    class="analysis-paper-dialog"
    width="min(760px, 92vw)"
    :title="analysisSheet === 'score' ? '成绩分布' : '原题与逐题作答'"
  >
    <section v-if="report && analysisSheet === 'score'" class="analysis-sheet">
      <p>按得分占试卷满分的比例分段。可点击柱条筛选逐题统计与学生明细。</p>
      <AssessmentBarChart
        :option="scoreOptions"
        :description="scoreDescription"
        @select="selectBand"
      />
      <label class="analysis-sheet-filter"
        >分数段
        <select v-model="scoreBand" aria-label="筛选分数段">
          <option :value="null">全部分数</option>
          <option v-for="(label, index) in scoreBandLabels" :key="label" :value="index">
            {{ label }}
          </option>
        </select>
      </label>
      <button
        type="button"
        class="analysis-button analysis-primary"
        @click="
          analysisSheetOpen = false;
          focusSection(studentHeading);
        "
      >
        查看学生明细
      </button>
    </section>
    <section v-else-if="selectedQuestion && selectedCounts" class="analysis-sheet">
      <div class="analysis-sheet-filter">
        <label
          >选择题目
          <select v-model="questionNumber" aria-label="选择分析题目">
            <template v-for="(question, index) in report?.questions ?? []" :key="question.id">
              <option
                v-if="!topicQuestionNumbers || topicQuestionNumbers.includes(index + 1)"
                :value="index + 1"
              >
                第 {{ index + 1 }} 题 · {{ questionTypeLabel(question.type) }}
              </option>
            </template>
          </select>
        </label>
        <button v-if="selectedTopic" type="button" class="analysis-link" @click="chooseTopic('')">
          查看全部题目
        </button>
      </div>
      <h3>{{ selectedQuestion.prompt || '图片题' }}</h3>
      <el-image
        v-if="selectedQuestion.image"
        class="analysis-prompt-image"
        :src="selectedQuestion.image"
        alt="题干图片"
        :preview-src-list="[selectedQuestion.image]"
        preview-teleported
        fit="contain"
      />
      <p>
        答对 {{ selectedCounts.correct }} ·
        {{ selectedQuestion.type === 'diagram' ? '未全对' : '答错' }} {{ selectedCounts.wrong }} ·
        未答
        {{ selectedCounts.unanswered }}
        <span v-if="scoreBand !== null">· {{ scoreBandLabels[scoreBand] }} 分段</span>
      </p>
      <template v-if="segmentCount && detailOptions">
        <AssessmentBarChart :option="detailOptions" :description="optionsDescription" />
        <ol
          v-if="['single', 'judgment'].includes(selectedQuestion.type)"
          class="analysis-option-key"
          aria-label="选项与人数"
        >
          <li v-for="(option, index) in selectedQuestion.options" :key="option.id">
            <span
              >{{ option.text || '图片选项' }}
              <el-image
                v-if="option.image"
                class="analysis-option-image"
                :src="option.image"
                alt="选项图片"
                :preview-src-list="[option.image]"
                preview-teleported
                fit="contain"
              />
            </span>
            <span v-if="option.id === selectedQuestion.correctOptionId" class="analysis-scope-badge"
              >正确</span
            >
            <strong>{{ selectedCounts.optionCounts[index] }} 人</strong>
          </li>
        </ol>
        <p class="analysis-advice"><Lightbulb :size="16" aria-hidden="true" />{{ advice }}</p>
        <details v-if="rankedQuestions.length" class="analysis-sheet-details">
          <summary>查看逐题作答分布</summary>
          <AssessmentBarChart
            :option="questionOptions"
            :description="questionDescription"
            @select="selectQuestion"
          />
          <p>题号按发布顺序编号，学生答卷上的题号可能不同。</p>
        </details>
      </template>
      <p v-else>该分数段没有作答数据。</p>
    </section>
  </el-dialog>

  <AssessmentFollowupDialog
    v-if="correctionOpen && currentTask"
    v-model="correctionOpen"
    class="analysis-paper-dialog"
    :source="currentTask"
    kind="correction"
    :questions="correctionQuestions"
    :recommended-question-ids="recommendedQuestions"
    @created="loadPublications"
  />
  <AssessmentStudentFollowup
    v-if="followupStudent"
    v-model="followupOpen"
    :publication-id="taskId"
    :student-id="followupStudent.studentId"
    @view="(attemptId, name, title) => emit('view', attemptId, name, title)"
  />
</template>
<style scoped src="./AssessmentFieldnotes.css"></style>
