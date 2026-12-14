<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ArrowRight, ChevronLeft, ChevronRight, CircleHelp } from 'lucide-vue-next';
import { request } from '../api';
import { formatQuestionTime } from '../assessment/answerModel';
import {
  scoreBandLabels,
  scoreChart,
  type AssessmentChartOption,
} from '../assessment/analysisCharts';
import { assessmentTime } from '../assessment/managementTypes';
import {
  assessmentKindLabel,
  assessmentKinds,
  studentScoreOverview,
  type AssessmentKind,
  type StudentClassComparison,
  type StudentResult,
  type StudentResultsPage,
  type StudentTask,
} from '../assessment/studentAssessment';
import AssessmentBarChart from './AssessmentBarChart.vue';

const props = defineProps<{
  tasks: StudentTask[];
  now: number;
  refreshSequence: number;
  examInProgress: boolean;
}>();
const emit = defineEmits<{ open: [task: StudentTask, redo?: boolean] }>();
const kind = ref<AssessmentKind>('all');
const page = ref(1);
const resultPage = ref<StudentResultsPage>();
const loading = ref(false);
const error = ref('');
const selected = ref<StudentResult>();
const comparison = ref<StudentClassComparison>();
const comparisonLoading = ref(false);
const comparisonError = ref('');
const historyHeading = ref<HTMLElement>();
const overview = computed(() => studentScoreOverview(props.tasks, props.now));
let historyRequest = 0;
let comparisonRequest = 0;

function canSeeScore(record: StudentResult) {
  return !!(record.score_available ?? record.review_available);
}
function canCompare(record: StudentResult) {
  return canSeeScore(record);
}
function practiceWithNoScore(record: StudentResult) {
  return (
    record.mode === 'practice' &&
    !!record.practice_feedback &&
    !['score_and_explanation', 'score_only'].includes(record.practice_feedback)
  );
}
function openHistory() {
  changeKind('all');
  historyHeading.value?.focus();
}
const displayRank = computed(() => comparison.value?.rank ?? comparison.value?.practiceRank);
const namedBoard = computed(() =>
  props.tasks.find(
    (task) => task.id === selected.value?.publication_id && task.leaderboard_available,
  ),
);
function reviewLabel(record: StudentResult) {
  if (!record.review_available) return canSeeScore(record) ? '查看成绩' : '交卷凭证';
  return record.mode === 'practice' && record.practice_feedback === 'answer_only'
    ? '查看答案'
    : '查看解析';
}

async function refreshHistory() {
  const currentRequest = ++historyRequest;
  loading.value = true;
  error.value = '';
  try {
    const result = await request<StudentResultsPage>(
      `/student-assessment/history?page=${page.value}&type=${kind.value}`,
    );
    if (currentRequest !== historyRequest) return;
    resultPage.value = result;
    const current = result.records.find(
      (record) => record.id === selected.value?.id && canCompare(record),
    );
    const first = current ?? result.records.find(canCompare);
    if (first) void compare(first);
    else {
      selected.value = undefined;
      comparison.value = undefined;
      comparisonRequest++;
      comparisonLoading.value = false;
      comparisonError.value = '';
    }
  } catch (cause) {
    if (currentRequest === historyRequest)
      error.value = cause instanceof Error ? cause.message : '无法读取成绩';
  } finally {
    if (currentRequest === historyRequest) loading.value = false;
  }
}

async function compare(record: StudentResult) {
  if (!canCompare(record)) return;
  const currentRequest = ++comparisonRequest;
  selected.value = record;
  comparison.value = undefined;
  comparisonLoading.value = true;
  comparisonError.value = '';
  try {
    const result = await request<StudentClassComparison>(
      `/student-assessment/attempts/${record.id}/class-comparison`,
    );
    if (currentRequest === comparisonRequest) comparison.value = result;
  } catch (cause) {
    if (currentRequest === comparisonRequest)
      comparisonError.value = cause instanceof Error ? cause.message : '无法读取本班对比';
  } finally {
    if (currentRequest === comparisonRequest) comparisonLoading.value = false;
  }
}
watch([kind, page, () => props.refreshSequence], refreshHistory, { immediate: true });
watch(
  () =>
    resultPage.value?.records.some(
      (record) =>
        (!canSeeScore(record) &&
          record.score_available_at &&
          Date.parse(record.score_available_at) <= props.now) ||
        (!record.review_available &&
          record.review_available_at &&
          Date.parse(record.review_available_at) <= props.now),
    ),
  (available) => {
    if (available) void refreshHistory();
  },
);

