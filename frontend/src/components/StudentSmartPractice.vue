<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { practiceFocus } from '../assessment/studyPlan';
import { useRouter } from 'vue-router';
import {
  ArrowRight,
  BookOpen,
  CircleAlert,
  Clock3,
  History,
  RefreshCw,
  Shuffle,
} from 'lucide-vue-next';
import { request, SessionExpiredError } from '../api';
import { assessmentTime } from '../assessment/managementTypes';
import type { QuestionAvailability } from '../assessment/questionAvailability';
import {
  smartPracticeGuidance,
  type SmartPracticeSourceState,
} from '../assessment/smartPracticeGuidance';

const router = useRouter();
const modes = [
  ['free', '自由组题', '按章节、知识点、难度和题型选择。'],
  ['recommend', '智能推荐', '优先最近错题和薄弱知识点，再补充新题，最多 10 题。'],
  ['daily', '每日一练', '按北京时间每日更新，在当前章节选出最多 5 题。'],
  ['wrong', '错题重练', '重练最近 3000 条可用作答记录里最后一次未答对的题。'],
  ['favorite', '收藏练习', '只抽取仍在可练范围内的已收藏原题。'],
  ['mock', '限时模拟', '模拟考试倒计时，到时自动交卷，不计入正式考试。'],
];
const track = ref('free'),
  chapter = ref(''),
  minutes = ref(20);
const current = computed(() => modes.find((m) => m[0] === track.value)!);
function switchMode(value: string) {
  if (loading.value || busy.value) return;
  track.value = value;
  focus.value = '';
  notice.value = '';
  count.value = 5;
  resetFilters();
  void load();
}
const questionTypes = [
  { value: 'single', label: '单选题' },
  { value: 'judgment', label: '判断题' },
  { value: 'ordering', label: '排序题' },
];
const count = ref<number | ''>(5);
const types = ref(['single', 'judgment']);
const difficulty = ref(0);
const busy = ref(false);
const loading = ref(true);
const error = ref('');
const startError = ref('');
interface PracticeHistory {
  activeAttemptId: string | null;
  chapters?: string[];
  availability?: QuestionAvailability[];
  topics?: { label: string; rows: QuestionAvailability[] }[];
  sourceState?: SmartPracticeSourceState;
  history: {
    id: string;
    submittedAt: string;
    totalScore: number;
    maximumScore: number;
    questionCount: number;
  }[];
}
const data = ref<PracticeHistory>({ activeAttemptId: null, history: [] });
const focus = ref(''),
  notice = ref('');
