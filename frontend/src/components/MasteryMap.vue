<script setup lang="ts">
import { computed, ref, nextTick } from 'vue';
import { summarizeTopics, topicAttempts, type AnalysisTopic } from '../assessment/analysisReview';
import type { AssessmentAnalysisReport } from '../assessment/analysisCharts';
import { paperFocus, exportSummary } from '../assessment/studyPlan';
const props = defineProps<{ report: AssessmentAnalysisReport }>();
const emit = defineEmits<{ review: [key: string] }>();
const query = ref(''),
  chapter = ref(''),
  selected = ref(''),
  reveal = ref(false),
  page = ref(0);
const topics = computed(() => summarizeTopics(props.report.questions, props.report.questionCounts));
const group = (t: AnalysisTopic) =>
  props.report.questions[t.questionIndexes[0]].chapter?.trim() || '未分章节';
const tree = computed(() => {
  const result = new Map<string, AnalysisTopic[]>();
  for (const t of topics.value) {
    const key = group(t);
    if (!result.has(key)) result.set(key, []);
    result.get(key)!.push(t);
  }
  return Array.from(result);
});
const visible = computed(() =>
  topics.value.filter((t) => !chapter.value || group(t) === chapter.value),
);
const focus = computed(
  () => visible.value.find((t) => t.key === selected.value) ?? visible.value[0],
);
const graded = computed(() =>
  props.report.students.filter(
    (s) => s.status === 'submitted' && s.outcomes?.length === props.report.questions.length,
  ),
);
function rate(n: number, total: number) {
  return total ? Math.round((100 * n) / total) + '%' : '—';
}
const tone = (r: number) => (r >= 0.8 ? 'steady' : r >= 0.6 ? 'build' : 'help');
const rows = computed(() =>
  graded.value
    .map((s, i) => {
      const cells = visible.value.map((t) => {
        const marks = t.questionIndexes.map((j) => s.outcomes![j]);
        const correct = marks.filter((m) => m === '1').length;
        const skipped = marks.filter((m) => m === '-').length;
        return {
          label: rate(correct, marks.length),
          tone: tone(correct / marks.length),
          tip: t.label + ' · 答对 ' + correct + '/' + marks.length + ' · 未答 ' + skipped,
        };
      });
      return { s, i, cells };
    })
    .filter(
      (r) =>
        !reveal.value ||
        !query.value.trim() ||
        r.s.name.includes(query.value.trim()) ||
        r.s.studentNo.includes(query.value.trim()),
    ),
);
const active = computed(
  () => focus.value && props.report.questions[focus.value.questionIndexes[0]],
);
const ready = computed(
  () =>
    paperFocus.value?.knowledge === active.value?.knowledge?.trim() &&
    paperFocus.value?.chapter === (active.value?.chapter?.trim() || ''),
);
function prepare() {
  if (active.value?.knowledge)
    paperFocus.value = {
      knowledge: active.value.knowledge.trim(),
      chapter: active.value.chapter?.trim() || '',
    };
}
async function review() {
  emit('review', focus.value.key);
  await nextTick();
  document.getElementById('analysis-question-heading')?.scrollIntoView({ block: 'center' });
}
function summarize() {
  const r = props.report;
  exportSummary('班级知识点报告', [
    r.className + ' · ' + r.title,
    (r.attemptBasis === 'first' ? '首次' : '最近一次') +
      '交卷 · 已交 ' +
      r.submitted +
      '/' +
      r.students.length +
      ' · 已判分 ' +
      r.students.filter((s) => s.status === 'submitted').length +
      ' 人',
    '按题次统计，未答计入分母；小样本仅供参考。',
    '',
    ...topics.value.map(
      (t) =>
        group(t) +
        ' / ' +
        t.label +
        '  正确 ' +
        t.correct +
        '/' +
        topicAttempts(t) +
        '  错误 ' +
        t.wrong +
        '  未答 ' +
        t.unanswered +
        '  ' +
        rate(t.correct, topicAttempts(t)) +
        '  题号 ' +
        t.questionIndexes.map((i) => i + 1).join('、'),
    ),
    '',
    '建议优先讲评：' +
      topics.value
        .filter((t) => t.wrong + t.unanswered > 0)
        .slice(0, 3)
        .map((t) => t.label)
        .join('、')
        .replace(/^$/, '暂无'),
  ]);
}
</script>
<template>
  <section v-if="topics.length" class="mastery">
    <div class="tools">
      <div>
        <h2>知识点掌握地图</h2>
        <small>按已判分答卷统计 · 未答计入分母 · 少于 3 题仅供参考</small>
      </div>
      <button @click="summarize">导出无姓名报告</button>
    </div>
    <div class="path">
      <button
        :aria-pressed="!chapter"
        @click="
          chapter = '';
          page = 0;
        "
      >
        全部章节
      </button>
      <button
        v-for="[key, list] in tree"
        :key="key"
        :aria-pressed="chapter === key"
        @click="
          chapter = key;
          page = 0;
        "
      >
        {{ key }} · {{ list.length }}
      </button>
    </div>
    <div class="topics">
      <button
        v-for="t in visible"
        :key="t.key"
        :aria-pressed="focus.key === t.key"
        @click="selected = t.key"
      >
        <small>{{ group(t) }} · {{ t.questionIndexes.length }} 题</small>
        <b>{{ t.label }}</b
        ><span>{{ rate(t.correct, topicAttempts(t)) }}</span>
        <meter min="0" :max="topicAttempts(t) || 1" :value="t.correct"></meter>
      </button>
    </div>
    <div v-if="focus" class="coach">
      <strong>{{ focus.label }}</strong> · 答错 {{ focus.wrong }} 次，未答 {{ focus.unanswered }} 次
      <p>
        {{
          focus.unanswered > focus.wrong
            ? '先核对漏答原因，再示范读题步骤。'
            : focus.wrong
              ? '先讲解易错题，再用同知识点题目检查理解。'
              : '本次没有错答，可安排迁移应用。'
        }}
      </p>
      <button @click="review">查看对应题目</button>
      <button v-if="active?.knowledge?.trim()" @click="prepare">
        {{ ready ? '已选为组卷目标' : '设为组卷目标' }}
      </button>
      <small v-if="ready && active?.knowledge"
        >在「发布练习 / 考试 → 智能组卷」中选择「使用讲评目标」，确认配额后再发布。</small
      >
    </div>
    <details v-if="graded.length">
      <summary>学生热力图 · {{ graded.length }} 人</summary>
      <div class="tools">
        <span>低于 60% 需巩固 · 60–79% 进阶 · 80% 起稳定</span>
        <label
          ><input
            v-model="reveal"
            type="checkbox"
            @change="
              query = '';
              page = 0;
            "
          />
          显示姓名</label
        ><input
          v-if="reveal"
          v-model="query"
          type="search"
          placeholder="姓名或学号"
          aria-label="查找学生"
          @input="page = 0"
        />
      </div>
      <div class="matrix">
        <table>
          <thead>
            <tr>
              <th>学生</th>
              <th v-for="t in visible" :key="t.key">
                <button :title="group(t)" @click="selected = t.key">
                  <small v-if="!chapter" style="display: block">{{ group(t) }}</small
                  >{{ t.label }}
                </button>
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in rows.slice(page * 20, page * 20 + 20)" :key="r.s.studentId">
              <th>{{ reveal ? r.s.name : '学生 ' + (r.i + 1) }}</th>
              <td v-for="(cell, k) in r.cells" :key="k" :class="cell.tone" :title="cell.tip">
                {{ cell.label }}
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="tools">
        <span>{{ rows.length }} 人 · 第 {{ page + 1 }} 页</span
        ><button :disabled="!page" @click="page--">上一页</button
        ><button :disabled="(page + 1) * 20 >= rows.length" @click="page++">下一页</button>
      </div>
    </details>
  </section>