function changeKind(value: AssessmentKind) {
  kind.value = value;
  page.value = 1;
}
const totalPages = computed(() =>
  resultPage.value ? Math.max(1, Math.ceil(resultPage.value.total / resultPage.value.pageSize)) : 1,
);
const scoreDistribution = computed(() => scoreChart(comparison.value?.bands ?? [], null));
const distributionText = computed(
  () =>
    comparison.value?.bands
      .map((count, index) => `${scoreBandLabels[index]}：${count} 人`)
      .join('，') ?? '',
);
const trend = computed(() => (resultPage.value?.trend ?? []).slice().reverse());
const trendChart = computed<AssessmentChartOption>(() => ({
  animation: false,
  grid: { left: 46, right: 24, top: 18, bottom: 34 },
  xAxis: {
    type: 'category',
    data: trend.value.map((point) => assessmentTime(point.submitted_at)),
    axisTick: { show: false },
    axisLine: { lineStyle: { color: '#e4e5ed' } },
    axisLabel: { color: '#555971', hideOverlap: true },
  },
  yAxis: {
    type: 'value',
    min: 0,
    max: 100,
    interval: 25,
    axisLabel: { formatter: '{value}%', color: '#555971' },
    splitLine: { lineStyle: { color: '#e4e5ed' } },
  },
  tooltip: {
    trigger: 'axis',
    confine: true,
    renderMode: 'richText',
    valueFormatter: (value) => `${value}%`,
  },
  series: [
    {
      name: '得分率',
      type: 'line',
      symbol: 'circle',
      symbolSize: 8,
      lineStyle: { color: '#26725d', width: 2 },
      itemStyle: { color: '#26725d' },
      data: trend.value.map((point) => percentage(point.total_score, point.maximum_score)),
    },
  ],
}));

function percentage(value: number | null, maximum: number) {
  return value == null || !maximum ? null : Math.round((value / maximum) * 1000) / 10;
}
function formatRankTiming(milliseconds: number) {
  const minutes = Math.floor(milliseconds / 60000);
  const seconds = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 3 }).format(
    (milliseconds % 60000) / 1000,
  );
  return `${minutes ? `${minutes} 分 ` : ''}${seconds} 秒`;
}
function correctionFor(record: StudentResult) {
  return props.tasks.find(
    (task) =>
      task.purpose === 'correction' &&
      task.source_publication_id === record.publication_id &&
      task.status !== 'closed' &&
      task.attempt_status !== 'submitted' &&
      Date.parse(task.opens_at) <= props.now &&
      Date.parse(task.closes_at) > props.now,
  );
}
function openCorrection(record: StudentResult) {
  const task = correctionFor(record);
  if (task) emit('open', task);
}
function replayTask(record: StudentResult) {
  return props.tasks.find(
    (task) =>
      task.id === record.publication_id &&
      task.latest_attempt_id === record.id &&
      task.mode === 'practice' &&
      task.status !== 'closed' &&
      Date.parse(task.closes_at) > props.now,
  );
}
function replay(record: StudentResult) {
  const task = replayTask(record);
  if (task) emit('open', task, true);
}
const averageDisplay = computed(() =>
  comparison.value?.averageScore == null
    ? '—'
    : new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 1 }).format(
        comparison.value.averageScore,
      ),
);
</script>