const focused = computed(() => data.value.topics?.find((t) => t.label === focus.value));
function selectFocus() {
  notice.value = '';
  if (!focused.value) return;
  resetFilters();
  count.value = Math.min(
    5,
    focused.value.rows.reduce((n, r) => n + r.count, 0),
  );
}
const allTypes = questionTypes.map(({ value }) => value);
const guidance = computed(() =>
  smartPracticeGuidance(
    focused.value?.rows ?? data.value.availability ?? [],
    types.value,
    allTypes,
    difficulty.value,
    count.value,
    data.value.sourceState,
  ),
);
const validCount = computed(
  () =>
    typeof count.value === 'number' &&
    Number.isInteger(count.value) &&
    count.value >= 1 &&
    count.value <= 50,
);
const canStart = computed(
  () =>
    validCount.value &&
    guidance.value.available >= Number(count.value) &&
    !loading.value &&
    !error.value &&
    !busy.value,
);
const emptySource = computed(
  () => !loading.value && !data.value.activeAttemptId && !error.value && !guidance.value.total,
);
const workspaceTitle = computed(() => {
  if (loading.value) return '智能出题';
  if (data.value.activeAttemptId) return '继续上次练习';
  if (error.value) return '暂时无法读取练习';
  if (!emptySource.value) return current.value[1];
  if (track.value !== 'free' || chapter.value) return '当前范围暂无匹配题目';
  return data.value.sourceState === 'no_assigned_practice'
    ? '还没有可用题目'
    : guidance.value.title;
});
function resetFilters() {
  types.value = [...allTypes];
  difficulty.value = 0;
}
async function load() {
  loading.value = true;
  error.value = '';
  startError.value = '';
  try {
    const params = new URLSearchParams({ track: track.value, chapter: chapter.value });
    data.value = await request('/student-assessment/smart-practice?' + params);
    const total = (data.value.availability || []).reduce((n, q) => n + q.count, 0);
    if (total && track.value !== 'free') {
      resetFilters();
      count.value = Math.min(total, track.value === 'mock' ? 20 : track.value === 'daily' ? 5 : 10);
    }
    const wanted = practiceFocus.value || focus.value;
    practiceFocus.value = '';
    if (wanted && !data.value.activeAttemptId) {
      focus.value = wanted;
      if (!focused.value) {
        notice.value = '「' + wanted + '」暂无开放题目，请选择其他知识点或返回成长中心复盘。';
        focus.value = '';
        count.value = '';
      } else selectFocus();
    }
  } catch (cause) {
    if (!(cause instanceof SessionExpiredError))
      error.value = cause instanceof Error ? cause.message : '暂时无法读取智能练习。';
  } finally {
    loading.value = false;
  }
}
async function start() {
  if (!canStart.value) return;
  busy.value = true;
  startError.value = '';
  try {
    const { id } = await request<{ id: string }>('/student-assessment/smart-practice', 'POST', {
      track: track.value,
      chapter: chapter.value,
      minutes: minutes.value,
      topic: focus.value,
      count: count.value,
      types: types.value,
      difficulty: difficulty.value || undefined,
    });
    await router.push(`/student/practice/${id}`);
  } catch (cause) {
    if (!(cause instanceof SessionExpiredError))
      startError.value = cause instanceof Error ? cause.message : '暂时无法开始练习。';
  } finally {
    busy.value = false;
  }
}
onMounted(() => {
  void load();
});
</script>

