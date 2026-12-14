<script setup lang="ts">
import { themeState } from '../themes';
import LiveSignal from '../components/LiveSignal.vue';
import { computed, defineAsyncComponent, h, onMounted, onUnmounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
  ArrowRight,
  CalendarDays,
  ChartNoAxesCombined,
  ClipboardList,
  ListOrdered,
  LockKeyhole,
  LogOut,
  NotebookPen,
  RefreshCw,
  Star,
  Sprout,
  Shuffle,
} from 'lucide-vue-next';
import { request, refreshCsrf, ApiError, SessionExpiredError } from '../api';
import { APP_BRAND_ICON, APP_BRAND_NAME, APP_BRAND_WORDMARK } from '../brand';
import { clearStudentTabDrafts } from '../assessment/tabDraftStorage';
import {
  currentStudentExam,
  latestStudentScore,
  type StudentScoreCard,
  type StudentTask,
} from '../assessment/studentAssessment';
import type { CurrentUser } from '../types';
import StudentTaskBoard from '../components/StudentTaskBoard.vue';
import StudentFavoritesPanel from '../components/StudentFavoritesPanel.vue';
import StudentNotesPanel from '../components/StudentNotesPanel.vue';
import StudentSmartPractice from '../components/StudentSmartPractice.vue';
import LoginPanel from '../components/LoginPanel.vue';
import MotionNavMarker from '../components/MotionNavMarker.vue';
import { feedback } from '../uiFeedback';
import { vSwitchMotion } from '../switchMotion';
const StudentResultsPanel = defineAsyncComponent({
  loader: () => import('../components/StudentResultsPanel.vue'),
  delay: 120,
  loadingComponent: {
    render: () => h('p', { role: 'status', class: 'student-inline-empty' }, '正在加载成绩页面…'),
  },
  errorComponent: {
    render: () =>
      h('div', { role: 'alert', class: 'student-inline-empty' }, [
        '成绩页面未能加载。',
        h(
          'button',
          {
            type: 'button',
            class: 'student-outline-button',
            onClick: () => window.location.reload(),
          },
          '重新加载',
        ),
      ]),
  },
});
const StudentLeaderboard = defineAsyncComponent(
  () => import('../components/StudentLeaderboard.vue'),
);
const router = useRouter(),
  route = useRoute();
const user = ref<CurrentUser | null>(null),
  tasks = ref<StudentTask[]>([]);
const sessionChecked = ref(false);
const busy = ref(false),
  error = ref('');