<template>
  <div class="student-results">
    <section class="student-list-panel score-overview" aria-labelledby="score-overview-title">
      <div class="student-section-head">
        <div>
          <h2 id="score-overview-title">答卷状态</h2>
          <p>每项任务只统计一次，历次答卷可在下方查看。</p>
        </div>
      </div>
      <ul class="score-overview-grid">
        <li>
          <h3>未交卷</h3>
          <strong>{{ overview.pending + overview.upcoming + overview.expired }} 项</strong>
          <p>
            {{ overview.pending }} 项可进入 · {{ overview.upcoming }} 项未开放 ·
            {{ overview.expired }} 项已结束
          </p>
          <router-link class="student-text-action" :to="{ path: '/student' }"
            >查看学习任务</router-link
          >
        </li>
        <li>
          <h3>已交卷 · 等待结果</h3>
          <strong>{{ overview.awaiting + overview.grading }} 项</strong>
          <p>{{ overview.grading }} 项待批改 · {{ overview.awaiting }} 项待公布</p>
        </li>
        <li>
          <h3>成绩已开放</h3>
          <strong>{{ overview.released }} 项</strong>
          <p>可以查看分数；解析以教师设置为准。</p>
          <button
            v-if="overview.released"
            type="button"
            class="student-text-action"
            @click="openHistory"
          >
            查看答题记录
          </button>
        </li>
      </ul>
      <p v-if="overview.noScore" class="score-overview-note">
        另有 {{ overview.noScore }} 项练习按教师设置不显示分数，可在答题记录查看已开放的答案或解析。
      </p>
    </section>
    <div class="results-grid">
      <div v-if="!loading && !error" class="result-card-frame">
        <section class="student-list-panel trend-panel">
          <div class="student-section-head">
            <div>
              <h2>成绩趋势</h2>
              <p v-if="trend.length">最近 {{ trend.length }} 次已公布成绩 · 按得分率</p>
            </div>
            <span aria-hidden="true" class="trend-legend"><i></i>我的得分率</span>
          </div>
          <AssessmentBarChart
            v-if="trend.length >= 2"
            :option="trendChart"
            :description="
              trend
                .map(
                  (point) =>
                    `${point.title} ${percentage(point.total_score, point.maximum_score)}%`,
                )
                .join('，')
            "
          />
          <p v-else class="student-inline-empty">有两次已开放的成绩后，这里会显示趋势。</p>
        </section>
      </div>
      <div class="result-card-frame">
        <aside
          class="student-list-panel comparison-panel"
          aria-labelledby="class-comparison-heading"
          :aria-busy="comparisonLoading"
        >
          <div class="comparison-title"><h2 id="class-comparison-heading">本班对比</h2></div>
          <p v-if="comparisonLoading" class="student-inline-empty" role="status">
            正在读取班级数据…
          </p>
          <p v-else-if="comparisonError" class="student-inline-empty" role="alert">
            {{ comparisonError }}
            <button
              v-if="selected"
              class="student-text-action"
              type="button"
              @click="compare(selected)"
            >
              重试
            </button>
          </p>
          <p v-else-if="!comparison" class="student-inline-empty">选择一份已开放成绩的答卷查看。</p>
          <template v-else>
            <div class="comparison-context">
              <strong>{{ comparison.title }}</strong
              ><span>{{ comparison.className }}</span>
            </div>
            <section v-if="displayRank" class="personal-rank" aria-label="我的班内排名">
              <span>我的班内排名</span>
              <div class="rank-value">
                <strong
                  >{{ displayRank.shared ? '并列第' : '第' }} {{ displayRank.position }} 名</strong
                >
                <span>／ {{ displayRank.participants }} 人已交卷</span>
              </div>
              <div class="rank-meta">
                本次计入 {{ displayRank.bestScore }} 分
                <template v-if="displayRank.activeMilliseconds != null">
                  · 用时 {{ formatRankTiming(displayRank.activeMilliseconds) }}
                </template>
                <template v-else> · 暂无计时记录</template>
              </div>
              <RouterLink
                v-if="namedBoard"
                class="student-text-action"
                :to="{
                  path: '/student',
                  query: { view: 'leaderboard', publication: namedBoard.id },
                }"
              >
                查看本次实名榜 <ArrowRight :size="14" />
              </RouterLink>
            </section>
            <dl class="comparison-metrics">
              <div>
                <dt>我的得分</dt>
                <dd>
                  {{ comparison.myScore }}<small> / {{ comparison.maximumScore }}</small>
                </dd>
              </div>
              <div>
                <dt>班级平均分</dt>
                <dd>
                  {{ averageDisplay }}<small v-if="comparison.averageScore != null"> 分</small>
                </dd>
              </div>
              <div>
                <dt>已交卷</dt>
                <dd>
                  {{ comparison.submitted }}<small> / {{ comparison.roster }} 人</small>
                </dd>
              </div>
            </dl>
            <details v-if="comparison.bands.length" class="student-distribution">
              <summary>查看分数段分布</summary>
              <AssessmentBarChart
                :option="scoreDistribution"
                :description="`本班分数分布，${distributionText}`"
              />
            </details>
            <p v-else class="comparison-note">
              <CircleHelp :size="15" />满
              {{ comparison.minimumSample }} 人交卷后，显示平均分和分布。
            </p>
            <p v-if="displayRank" class="comparison-note">
              同一班级、同一次发布，每人取最高分；同分用时短者在前，分数和用时都相同则并列。
            </p>
            <p v-else class="comparison-note">每人按本任务最近一次已交卷成绩统计。</p>
          </template>
        </aside>
      </div>
    </div>
    <div
      v-if="selected && comparison?.reviewSuggestions?.length && !examInProgress"
      class="result-card-frame"
    >
      <section
        class="student-list-panel review-suggestions"
        aria-labelledby="review-suggestions-heading"
      >
        <div class="student-section-head">
          <div>
            <h2 id="review-suggestions-heading">下一步复习</h2>
            <p>根据「{{ comparison.title }}」这次作答整理，仅列出至少有 3 道题的章节。</p>
          </div>
        </div>
        <ul>
          <li v-for="suggestion in comparison.reviewSuggestions" :key="suggestion.chapter">
            <span>{{ suggestion.chapter }}</span>
            <span class="chapter-performance"
              >答对 {{ suggestion.correct }} / {{ suggestion.total }} 题</span
            >
            <router-link
              class="student-text-action"
              :to="{
                path: `/student/review/${selected.id}`,
                query: { question: suggestion.questionKey },
              }"
              >去看错题 <ArrowRight :size="15"
            /></router-link>
          </li>
        </ul>
      </section>
    </div>
    <div class="result-card-frame">
      <section
        class="student-list-panel"
        aria-labelledby="result-history-heading"
        :aria-busy="loading"
      >
        <div class="student-section-head">
          <h2 id="result-history-heading" ref="historyHeading" tabindex="-1">
            历次答题 <small v-if="resultPage">{{ resultPage.total }}</small>
          </h2>
          <div class="student-filters" aria-label="筛选答题类型">
            <button
              v-for="[value, label] in assessmentKinds"
              :key="value"
              type="button"
              :aria-pressed="kind === value"
              @click="changeKind(value)"
            >
              {{ label }}
            </button>
          </div>
        </div>
        <p v-if="error" role="alert" class="student-inline-empty">
          {{ error }}
          <button type="button" class="student-text-action" @click="refreshHistory">重试</button>
        </p>
        <p v-else-if="loading" role="status" class="student-inline-empty">正在读取答卷…</p>
        <p v-else-if="!resultPage?.records.length" class="student-inline-empty">
          {{
            kind === 'all'
              ? '这里会显示已交卷的答卷。未交卷的任务请到「学习任务」查看。'
              : '此类型暂没有已交卷的答卷，可换一个筛选。'
          }}
        </p>
        <div v-else class="result-table-scroll">
          <table class="result-table">
            <thead>
              <tr>
                <th scope="col">任务 / 交卷时间</th>
                <th scope="col">得分</th>
                <th scope="col">正确率</th>
                <th scope="col">用时</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="record in resultPage.records"
                :key="record.id"
                :class="{ 'selected-record': selected?.id === record.id }"
              >
                <th scope="row">
                  <strong>{{ record.title }}</strong>
                  <span
                    >{{ assessmentKindLabel(record) }} ·
                    {{ assessmentTime(record.submitted_at) }}</span
                  >
                </th>
                <template v-if="canSeeScore(record)">
                  <td>
                    <b class="record-score">{{ record.total_score ?? '—' }}</b
                    ><span class="score-max"> / {{ record.maximum_score }}</span>
                    <small v-if="record.official_score" class="score-max"> · 正式成绩</small>
                    <small class="record-status is-open">成绩已开放</small>
                  </td>
                  <td>
                    {{
                      record.correct_count == null
                        ? '—'
                        : `${percentage(record.correct_count, record.question_count)}%`
                    }}
                  </td>
                  <td>{{ formatQuestionTime(record.active_milliseconds) }}</td>
                </template>
                <td
                  v-else-if="practiceWithNoScore(record) && !record.grading_pending"
                  colspan="3"
                  class="pending-score"
                >
                  <span class="record-status">本次练习不展示分数</span>
                </td>
                <td v-else colspan="3">
                  <span class="record-status is-waiting">{{
                    record.grading_pending ? '已交卷 · 待教师批改' : '已交卷 · 待公布'
                  }}</span
                  ><small
                    class="record-next"
                    v-if="!record.grading_pending && record.score_available_at"
                    >{{ assessmentTime(record.score_available_at) }} 预计公布</small
                  >
                  <small v-else class="record-next">{{
                    record.grading_pending ? '教师批改后再查看' : '教师开放后可在这里查看'
                  }}</small>
                </td>
                <td>
                  <div class="record-actions">
                    <router-link class="student-text-action" :to="`/student/review/${record.id}`">
                      {{ reviewLabel(record) }}
                    </router-link>
                    <button
                      v-if="canCompare(record)"
                      class="student-text-action compare-action"
                      type="button"
                      :aria-pressed="selected?.id === record.id"
                      @click="compare(record)"
                    >
                      本班对比
                    </button>
                    <button
                      v-if="record.review_available && correctionFor(record)"
                      class="student-text-action"
                      type="button"
                      @click="openCorrection(record)"
                    >
                      去订正
                    </button>
                    <button
                      v-if="record.review_available && replayTask(record)"
                      class="student-text-action"
                      type="button"
                      @click="replay(record)"
                    >
                      再次练习
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <footer v-if="resultPage && totalPages > 1" class="history-pagination">
          <button
            type="button"
            class="student-outline-button"
            :disabled="loading || page <= 1"
            aria-label="上一页"
            @click="page--"
          >
            <ChevronLeft :size="17" />
          </button>
          <span>{{ resultPage.page }} / {{ totalPages }} 页</span>
          <button
            type="button"
            class="student-outline-button"
            :disabled="loading || page >= totalPages"
            aria-label="下一页"
            @click="page++"
          >
            <ChevronRight :size="17" />
          </button>
        </footer>
      </section>
    </div>
  </div>