<template>
  <section class="track-picker" v-if="!data.activeAttemptId">
    <div role="group" aria-label="练习方式">
      <button
        v-for="m in modes"
        :key="m[0]"
        :disabled="loading || busy"
        :aria-pressed="track === m[0]"
        @click="switchMode(m[0])"
      >
        {{ m[1] }}
      </button>
    </div>
    <p>{{ current[2] }}</p>
    <select
      v-if="chapter || data.chapters?.length"
      aria-label="练习章节"
      v-model="chapter"
      :disabled="busy || loading"
      @change="switchMode(track)"
    >
      <option value="">全部章节</option>
      <option v-for="ch in data.chapters" :key="ch" :value="ch">{{ ch }}</option>
    </select>
  </section>
  <div class="free-practice-grid">
    <div class="practice-frame">
      <section
        class="practice-card free-practice-setup"
        aria-labelledby="free-practice-title"
        :data-state="emptySource ? 'waiting' : error ? 'error' : 'normal'"
      >
        <p class="practice-kicker">
          <CircleAlert v-if="error" :size="19" aria-hidden="true" />
          <Clock3 v-else-if="emptySource" :size="19" aria-hidden="true" />
          <BookOpen v-else :size="19" aria-hidden="true" />
          {{ emptySource ? '暂时不能出题' : error ? '题源加载失败' : '智能出题' }}
        </p>
        <h2 id="free-practice-title" class="practice-workspace-title">{{ workspaceTitle }}</h2>
        <p v-if="loading" class="practice-hint" role="status">正在读取练习状态…</p>
        <div v-else-if="data.activeAttemptId" class="active-practice">
          <p class="practice-lede">上一次练习还没交卷，可以接着做。</p>
          <router-link class="practice-action" :to="`/student/practice/${data.activeAttemptId}`">
            继续练习 <ArrowRight :size="17" />
          </router-link>
        </div>
        <div v-else-if="error" class="practice-source">
          <p class="practice-lede practice-source-error" role="alert">{{ error }}</p>
          <button class="practice-source-action" type="button" @click="load">
            重试 <RefreshCw :size="18" aria-hidden="true" />
          </button>
        </div>
        <div v-else-if="emptySource" class="practice-source">
          <p v-if="track !== 'free' || chapter" class="practice-lede">
            此范围暂无可练题目，请尝试自由组题或切换章节。
          </p>
          <p
            v-else-if="data.sourceState === 'no_assigned_practice'"
            class="practice-lede"
            role="status"
          >
            <strong>请老师开放自主学习题目，或发布普通练习。</strong>
            练习结束并开放分数和解析后，你就可以在这里出题。
          </p>
          <p v-else class="practice-lede" role="status">{{ guidance.description }}</p>
          <div class="practice-guide-actions">
            <router-link class="practice-source-action" :to="{ path: '/student' }">
              查看学习任务 <ArrowRight :size="19" aria-hidden="true" />
            </router-link>
            <button type="button" class="practice-source-action is-secondary" @click="load">
              <RefreshCw :size="17" aria-hidden="true" />刷新题源
            </button>
          </div>
        </div>
        <form v-else class="practice-form" @submit.prevent="start">
          <label v-if="track === 'mock'"
            >模拟时长（分钟）<input
              v-model.number="minutes"
              type="number"
              min="1"
              max="120"
              required
          /></label>
          <p v-if="notice" role="status">{{ notice }}</p>
          <label v-if="data.topics?.length"
            >专项知识点
            <select v-model="focus" aria-label="专项知识点" @change="selectFocus">
              <option value="">全部可用题目</option>
              <option v-for="t in data.topics" :key="t.label" :value="t.label">
                {{ t.label }} · {{ t.rows.reduce((n, r) => n + r.count, 0) }} 题
              </option>
            </select></label
          >
          <div class="practice-form-pair">
            <label for="free-practice-count"
              >题目数量
              <input
                id="free-practice-count"
                v-model.number="count"
                type="number"
                min="1"
                max="50"
                required
              />
            </label>
            <label for="free-practice-difficulty"
              >难度
              <select id="free-practice-difficulty" v-model="difficulty">
                <option :value="0">不限难度</option>
                <option v-for="level in 5" :key="level" :value="level">
                  {{ level }}{{ level === 5 ? ' · 最难' : '' }}
                </option>
              </select>
            </label>
          </div>
          <fieldset>
            <legend>题型（可多选）</legend>
            <label v-for="type in questionTypes" :key="type.value">
              <input v-model="types" type="checkbox" :value="type.value" />{{ type.label }}
            </label>
          </fieldset>
          <div
            class="practice-availability practice-guidance"
            :class="{ 'is-short': !canStart && !busy }"
          >
            <div role="status">
              <strong class="practice-availability-title">{{ guidance.title }}</strong>
              <p v-if="guidance.description">{{ guidance.description }}</p>
            </div>
            <div
              class="practice-guide-actions"
              v-if="guidance.canReduce || guidance.canRelax || guidance.canReset"
            >
              <button v-if="guidance.canReduce" type="button" @click="count = guidance.available">
                改为 {{ guidance.available }} 道
              </button>
              <button v-if="guidance.canRelax" type="button" @click="difficulty = 0">
                不限难度
              </button>
              <button v-if="guidance.canReset" type="button" @click="resetFilters">
                放宽全部筛选
              </button>
            </div>
          </div>
          <p class="practice-hint">
            题源来自教师为本班开放的题目，以及已分配、已结束并开放分数和解析的常规练习。考试关联题目不参与新抽题。
          </p>
          <button type="submit" class="practice-action" :disabled="!canStart">
            <Shuffle :size="17" aria-hidden="true" />{{ busy ? '正在抽题…' : '开始练习' }}
          </button>
          <p v-if="startError" class="practice-error" role="alert">
            {{ startError }}
            <button type="button" :disabled="busy" @click="load">刷新可用题量</button>
          </p>
        </form>
        <footer class="practice-policy">
          <strong>不计入班级成绩和排名</strong><span>交卷后可查看分数和解析。</span>
        </footer>
      </section>
    </div>
    <div class="practice-frame">
      <section class="practice-card free-practice-history" aria-labelledby="free-practice-history">
        <header class="practice-record-heading">
          <div>
            <History :size="23" aria-hidden="true" />
            <h2 id="free-practice-history">练习记录</h2>
          </div>
          <span>最近 20 次</span>
        </header>
        <p v-if="loading" class="practice-hint">正在读取练习记录…</p>
        <div v-else-if="error" class="practice-history-empty">
          <h3>暂时无法读取记录</h3>
          <p>重试后可查看已提交的练习。</p>
        </div>
        <div v-else-if="!data.history.length" class="practice-history-empty">
          <h3>暂时还没有练习记录</h3>
          <p>第一次交卷后，分数和解析会出现在这里。</p>
        </div>
        <ul v-if="data.history.length">
          <li v-for="item in data.history" :key="item.id">
            <router-link
              :to="{ path: `/student/review/${item.id}`, query: { from: 'smart-practice' } }"
            >
              <span
                >{{ assessmentTime(item.submittedAt)
                }}<small>{{ item.questionCount }} 道题</small></span
              >
              <strong
                >{{ item.totalScore }} <small>/ {{ item.maximumScore }} 分</small></strong
              >
              <span class="practice-history-review"
                >看解析 <ArrowRight :size="16" aria-hidden="true"
              /></span>
            </router-link>
          </li>
        </ul>
      </section>
    </div>
  </div>
