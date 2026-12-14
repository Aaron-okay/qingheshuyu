<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import {
  RefreshCw,
  Sprout,
  Target,
  Mountain,
  BookOpenCheck,
  Flame,
  Gem,
  ArrowUpRight,
} from 'lucide-vue-next';
import { practiceFocus, exportSummary } from '../assessment/studyPlan';
import { request } from '../api';
interface Score {
  id: string;
  task: string;
  title: string;
  date: string;
  score: number;
  max: number;
  review: boolean;
}
interface Growth {
  submitted: number;
  practices: number;
  answered: number;
  reviewed: number;
  correct: number;
  corrected: number;
  topics: { label: string; correct: number; total: number; reviewId: string | null }[];
  scores: Score[];
}
const independent = ref<{ sessions: number; total: number; correct: number; days_count: number }>();
const data = ref<Growth>(),
  busy = ref(false),
  error = ref(''),
  selected = ref(0),
  all = ref(false);
async function load() {
  busy.value = true;
  error.value = '';
  data.value = undefined;
  try {
    data.value = await request<Growth>('/student-assessment/growth');
    independent.value = await request<NonNullable<typeof independent.value>>(
      '/student-assessment/smart-practice/progress',
    ).catch(() => undefined);
    selected.value = recent.value.length - 1;
  } catch (e) {
    error.value = e instanceof Error ? e.message : '暂时无法读取成长记录';
  } finally {
    busy.value = false;
  }
}
onMounted(load);
function rate(a: number, b: number) {
  return b ? +((a * 100) / b).toFixed(1) : 0;
}
const scores = computed(() => data.value?.scores.filter((s) => s.max > 0) ?? []);
const recent = computed(() => scores.value.slice(-10));
const chosen = computed(() => recent.value[selected.value]);
const previous = computed(() =>
  scores.value
    .slice(0, scores.value.length - recent.value.length + selected.value)
    .reverse()
    .find((s) => s.task === chosen.value?.task && s.max === chosen.value?.max),
);
const bestGain = computed(() => {
  const low = new Map<string, number>();
  let gain = 0;
  for (const s of scores.value) {
    const key = s.task + '#' + s.max;
    const min = Math.min(low.get(key) ?? s.score, s.score);
    gain = Math.max(gain, s.score - min);
    low.set(key, min);
  }
  return gain;
});
const mastered = computed(
  () => data.value?.topics.filter((t) => t.total >= 3 && t.correct * 5 >= t.total * 4).length ?? 0,
);
const priorities = computed(() =>
  (data.value?.topics || []).filter((t) => t.correct < t.total).slice(0, 3),
);
function portfolio() {
  const g = data.value;
  if (!g) return;
  exportSummary('我的成长档案', [
    ...(independent.value
      ? [
          '自主练习 ' +
            independent.value.sessions +
            ' 次，答对 ' +
            independent.value.correct +
            '/' +
            independent.value.total +
            ' 题',
        ]
      : []),
    '累计作答 ' +
      g.answered +
      ' 题 · 已纠正 ' +
      g.corrected +
      ' 题 · 已掌握 ' +
      mastered.value +
      ' 个知识点',
    '优先巩固：' + (priorities.value.map((t) => t.label).join('、') || '暂无'),
    '',
    '知识点 · 同一任务每题取最近结果',
    ...g.topics.map(
      (t) =>
        t.label +
        '  ' +
        t.correct +
        '/' +
        t.total +
        '  ' +
        (t.total < 3 ? '样本较少' : t.correct * 5 >= t.total * 4 ? '已掌握' : '继续巩固'),
    ),
    '',
    '已公开成绩',
    ...scores.value.map(
      (s) =>
        new Date(s.date).toLocaleDateString('zh-CN') +
        '  ' +
        s.title +
        '  ' +
        s.score +
        '/' +
        s.max,
    ),
  ]);
}
const badges = computed(() => [
  { name: '初露锋芒', rule: '首次交卷', icon: Sprout, on: !!data.value?.submitted },
  {
    name: '百发百中',
    rule: '获得一次满分',
    icon: Target,
    on: scores.value.some((s) => s.score === s.max),
  },
  { name: '突破自我', rule: '同一任务提高 10 分', icon: Mountain, on: bestGain.value >= 10 },
  {
    name: '精益求精',
    rule: '订正 20 道错题',
    icon: BookOpenCheck,
    on: (data.value?.corrected ?? 0) >= 20,
  },
  {
    name: '稳步前进',
    rule: '累计完成 10 次练习',
    icon: Flame,
    on: (data.value?.practices ?? 0) >= 10,
  },
  { name: '知识达人', rule: '掌握 5 个知识点', icon: Gem, on: mastered.value >= 5 },
]);
function x(i: number) {
  return recent.value.length === 1 ? 50 : (100 * i) / (recent.value.length - 1);
}
function y(s: Score) {
  return 100 - rate(s.score, s.max);
}
const line = computed(() => recent.value.map((s, i) => x(i) + ',' + y(s)).join(' '));
function day(s: Score) {
  const d = new Date(s.date);
  return d.getMonth() + 1 + '/' + d.getDate();
}
</script>
<template>
  <div class="growth" :aria-busy="busy">
    <p v-if="busy" role="status">正在整理学习记录…</p>
    <p v-else-if="error" role="alert">{{ error }} <button @click="load">重新加载</button></p>
    <template v-else-if="data">
      <header>
        <div class="gr-title">
          <strong><Sprout :size="22" /> 我的学习足迹</strong
          ><button @click="load"><RefreshCw :size="14" /> 刷新</button>
        </div>
        <dl>
          <div>
            <dt>累计练习</dt>
            <dd>{{ data.practices }}<small> 次</small></dd>
          </div>
          <div>
            <dt>累计答题</dt>
            <dd>{{ data.answered }}<small> 道</small></dd>
          </div>
          <div>
            <dt>答题正确率</dt>
            <dd>{{ data.reviewed ? rate(data.correct, data.reviewed) + '%' : '—' }}</dd>
          </div>
          <div>
            <dt>已订正</dt>
            <dd>{{ data.corrected }}<small> 道</small></dd>
          </div>
          <div>
            <dt>已掌握知识点</dt>
            <dd>{{ mastered }}<small> 个</small></dd>
          </div>
        </dl>
        <p>
          共交卷 {{ data.submitted }} 次。正确率按已开放解析的
          {{ data.reviewed }}
          道已判题目计算，含漏答。订正统计同一任务中先错后对的题目，每题只计一次。
        </p>
      </header>
      <div class="gr-body" :style="{ alignItems: all ? 'start' : 'stretch' }">
        <section>
          <h3>
            得分率变化 <small>最近 {{ recent.length }} 次已公布成绩</small>
          </h3>
          <template v-if="chosen">
            <div class="gr-score" aria-live="polite">
              <div>
                <b>{{ chosen.title }}</b>
                <p>
                  {{ new Date(chosen.date).toLocaleDateString('zh-CN') }} ·
                  {{ rate(chosen.score, chosen.max) }}%
                  <template v-if="previous">
                    · 同一任务较上次 {{ chosen.score > previous.score ? '+' : ''
                    }}{{ chosen.score - previous.score }} 分</template
                  >
                </p>
              </div>
              <strong
                >{{ chosen.score }}<small> / {{ chosen.max }}</small></strong
              >
            </div>
            <div class="gr-plot">
              <div
                v-for="v in [100, 75, 50, 25, 0]"
                :key="v"
                class="gr-grid"
                :style="{ top: 100 - v + '%' }"
              >
                <span>{{ v }}%</span>
              </div>
              <svg
                v-if="recent.length > 1"
                viewBox="0 0 100 100"
                preserveAspectRatio="none"
                aria-hidden="true"
              >
                <defs>
                  <linearGradient id="growth-fill" x1="0" y1="0" x2="0" y2="1">
                    <stop stop-color="#21a37f" stop-opacity=".23" />
                    <stop offset="100%" stop-color="#21a37f" stop-opacity="0" />
                  </linearGradient>
                </defs>
                <polygon :points="'0,100 ' + line + ' 100,100'" fill="url(#growth-fill)" />
                <polyline
                  :points="line"
                  fill="none"
                  stroke="#22846b"
                  stroke-width="3"
                  stroke-linejoin="round"
                  vector-effect="non-scaling-stroke"
                />
              </svg>
              <div
                v-for="(s, i) in recent"
                :key="s.id"
                class="gr-point"
                :style="{ left: x(i) + '%' }"
              >
                <button
                  :style="{ top: y(s) + '%' }"
                  :aria-label="s.title + ' ' + day(s) + ' 得分 ' + s.score + ' / ' + s.max"
                  :aria-pressed="selected === i"
                  @click="selected = i"
                ></button
                ><span
                  v-if="
                    i === 0 ||
                    i === recent.length - 1 ||
                    (i === selected && i > 1 && i < recent.length - 2)
                  "
                  >{{ day(s) }}</span
                >
              </div>
            </div>
            <div class="gr-links">
              <small>点选圆点查看成绩</small
              ><router-link v-if="chosen.review" :to="'/student/review/' + chosen.id"
                >查看答卷 <ArrowUpRight :size="15" /></router-link
              ><router-link v-else to="/student?view=results">我的成绩</router-link>
            </div>
          </template>
          <div v-else class="gr-empty">
            <Sprout :size="36" />
            <p>成绩公布后，可以在这里回顾每次进步。</p>
            <router-link to="/student">查看学习任务</router-link>
          </div>
        </section>
        <section>
          <h3>
            知识点掌握情况 <small>{{ data.topics.length }} 个</small>
          </h3>
          <p>同一任务每题取最近结果。至少 3 题且正确率达到 80% 记为掌握。</p>
          <div v-if="!data.topics.length" class="gr-empty">
            开放解析且标注了知识点的题目会显示在这里。
          </div>
          <div
            v-for="t in data.topics.slice(0, all ? undefined : 4)"
            :key="t.label"
            class="gr-topic"
          >
            <div>
              <b>{{ t.label }}</b
              ><small>答对 {{ t.correct }} / {{ t.total }}</small
              ><router-link v-if="t.reviewId" :to="'/student/review/' + t.reviewId"
                >去复盘</router-link
              >
            </div>
            <i
              ><span
                :style="{
                  width: rate(t.correct, t.total) + '%',
                  background: t.correct * 5 < t.total * 4 ? '#d59440' : '#29866d',
                }"
            /></i>
          </div>
          <div class="gr-links">
            <button v-if="data.topics.length > 4" @click="all = !all">
              {{ all ? '收起' : '查看全部' }}</button
            ><router-link to="/student?view=smart-practice"
              >智能练习 <ArrowUpRight :size="15"
            /></router-link>
          </div>
        </section>
      </div>
      <section>
        <template v-if="independent"
          ><h3>自主学习足迹</h3>
          <p>
            累计学习 {{ independent.days_count }} 天 · 完成 {{ independent.sessions }} 次 · 答对
            {{ independent.correct }} / {{ independent.total }} 题（不计入正式成绩）
          </p></template
        >
        <h3>下一步学习计划 <small>按正确率推荐，最多 3 项</small></h3>
        <p v-if="!priorities.length">暂无需要巩固的知识点。完成更多练习后再来看看。</p>
        <div v-for="(t, i) in priorities" :key="t.label" class="study-step">
          <strong>{{ i + 1 }} · {{ t.label }}</strong
          ><span>答对 {{ t.correct }} / {{ t.total }} {{ t.total < 3 ? ' · 样本较少' : '' }}</span>
          <router-link v-if="t.reviewId" :to="'/student/review/' + t.reviewId">先复盘</router-link>
          <router-link to="/student?view=smart-practice" @click="practiceFocus = t.label"
            >专项练习 →</router-link
          >
        </div>
        <div class="gr-links"><button @click="portfolio">导出我的成长档案</button></div>
      </section>
      <section>
        <h3>
          成长勋章 <small>已获得 {{ badges.filter((b) => b.on).length }} / 6</small>
        </h3>
        <div class="gr-badges">
          <div v-for="b in badges" :key="b.name" :class="{ earned: b.on }">
            <span><component :is="b.icon" :size="26" /></span><b>{{ b.name }}</b
            ><small>{{ b.rule }}</small
            ><em>{{ b.on ? '已获得' : '未获得' }}</em>
          </div>
        </div>
      </section>
    </template>
  </div>
