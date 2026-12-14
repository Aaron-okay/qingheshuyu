<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { practiceFocus } from '../assessment/studyPlan';
import { useRouter } from 'vue-router';
import {
  ArrowRight,
  RefreshCw,
  History,
  NotebookPen,
  ChevronRight,
  ListChecks,
  Compass,
  CalendarDays,
  BookOpenCheck,
  Bookmark,
  Timer,
} from 'lucide-vue-next';
import { request, SessionExpiredError } from '../api';
import { assessmentTime } from '../assessment/managementTypes';
import type { QuestionAvailability } from '../assessment/questionAvailability';
import {
  smartPracticeGuidance,
  type SmartPracticeSourceState,
} from '../assessment/smartPracticeGuidance';

const router = useRouter();
const levels = ['不限', '1 级', '2 级', '3 级', '4 级', '5 级'];
const icons = [ListChecks, Compass, CalendarDays, BookOpenCheck, Bookmark, Timer];
const modes = [
  ['free', '自由组题', '先选练习范围，再定题型和题量。难度从 1 级到 5 级逐步提高。'],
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
  if (loading.value) return '正在准备练习';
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
  <div class="study-book">
    <section class="practice-frame" aria-label="练习设置">
      <div v-if="!data.activeAttemptId" class="track-picker" role="group" aria-label="练习方式">
        <button
          v-for="(m, i) in modes"
          :key="m[0]"
          :disabled="loading || busy"
          :aria-pressed="track === m[0]"
          @click="switchMode(m[0])"
        >
          <component :is="icons[i]" :size="18" aria-hidden="true" />{{ m[1] }}
        </button>
      </div>
      <div v-if="!loading && !error && !data.activeAttemptId" class="scope">
        <p>{{ current[2] }}</p>
        <div class="filters">
          <label v-if="chapter || data.chapters?.length"
            >章节
            <select
              aria-label="练习章节"
              v-model="chapter"
              :disabled="busy"
              @change="switchMode(track)"
            >
              <option value="">全部章节</option>
              <option v-for="ch in data.chapters" :key="ch" :value="ch">{{ ch }}</option>
            </select>
          </label>
          <label v-if="data.topics?.length"
            >知识点
            <select v-model="focus" aria-label="专项知识点" :disabled="busy" @change="selectFocus">
              <option value="">全部知识点</option>
              <option v-for="t in data.topics" :key="t.label" :value="t.label">
                {{ t.label }} · {{ t.rows.reduce((n, r) => n + r.count, 0) }} 题
              </option>
            </select>
          </label>
        </div>
      </div>
      <h2
        class="practice-workspace-title"
        :class="{ sr: !emptySource && !data.activeAttemptId && !error && !loading }"
        role="status"
      >
        {{ workspaceTitle }}
      </h2>
      <p v-if="loading" class="message">正在读取练习…</p>
      <div v-else-if="error" class="message">
        <p role="alert">{{ error }}</p>
        <button @click="load">重新加载</button>
      </div>
      <div v-else-if="data.activeAttemptId" class="message">
        <p>上次练习还没有交卷，接着完成剩下的题目吧。</p>
        <router-link class="action" :to="'/student/practice/' + data.activeAttemptId"
          >继续练习 <ArrowRight :size="18"
        /></router-link>
      </div>
      <div v-else-if="emptySource" class="message">
        <p v-if="track === 'wrong'">当前范围没有可重练的错题。可以换个章节，或试试每日一练。</p>
        <p v-else-if="track === 'favorite'">
          这里仅展示仍可练习的收藏题。答题时点收藏，就能留到下次练习。
        </p>
        <p v-else-if="track !== 'free' || chapter">换个章节或回到自由组题，看看其他可用题目。</p>
        <p v-else-if="data.sourceState === 'no_assigned_practice'">
          请老师为本班开放题目。已结束且开放分数和解析的常规练习也可以作为题源。
        </p>
        <p v-else>{{ guidance.description }}</p>
        <button
          v-if="track !== 'free' || chapter"
          @click="
            chapter = '';
            switchMode('free');
          "
        >
          返回全部题目
        </button>
        <router-link v-else to="/student">查看学习任务</router-link>
        <button @click="load"><RefreshCw :size="15" /> 刷新题源</button>
      </div>
      <form v-else class="practice-form" @submit.prevent="start">
        <p v-if="notice" role="status">{{ notice }}</p>
        <fieldset :disabled="busy">
          <div class="line">
            <span id="type-heading">题型</span>
            <div role="group" aria-labelledby="type-heading" class="choices">
              <label v-for="type in questionTypes" :key="type.value"
                ><input v-model="types" type="checkbox" :value="type.value" />{{
                  type.label
                }}</label
              >
            </div>
          </div>
          <div class="line">
            <span id="difficulty-heading">难度</span>
            <div role="group" aria-labelledby="difficulty-heading" class="levels">
              <button
                v-for="(name, i) in levels"
                type="button"
                :key="name"
                :aria-pressed="difficulty === i"
                @click="difficulty = i"
              >
                {{ name }}
              </button>
            </div>
          </div>
          <div class="line">
            <label for="free-practice-count">题量</label>
            <div class="quantities">
              <input
                type="number"
                v-model.number="count"
                id="free-practice-count"
                required
                min="1"
                max="50"
              />
              <span>道</span>
              <button
                type="button"
                v-for="n in [5, 10, 20]"
                :key="n"
                :disabled="n > guidance.available"
                :aria-pressed="count === n"
                @click="count = n"
              >
                {{ n }} 道
              </button>
            </div>
          </div>
          <div v-if="track === 'mock'" class="line">
            <label for="minutes">时长</label>
            <div class="quantities">
              <input
                id="minutes"
                aria-label="模拟时长（分钟）"
                v-model.number="minutes"
                type="number"
                min="1"
                max="120"
                required
              />分钟
            </div>
          </div>
        </fieldset>
        <div class="submit-row">
          <div role="status">
            <strong :class="{ warn: !canStart && !busy }">{{
              validCount ? guidance.title : '请填写 1 至 50 的整数'
            }}</strong>
            <p v-if="guidance.description">{{ guidance.description }}</p>
            <div class="fix">
              <button v-if="guidance.canReduce" type="button" @click="count = guidance.available">
                改为 {{ guidance.available }} 道
              </button>
              <button v-if="guidance.canRelax" type="button" @click="difficulty = 0">
                不限难度
              </button>
              <button v-if="guidance.canReset" type="button" @click="resetFilters">
                重选全部题型与难度
              </button>
            </div>
          </div>
          <button type="submit" class="action" :disabled="!canStart">
            {{ busy ? '正在准备…' : '开始练习' }}<ArrowRight :size="18" />
          </button>
        </div>
        <p v-if="startError" class="warn" role="alert">
          {{ startError }} <button type="button" :disabled="busy" @click="load">刷新题量</button>
        </p>
      </form>
      <footer>自主练习不计入班级成绩和排名。交卷后可查看分数和解析。</footer>
    </section>
    <aside aria-labelledby="log-heading">
      <header>
        <History :size="19" />
        <h2 id="log-heading">练习记录</h2>
        <span>最近 20 次</span>
      </header>
      <p v-if="loading && !data.history.length">正在读取…</p>
      <p v-else-if="error">暂时无法读取，请稍后重试。</p>
      <div v-else-if="!data.history.length" class="blank">
        <NotebookPen :size="42" :stroke-width="1.35" /><strong>还没有练习记录</strong>
        <p>第一次交卷后，就能在这里回看答卷和解析。</p>
      </div>
      <template v-else>
        <ol>
          <li v-for="item in data.history" :key="item.id">
            <router-link
              :to="{ path: '/student/review/' + item.id, query: { from: 'smart-practice' } }"
              :aria-label="
                assessmentTime(item.submittedAt) + '，' + item.totalScore + ' 分，查看解析'
              "
            >
              <span
                >{{ assessmentTime(item.submittedAt)
                }}<small>{{ item.questionCount }} 道题</small></span
              >
              <span
                ><b>{{ item.totalScore }}</b> / {{ item.maximumScore }} 分</span
              >
              <ChevronRight :size="16" aria-hidden="true" />
            </router-link>
          </li>
        </ol>
        <p>点击记录查看解析</p>
      </template>
    </aside>
  </div>
</template>
<style scoped src="./PracticeStudio.css"></style>