const StudentGrowthPanel = defineAsyncComponent(
  () => import('../components/StudentGrowthPanel.vue'),
);
const growthView = computed(() => route.query.view === 'growth');
const resultsView = computed(() => route.query.view === 'results');
const leaderboardView = computed(() => route.query.view === 'leaderboard');
const favoritesView = computed(() => route.query.view === 'favorites');
const notesView = computed(() => route.query.view === 'notes');
const smartPracticeView = computed(() => route.query.view === 'smart-practice');
const taskView = computed(
  () =>
    !growthView.value &&
    !resultsView.value &&
    !leaderboardView.value &&
    !favoritesView.value &&
    !notesView.value &&
    !smartPracticeView.value,
);
const studyView = computed(
  () => growthView.value || favoritesView.value || notesView.value || smartPracticeView.value,
);
const availableBoards = computed(() => tasks.value.filter((task) => task.leaderboard_available));
const activeBoard = computed(() =>
  typeof route.query.publication === 'string'
    ? availableBoards.value.find((task) => task.id === route.query.publication)
    : availableBoards.value[0],
);
function switchBoard(event: Event) {
  const publication = (event.currentTarget as HTMLSelectElement).value;
  if (publication)
    void router.replace({ path: '/student', query: { view: 'leaderboard', publication } });
}
const refreshSequence = ref(0);
const now = ref(Date.now());
let clockOffset = 0;
const runningExam = computed(() => currentStudentExam(tasks.value, now.value));
const scoreReceiptKey = computed(() => `student-seen-score-v1:${user.value?.id ?? ''}`);
const seenScores = ref<string[]>([]);
const recentScore = computed(() => latestStudentScore(tasks.value, now.value, seenScores.value));
function readScoreReceipts() {
  seenScores.value = [];
  try {
    const receipts: unknown = JSON.parse(localStorage.getItem(scoreReceiptKey.value) ?? '[]');
    if (Array.isArray(receipts)) seenScores.value = receipts.filter((id) => typeof id === 'string');
  } catch {
    // Read receipts only control reminders; storage restrictions must not block the portal.
  }
}
async function openRecentScore(score: StudentScoreCard) {
  const receiptKey = scoreReceiptKey.value;
  const failure = await router.push(`/student/review/${score.attemptId}`);
  if (failure) return;
  seenScores.value = [
    score.attemptId,
    ...seenScores.value.filter((id) => id !== score.attemptId),
  ].slice(0, 100);
  try {
    localStorage.setItem(receiptKey, JSON.stringify(seenScores.value));
  } catch {
    // The result remains accessible if the browser cannot remember this reminder.
  }
}
const pageContent = computed(() =>
  growthView.value
    ? { title: '个人成长中心', description: '回顾学习记录，找到下一步值得练习的知识点。' }
    : smartPracticeView.value
      ? { title: '自主学习中心', description: '用老师开放的题目练习，按自己的节奏查漏补缺。' }
      : notesView.value
        ? { title: '我的笔记', description: '把做题时想明白的思路，留给下次复习。' }
        : favoritesView.value
          ? { title: '我的收藏', description: '把值得再做一遍的题放在一起。' }
          : resultsView.value
            ? { title: '我的成绩', description: '查看历次答卷、分数和进步。' }
            : leaderboardView.value
              ? { title: '班级测评榜', description: '查看当前这次发布的名次、姓名和分数。' }
              : { title: '学习任务', description: '继续手头的任务，也可以按自己的节奏练习。' },
);
const dayFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  month: 'long',
  day: 'numeric',
  weekday: 'long',
});
const dateCaption = computed(() => dayFormatter.format(now.value));