</template>
<style scoped>
.study-step {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  align-items: center;
  padding: 14px 0;
  border-bottom: 1px solid #ddebe6;
}
.study-step strong {
  margin-right: auto;
}
.study-step a {
  color: #126551;
  font-weight: 600;
}
.growth {
  color: #173732;
  display: grid;
  gap: 18px;
  font-size: 14px;
  min-width: 0;
  line-height: 1.55;
}
.growth header,
.growth section {
  min-width: 0;
  padding: 22px 24px;
  border-radius: 18px;
  border: 1px solid #dbe5dc;
  background: #fff;
}
.growth header {
  background:
    radial-gradient(ellipse at 87% -50%, #428b73 0%, transparent 65%),
    linear-gradient(125deg, #17483f, #146353);
  color: white;
  border: none;
}
.gr-title,
.growth h3,
.gr-score,
.gr-links,
.gr-topic > div {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.gr-title strong,
.growth button,
.growth a {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.growth button,
.growth a {
  cursor: pointer;
  background: none;
  border: none;
  color: #15644e;
  text-decoration: none;
  font-weight: 600;
  padding: 4px 0;
  font-size: 14px;
}
.growth header button {
  color: white;
}
.growth h3,
.gr-title strong {
  font-size: 18px;
  margin: 0;
}
.growth dl {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  margin: 18px 0 12px;
  gap: 15px;
}
.growth dd {
  font-size: clamp(24px, 2.5vw, 36px);
  font-weight: 700;
  margin: 0;
  line-height: 1.4;
  font-variant-numeric: tabular-nums;
}
.growth p,
.growth small,
.gr-plot {
  margin: 6px 0 0;
  color: #62766f;
  font-size: 13px;
  font-weight: 400;
}
.growth header p,
.growth dd small,
.growth dt {
  color: #d0e9df;
}
.gr-body {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: 18px;
  align-items: stretch;
}
.gr-body section {
  min-height: 355px;
  display: flex;
  flex-direction: column;
}
.gr-score {
  margin-top: 18px;
}
.gr-score b,
.gr-topic b {
  overflow-wrap: anywhere;
}
.gr-score strong {
  font-size: 25px;
  color: #176451;
}
.gr-plot {
  position: relative;
  margin: 27px 16px 39px 48px;
  height: 138px;
  flex-grow: 0;
}
.gr-plot svg,
.gr-grid,
.gr-point {
  position: absolute;
  width: 100%;
  height: 100%;
  top: 0;
  left: 0;
  overflow: visible;
}
.gr-grid {
  border-top: 1px dashed #dae5df;
  height: 0;
}
.gr-grid span {
  position: absolute;
  right: calc(100% + 9px);
  transform: translateY(-50%);
}
.gr-point {
  width: 0;
}
.gr-point span {
  position: absolute;
  top: calc(100% + 10px);
  transform: translateX(-50%);
}
.gr-point button {
  position: absolute;
  transform: translate(-50%, -50%);
  width: 25px;
  height: 25px;
  justify-content: center;
}
.gr-point button:before {
  content: '';
  width: 11px;
  height: 11px;
  border-radius: 50%;
  border: 2px solid #22846b;
  background: white;
}
.gr-point button[aria-pressed='true']:before {
  background: #17594b;
  border-color: white;
  box-shadow: 0 0 0 5px #2489663b;
  width: 14px;
  height: 14px;
}
.gr-topic {
  margin: 14px 0 0;
}
.gr-topic b {
  flex: 1;
}
.gr-topic small {
  margin: 0;
}
.gr-topic i,
.gr-topic i span {
  display: block;
  height: 6px;
  background: #edf1ed;
  border-radius: 10px;
}
.gr-topic i {
  margin-top: 6px;
}
.gr-links {
  margin-top: auto;
  padding-top: 12px;
}
.gr-empty {
  margin: auto;
  text-align: center;
  padding: 24px 0;
  color: #61766e;
}
.gr-badges {
  display: grid;
  grid-template-columns: repeat(6, 1fr);
  gap: 14px;
  margin-top: 19px;
  text-align: center;
}
.gr-badges > div {
  display: flex;
  flex-direction: column;
  align-items: center;
}
.gr-badges span {
  display: grid;
  place-items: center;
  width: 54px;
  height: 54px;
  border-radius: 50%;
  background: #eef1ee;
  color: #83958f;
  box-shadow:
    inset 0 0 0 4px white,
    0 0 0 1px #dde5df;
  margin-bottom: 9px;
}
.gr-badges .earned span {
  background: linear-gradient(135deg, #fff4ce, #ebc06e);
  color: #845219;
  box-shadow:
    inset 0 0 0 4px #fff7e5,
    0 0 0 1px #eac881;
}
.gr-badges em {
  margin-top: auto;
  font-style: normal;
  color: #697972;
  font-size: 12px;
  padding-top: 6px;
}
.earned em {
  color: #906013;
}
@media (max-width: 1050px) {
  .gr-body {
    grid-template-columns: 1fr;
  }
  .gr-badges {
    grid-template-columns: repeat(3, 1fr);
  }
}
@media (max-width: 680px) {
  .growth dl {
    grid-template-columns: repeat(2, 1fr);
  }
  .growth header,
  .growth section {
    padding: 15px;
  }
  .gr-badges {
    grid-template-columns: repeat(2, 1fr);
  }
  .gr-plot {
    font-size: 11px;
    margin-left: 34px;
  }
}
</style>