</template>
<style scoped>
.mastery {
  min-width: 0;
  max-width: 100%;
  margin: 16px 0;
  border: 1px solid #dce7e6;
  background: white;
  border-radius: 20px;
  padding: clamp(12px, 2vw, 24px);
  color: #1d3942;
  font-size: 14px;
  line-height: 1.6;
  box-sizing: border-box;
}
h2 {
  margin: 0;
  font-size: 19px;
}
small {
  color: #516970;
  font-size: 13px;
}
.tools,
.path {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
  margin: 8px 0;
}
.tools > :first-child {
  margin-right: auto;
}
.path {
  margin-block: 16px;
  max-height: 110px;
  overflow: auto;
}
button,
input[type='search'] {
  font: inherit;
  color: inherit;
  background: #fff;
  border: 1px solid #d4e1e2;
  padding: 5px 12px;
  border-radius: 10px;
  cursor: pointer;
  overflow-wrap: anywhere;
}
button:disabled {
  opacity: 0.45;
  cursor: default;
}
button:hover:not(:disabled),
.path button[aria-pressed='true'] {
  background: #155d5e;
  color: white;
}
.topics {
  display: grid;
  gap: 10px;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 175px), 1fr));
  max-height: 336px;
  overflow: auto;
}
.topics button {
  display: grid;
  grid-template-columns: 1fr auto;
  text-align: left;
  gap: 6px;
  padding: 12px;
  background: #fafcfb;
}
.topics button[aria-pressed='true'],
.topics button:hover:not(:disabled) {
  background: #e6f6f0;
  border-color: #35806d;
  color: #165342;
}
meter,
.topics small {
  grid-column: 1/-1;
  width: 100%;
  accent-color: #278871;
}
.coach {
  background: #f0f6fa;
  border-radius: 14px;
  padding: 14px;
  margin: 14px 0;
}
.coach p {
  margin: 3px 0 9px;
}
.coach button {
  margin: 3px 8px 3px 0;
}
summary {
  cursor: pointer;
  font-weight: 700;
}
.matrix {
  overflow: auto;
  max-height: 420px;
}
table {
  width: 100%;
  border-spacing: 4px;
  white-space: nowrap;
}
th,
td {
  padding: 7px;
  text-align: center;
  border-radius: 7px;
  min-width: 78px;
}
th {
  background: white;
}
th:first-child {
  position: sticky;
  left: 0;
  z-index: 1;
}
thead th {
  position: sticky;
  top: 0;
  z-index: 2;
}
thead th:first-child {
  z-index: 3;
}
.help {
  background: #ffe4d8;
  color: #893719;
}
.steady {
  background: #d6f1e6;
  color: #115a46;
}
.build {
  background: #fff1cd;
  color: #715118;
}
</style>