async function loadTasks() {
  const availableTasks = await request<StudentTask[]>('/student-assessment/publications');
  const serverTime = Date.parse(availableTasks[0]?.server_now ?? '');
  if (Number.isFinite(serverTime)) clockOffset = serverTime - Date.now();
  now.value = Date.now() + clockOffset;
  tasks.value = availableTasks;
  refreshSequence.value++;
}
async function load() {
  error.value = '';
  busy.value = true;
  try {
    await refreshCsrf();
    const account = await request<CurrentUser>('/auth/me');
    if (account.role === 'student') {
      await openStudentWorkspace(account);
    } else {
      await router.replace('/');
    }
  } catch (cause) {
    if (cause instanceof ApiError && cause.status === 401) {
      if (user.value) error.value = '登录已过期，请重新登录';
      sessionChecked.value = true;
      user.value = null;
      tasks.value = [];
    } else error.value = cause instanceof Error ? cause.message : '连接失败，请重试';
  } finally {
    busy.value = false;
  }
}
async function retryLoad() {
  await load();
  if (error.value) feedback.error(error.value);
}
async function openStudentWorkspace(account: CurrentUser) {
  error.value = '';
  user.value = account;
  sessionChecked.value = true;
  readScoreReceipts();
  try {
    await loadTasks();
  } catch (cause) {
    if (cause instanceof SessionExpiredError) return;
    error.value = '已登录，但暂时无法读取任务。';
  }
}
async function logout() {
  try {
    await request('/auth/logout', 'POST');
    clearStudentTabDrafts();
    user.value = null;
    tasks.value = [];
    seenScores.value = [];
    error.value = '';
    await router.replace('/');
    feedback.success('已退出登录');
  } catch (cause) {
    if (cause instanceof SessionExpiredError) return;
    error.value = cause instanceof Error ? cause.message : '退出失败';
    feedback.error(error.value);
  }
}
function enter(task: StudentTask, redo = false) {
  void router.push({
    path: `/student/answer/${task.id}`,
    query: { mode: task.mode, ...(redo ? { redo: '1' } : {}) },
  });
}
let clock: ReturnType<typeof setInterval> | undefined;
onMounted(() => {
  void load();
  clock = setInterval(() => {
    now.value = Date.now() + clockOffset;
  }, 1000);
});
onUnmounted(() => {
  if (clock) clearInterval(clock);
});
</script>
<template>
  <main v-if="!sessionChecked" class="student-portal student-session-check" aria-live="polite">
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-else>正在连接学生工作台…</p>
    <button v-if="error" type="button" class="student-primary" :disabled="busy" @click="retryLoad">
      重试
    </button>
  </main>
  <LoginPanel v-else-if="!user" @student-signed-in="openStudentWorkspace" />
  <main v-else class="student-portal is-workspace" :data-practice="smartPracticeView ? themeState.name : undefined">
    <aside class="student-sidebar" aria-label="学生工作台">
      <router-link to="/student" class="student-brand" :aria-label="`${APP_BRAND_NAME}学生工作台`">
        <img :src="APP_BRAND_ICON" alt="" class="student-brand-icon" width="40" height="40" />
        <span>
          <img
            :src="APP_BRAND_WORDMARK"
            alt=""
            class="student-brand-wordmark"
            width="262"
            height="60"
          />
          <small>学生工作台</small>
        </span>
      </router-link>
      <nav class="student-nav" aria-label="学生导航">
        <p class="student-nav-group">学习</p>
        <router-link to="/student" :aria-current-value="taskView ? 'page' : 'false'"
          ><ClipboardList :size="18" aria-hidden="true" />学习任务</router-link
        >
        <router-link
          :to="{ path: '/student', query: { view: 'results' } }"
          :aria-current-value="resultsView ? 'page' : 'false'"
          ><ChartNoAxesCombined :size="18" aria-hidden="true" />我的成绩</router-link
        >
        <router-link
          :to="{ path: '/student', query: { view: 'growth' } }"
          :aria-current-value="growthView ? 'page' : 'false'"
          ><Sprout :size="18" aria-hidden="true" />成长中心</router-link
        >
        <router-link
          :to="{ path: '/student', query: { view: 'leaderboard' } }"
          :aria-current-value="leaderboardView ? 'page' : 'false'"
          ><ListOrdered :size="18" aria-hidden="true" />班级测评榜</router-link
        >
        <p class="student-nav-group">复习</p>
        <router-link
          :to="{ path: '/student', query: { view: 'smart-practice' } }"
          :aria-current-value="smartPracticeView ? 'page' : 'false'"
          ><Shuffle :size="18" aria-hidden="true" />自主学习</router-link
        >
        <router-link
          :to="{ path: '/student', query: { view: 'favorites' } }"
          :aria-current-value="favoritesView ? 'page' : 'false'"
          ><Star :size="18" aria-hidden="true" />我的收藏</router-link
        >
        <router-link
          :to="{ path: '/student', query: { view: 'notes' } }"
          :aria-current-value="notesView ? 'page' : 'false'"
          ><NotebookPen :size="18" aria-hidden="true" />我的笔记</router-link
        >
        <MotionNavMarker axis="vertical" :selection="pageContent.title" />
      </nav>
      <div class="student-account">
        <span class="student-account-initial" aria-hidden="true">{{
          user.displayName.slice(0, 1) || '学'
        }}</span>
        <div class="student-account-name">
          <strong :title="user.displayName">{{ user.displayName }}</strong
          ><small>学生账号</small>
        </div>
        <button type="button" aria-label="退出登录" title="退出登录" @click="logout()">
          <LogOut :size="17" />
        </button>
      </div>
    </aside>
    <section
      v-switch-motion="pageContent.title"
      class="student-task-area"
      :class="{ 'student-depth-home': taskView }"
    >
      <div class="student-task-heading">
        <div>
          <p class="student-workspace-kicker">
            {{ taskView ? '学生工作台' : studyView && !growthView ? '复习' : '学习' }}
          </p>
          <h1>{{ pageContent.title }}</h1>
          <p class="student-view-description">{{ pageContent.description }}</p>
        </div>
        <div class="student-heading-actions">
          <span :class="{ 'student-home-date': taskView }"
            ><CalendarDays v-if="taskView || smartPracticeView" :size="15" aria-hidden="true" />{{ dateCaption }}</span
          >
          <button
            v-if="!studyView"
            type="button"
            class="student-refresh"
            :disabled="busy"
            @click="retryLoad"
          >
            <RefreshCw :size="15" />{{
              leaderboardView ? '刷新榜单' : resultsView ? '刷新成绩' : '刷新任务'
            }}
          </button>
        </div>
      </div>
      <LiveSignal />
      <p v-if="error" role="alert" class="student-error">{{ error }}</p>
      <p v-if="studyView && busy && !tasks.length" class="student-inline-empty" role="status">
        正在确认访问权限…
      </p>
      <section
        v-else-if="studyView && runningExam"
        class="student-exam-lock"
        aria-labelledby="student-exam-lock-title"
      >
        <LockKeyhole :size="21" aria-hidden="true" />
        <div>
          <h2 id="student-exam-lock-title">考试进行中</h2>
          <p>
            交卷后才能使用{{
              growthView
                ? '成长中心'
                : smartPracticeView
                  ? '自主学习'
                  : notesView
                    ? '笔记'
                    : '收藏'
            }}。现在可以继续「{{ runningExam.title }}」。
          </p>
          <button type="button" class="student-primary" @click="enter(runningExam)">
            继续考试 <ArrowRight :size="16" />
          </button>
        </div>
      </section>
      <StudentGrowthPanel v-else-if="growthView" />
      <StudentNotesPanel v-else-if="notesView" />
      <StudentFavoritesPanel v-else-if="favoritesView" />
      <StudentSmartPractice v-else-if="smartPracticeView" />
      <StudentResultsPanel
        v-else-if="resultsView"
        :tasks="tasks"
        :now="now"
        :refresh-sequence="refreshSequence"
        :exam-in-progress="!!runningExam"
        @open="enter"
      />
      <div v-else-if="leaderboardView">
        <div v-if="availableBoards.length" class="student-board-select">
          <label for="student-board-publication">切换测评</label>
          <select
            id="student-board-publication"
            :value="activeBoard?.id ?? ''"
            @change="switchBoard"
          >
            <option v-if="!activeBoard" value="" disabled>选择已开放的测评</option>
            <option v-for="task in availableBoards" :key="task.id" :value="task.id">
              {{ task.title }} · {{ task.class_name }}
            </option>
          </select>
        </div>
        <StudentLeaderboard
          v-if="activeBoard"
          :key="activeBoard.id"
          :publication-id="activeBoard.id"
          :refresh-sequence="refreshSequence"
        />
        <p v-else class="student-inline-empty" role="status">
          {{
            busy
              ? '正在读取开放的榜单…'
              : '暂无可查看的实名榜单。教师开启且本次交卷成绩公开后，会在这里显示。'
          }}
          <RouterLink
            v-if="!busy"
            class="student-text-action"
            :to="{ path: '/student', query: { view: 'results' } }"
            >查看自己的成绩和名次</RouterLink
          >
        </p>
      </div>
      <p v-else-if="busy && !tasks.length" class="student-inline-empty" role="status">
        正在读取任务…
      </p>
      <StudentTaskBoard
        v-else-if="!error || tasks.length"
        :tasks="tasks"
        :now="now"
        :running-exam="!!runningExam"
        :recent-score="recentScore"
        @open="enter"
        @open-score="openRecentScore"
      />
    </section>
  </main>
</template>
<style scoped src="./StudentAssessmentPortal.css"></style>