</template>

<style scoped>
.student-results {
  display: grid;
  gap: 22px;
}
.score-overview-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 190px), 1fr));
  gap: 9px;
  margin: 14px 0 0;
  padding: 0;
  list-style: none;
}
.score-overview-grid li {
  padding: 12px 14px;
  border: 1px solid #e0e2d9;
  border-radius: 11px;
  background: #fbfaf5;
}
.score-overview-grid li:nth-child(2) {
  background: #faf4e9;
}
.score-overview-grid li:nth-child(3) {
  background: #edf4ee;
}
.score-overview-grid h3 {
  margin: 0 0 6px;
  font-size: 14px;
}
.score-overview-grid strong {
  font-size: 23px;
  font-variant-numeric: tabular-nums;
}
.score-overview-grid p,
.score-overview-note {
  margin: 5px 0;
  font-size: 13px;
  color: #555e58;
}
.score-overview-note {
  margin: 12px 0 0;
}
.record-status {
  display: inline-block;
  padding: 2px 7px;
  border-radius: 5px;
  background: #efeee6;
  color: #514e45;
  font-size: 12px;
}
.record-status.is-open {
  background: #eaf2e9;
  color: #2e5642;
  margin-left: 5px;
}
.record-status.is-waiting {
  background: #f7eedb;
  color: #684616;
}
.record-next {
  display: block;
  margin-top: 4px;
  color: #5d625b;
}
.results-grid {
  display: grid;
  grid-template-columns: minmax(0, 2fr) minmax(270px, 1fr);
  gap: 16px;
  align-items: stretch;
}
.result-card-frame {
  min-width: 0;
  display: grid;
  position: relative;
  isolation: isolate;
}
.result-card-frame > .student-list-panel {
  min-width: 0;
  position: relative;
}
@media (hover: hover) and (pointer: fine) and (prefers-reduced-motion: no-preference) {
  .result-card-frame > .student-list-panel {
    transition: transform 220ms cubic-bezier(0.2, 0.7, 0.35, 1);
  }
  .result-card-frame::before {
    content: '';
    position: absolute;
    inset: 3px 4px 0;
    z-index: -1;
    pointer-events: none;
    border-radius: 14px;
    box-shadow:
      0 13px 25px #254f3d2e,
      0 4px 9px #254f3d15;
    opacity: 0;
    transition: opacity 220ms ease;
  }
  .result-card-frame:hover {
    z-index: 1;
  }
  .result-card-frame:hover > .student-list-panel {
    transform: perspective(1000px) translate3d(0, -4px, 9px) rotateX(1.4deg) rotateY(-0.65deg);
    transition-duration: 160ms;
  }
  .result-card-frame:hover::before {
    opacity: 1;
    transition-duration: 160ms;
  }
}
.result-table-scroll {
  overflow-x: auto;
}
.result-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}
.result-table th,
.result-table td {
  text-align: left;
  padding: 12px 10px;
  border-top: 1px solid var(--student-line);
  vertical-align: middle;
}
.result-table th:first-child {
  padding-left: 20px;
  min-width: 165px;
}
.result-table td:last-child,
.result-table th:last-child {
  padding-right: 18px;
}
.result-table thead {
  background: #f3f7f1;
  color: var(--student-muted);
}
.result-table thead th {
  font-weight: 550;
  white-space: nowrap;
}
.result-table tbody th {
  font-weight: 400;
  overflow-wrap: anywhere;
}
.result-table tbody th strong,
.result-table tbody th span {
  display: block;
}
.result-table tbody th strong {
  font-size: 14px;
  color: var(--student-ink);
}
.result-table tbody th span,
.score-max {
  margin-top: 4px;
  color: var(--student-muted);
  font-size: 12px;
}
.result-table tbody td {
  white-space: nowrap;
}
.result-table .selected-record {
  background: var(--student-soft);
}
.record-score {
  font-size: 17px;
  color: var(--student-accent);
}
.pending-score {
  color: #7b4d22;
}
.pending-score + small {
  display: block;
  white-space: normal;
}
.record-actions {
  display: grid;
  grid-template-columns: max-content max-content;
  gap: 2px 13px;
  justify-items: start;
}
.compare-action[aria-pressed='true'] {
  font-weight: 700;
}
.history-pagination {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  border-top: 1px solid var(--student-line);
  gap: 8px;
  padding: 10px 18px;
}
.history-pagination span {
  font-size: 13px;
  color: var(--student-muted);
}
.comparison-panel {
  padding: 19px;
  background: #f6f8f0;
}
.comparison-title h2 {
  font-size: 18px;
  margin: 0 0 11px;
}
.comparison-context {
  display: grid;
  color: var(--student-ink);
  overflow-wrap: anywhere;
}
.comparison-context span {
  color: var(--student-muted);
  font-size: 13px;
}
.comparison-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
  padding: 12px 0;
  margin: 14px 0 0;
  border-block: 1px solid var(--student-line);
}
.comparison-metrics dt {
  font-size: 12px;
  color: var(--student-muted);
}
.comparison-metrics dd {
  font-size: 22px;
  font-weight: 650;
  color: var(--student-accent);
  margin: 4px 0 0;
  white-space: nowrap;
}
.comparison-metrics small {
  font-size: 11px;
  font-weight: 400;
  color: var(--student-muted);
}
.student-distribution {
  --assessment-chart-height: 177px;
}
.student-distribution summary {
  cursor: pointer;
  color: var(--student-accent);
  font-size: 13px;
  margin: 12px 0 0;
}
.comparison-note {
  color: var(--student-muted);
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  margin: 10px 0 0;
}
.comparison-note svg {
  flex: 0 0 auto;
}
.trend-panel {
  --assessment-chart-height: 208px;
}
.trend-panel .student-section-head p,
.review-suggestions .student-section-head p {
  font-size: 13px;
  color: var(--student-muted);
  margin: 5px 0 0;
}
.trend-panel .student-section-head > span {
  font-size: 13px;
  color: var(--student-muted);
}
.trend-legend {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
}
.trend-legend i {
  width: 15px;
  height: 3px;
  border-radius: 6px;
  background: #26725d;
}
.personal-rank {
  display: grid;
  gap: 5px;
  margin: 12px 0 0;
  padding: 10px 13px;
  background: #e7f1e7;
  border: 1px solid #dae8dc;
  border-radius: 10px;
  font-size: 13px;
  color: var(--student-accent);
}
.rank-value {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  column-gap: 8px;
}
.rank-value strong {
  font-size: 24px;
  font-weight: 680;
}
.rank-meta,
.rank-value span {
  color: var(--student-muted);
  font-size: 12px;
}
.review-suggestions ul {
  list-style: none;
  margin: 0;
  padding: 0;
}
.review-suggestions li {
  border-top: 1px solid var(--student-line);
  padding: 10px 20px;
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 16px;
  overflow-wrap: anywhere;
}
.review-suggestions li > a {
  display: inline-flex;
  gap: 5px;
  align-items: center;
  white-space: nowrap;
}
.chapter-performance {
  color: var(--student-muted);
  font-size: 13px;
}
.trend-panel :deep(.assessment-chart) {
  margin-bottom: 12px;
}
@media (max-width: 1050px) {
  .results-grid {
    grid-template-columns: 1fr;
  }
}
</style>