</template>

<style scoped>
.free-practice-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.65fr) minmax(0, 1fr);
  gap: clamp(1rem, 2vw, 1.65rem);
  align-items: start;
  color: #20332b;
}
.free-practice-grid:has([data-state='waiting']):has(.practice-history-empty) {
  align-items: stretch;
}
.practice-frame {
  position: relative;
  isolation: isolate;
  display: grid;
  min-width: 0;
}
.practice-card {
  position: relative;
  min-width: 0;
  padding: clamp(1.5rem, 2.75vw, 2.75rem);
  border: 1px solid #d8dfd4;
  border-radius: 1.25rem;
  background: #fffefa;
  box-shadow: 0 8px 28px #245e4810;
}
.free-practice-setup {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  background: #fffcf4;
  border-color: #e1dacb;
}
.free-practice-setup[data-state='error'] .practice-kicker {
  color: #853f35;
}
.practice-kicker {
  display: inline-flex;
  align-items: center;
  gap: 0.5rem;
  margin: 0 0 0.8rem;
  color: #5b4d37;
  font-size: 1rem;
  font-weight: 650;
  line-height: 1.4;
}
.free-practice-setup > .practice-workspace-title {
  margin: 0;
  max-width: 100%;
  color: #23332a;
  font-size: clamp(2rem, 3vw, 2.6rem);
  font-weight: 700;
  letter-spacing: -0.035em;
  line-height: 1.17;
  text-wrap: balance;
  overflow-wrap: anywhere;
}
.practice-card :is(button, a, input, select):focus-visible {
  outline: 2px solid #3a6d57;
  outline-offset: 0.2rem;
}
.practice-source,
.active-practice {
  margin-top: 1rem;
  width: 100%;
}
.practice-lede {
  margin: 0;
  max-width: 31em;
  color: #454b40;
  font-size: clamp(1.285rem, 1.45vw, 1.42rem);
  font-weight: 400;
  line-height: 1.66;
  overflow-wrap: anywhere;
}
.practice-lede strong {
  color: #29372b;
  font-weight: 700;
}
.practice-source-error {
  color: #853f35;
}
.practice-guide-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.65rem;
}
.practice-source > .practice-guide-actions,
.active-practice > .practice-action,
.practice-source > .practice-source-action {
  margin-top: 1.35rem;
}
.practice-action,
.practice-source-action {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 0.55rem;
  padding: 0.65rem 1rem;
  min-height: 2.95rem;
  border: 1px solid #294c3a;
  border-radius: 0.62rem;
  background: #294c3a;
  color: #fffefa;
  font: inherit;
  font-size: 1.145rem;
  font-weight: 650;
  line-height: 1.3;
  text-align: center;
  text-decoration: none;
  cursor: pointer;
}
.practice-action:hover:not(:disabled),
.practice-source-action:hover {
  background: #1c392b;
  border-color: #1c392b;
}
.practice-action:active:not(:disabled),
.practice-source-action:active {
  background: #142c21;
}
.practice-action:disabled {
  opacity: 0.53;
  cursor: default;
}
.practice-source-action.is-secondary {
  background: transparent;
  border-color: #c9c4b6;
  color: #394c3f;
}
.practice-source-action.is-secondary:hover {
  background: #f1ece0;
  border-color: #a6ab96;
}
.practice-source-action.is-secondary:active {
  background: #e9e3d4;
}
.practice-policy {
  display: flex;
  flex-wrap: wrap;
  gap: 0.2rem 0.75rem;
  width: 100%;
  margin-top: 1.8rem;
  padding-top: 1rem;
  border-top: 1px solid #e4dfd2;
  color: #4b584c;
  font-size: 1.12rem;
  line-height: 1.48;
}
.practice-policy strong {
  color: #2c4739;
  font-weight: 700;
}
.practice-hint {
  color: #49584e;
  font-size: 1rem;
  line-height: 1.56;
}
.practice-form {
  width: 100%;
  margin-top: 1.35rem;
}
.practice-form-pair {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0.75rem;
}
.practice-form-pair label {
  display: grid;
  gap: 0.45rem;
  font-size: 1.06rem;
  font-weight: 650;
}
.practice-form-pair :is(input, select) {
  min-width: 0;
  width: 100%;
  min-height: 2.75rem;
  padding: 0.48rem 0.66rem;
  border: 1px solid #bacbbf;
  border-radius: 0.56rem;
  background: #fffefa;
  color: inherit;
  font: inherit;
  font-weight: 400;
}
.practice-form fieldset {
  display: flex;
  flex-wrap: wrap;
  gap: 0.55rem;
  padding: 0;
  margin: 1.1rem 0 0;
  border: none;
}
.practice-form legend {
  font-size: 1.06rem;
  font-weight: 650;
  padding: 0;
  margin-bottom: 0.55rem;
}
.practice-form fieldset label {
  display: inline-flex;
  align-items: center;
  gap: 0.45rem;
  padding: 0.45rem 0.68rem;
  border: 1px solid #cddfd7;
  border-radius: 0.48rem;
  background: #fffefa;
  font-size: 1rem;
  cursor: pointer;
}
.practice-form fieldset input {
  accent-color: #25664f;
}
.practice-availability {
  display: grid;
  gap: 0.35rem;
  margin-top: 1rem;
  padding: 0.8rem 0.95rem;
  border: 1px solid #dbe7dc;
  border-radius: 0.7rem;
  background: #edf5ef;
  color: #275540;
  font-size: 1rem;
}
.practice-availability.is-short {
  background: #f8f0df;
  border-color: #ecdfc6;
  color: #62461f;
}
.practice-availability-title {
  font-size: 1.12rem;
  font-weight: 650;
}
.practice-availability p {
  margin: 0.25rem 0 0;
  line-height: 1.55;
}
.practice-availability button,
.practice-error button {
  color: inherit;
  font: inherit;
  background: transparent;
  border: none;
  cursor: pointer;
  text-decoration: underline;
  padding: 0.25rem 0;
  text-underline-offset: 3px;
}
.practice-error {
  font-size: 1rem;
  color: #8d4135;
  margin-bottom: 0;
}
.practice-record-heading,
.practice-record-heading > div {
  display: flex;
  align-items: center;
  gap: 0.55rem;
}
.practice-record-heading {
  justify-content: space-between;
  flex-wrap: wrap;
}
.practice-record-heading svg {
  color: #607567;
  flex: 0 0 auto;
}
.practice-record-heading h2 {
  margin: 0;
  font-size: clamp(1.5rem, 2vw, 1.9rem);
  line-height: 1.24;
  letter-spacing: -0.016em;
  font-weight: 700;
}
.practice-record-heading > span {
  color: #566457;
  font-size: 0.94rem;
  line-height: 1.5;
}
.practice-history-empty {
  margin-top: 1.2rem;
  padding-top: 1.15rem;
  border-top: 1px solid #e1e5d9;
}
.practice-history-empty h3 {
  margin: 0;
  font-size: 1.24rem;
  font-weight: 670;
  line-height: 1.4;
}
.practice-history-empty p {
  margin: 0.45rem 0 0;
  color: #4b594e;
  font-size: 1.215rem;
  line-height: 1.6;
}
.free-practice-history ul {
  padding: 0;
  margin: 1rem 0 0;
  list-style: none;
  border-top: 1px solid #e1e5d9;
}
.free-practice-history li + li {
  border-top: 1px solid #e1e5d9;
}
.free-practice-history a {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 0.65rem;
  padding: 0.72rem 0.15rem;
  color: inherit;
  text-decoration: none;
}
.free-practice-history a:hover {
  color: #2b654e;
}
.free-practice-history a > strong {
  font-size: 1.19rem;
  font-variant-numeric: tabular-nums;
}
.free-practice-history small {
  color: #4b594e;
  font-weight: 400;
  font-size: 0.88rem;
}
.free-practice-history span small {
  display: block;
}
.practice-history-review {
  display: inline-flex;
  align-items: center;
  gap: 0.2rem;
  font-size: 0.94rem;
  font-weight: 650;
  white-space: nowrap;
}
@media (hover: hover) and (pointer: fine) and (prefers-reduced-motion: no-preference) {
  .practice-frame > .practice-card {
    transition: transform 220ms cubic-bezier(0.2, 0.7, 0.35, 1);
  }
  .practice-frame::before {
    content: '';
    position: absolute;
    inset: 4px 7px 0;
    z-index: -1;
    pointer-events: none;
    border-radius: 1.25rem;
    box-shadow:
      0 16px 30px #254f3d31,
      0 5px 10px #254f3d18;
    opacity: 0;
    transition: opacity 220ms ease;
  }
  .practice-frame:hover {
    z-index: 1;
  }
  .practice-frame:hover > .practice-card:not(:has(input:focus, select:focus)) {
    transform: perspective(1000px) translate3d(0, -4px, 9px) rotateX(1.4deg) rotateY(-0.65deg);
    transition-duration: 160ms;
  }
  .practice-frame:hover:not(:has(input:focus, select:focus))::before {
    opacity: 1;
    transition-duration: 160ms;
  }
}
@media (max-width: 920px) {
  .free-practice-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>

<style scoped>
.track-picker {
  border: 1px solid #d4e6e2;
  background: #fff;
  border-radius: 18px;
  padding: 16px;
  margin-bottom: 16px;
  color: #224c49;
}
.track-picker div {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.track-picker button,
.track-picker select {
  padding: 10px 14px;
  border-radius: 12px;
  background: #eff6f5;
  color: inherit;
  border: 0;
  cursor: pointer;
  font: inherit;
  max-width: 100%;
}
.track-picker button[aria-pressed='true'] {
  background: #175b58;
  color: white;
}
.track-picker p {
  font-size: 14px;
  margin: 10px 0;
}
</style>
