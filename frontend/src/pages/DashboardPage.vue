<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import {
  Armchair,
  ClipboardCheck,
  BookOpen,
  Users,
  Clock3,
  ArrowRight,
  CalendarDays,
  Check,
  ChevronRight,
  Circle,
  Plus,
} from 'lucide-vue-next';
import { request, runAction } from '../api';
import { appState, termClasses } from '../store';
import { dateString, clockTime, statusLabel } from '../utils';
import type { Lesson, Followup, SetupProgress, Seating, Student } from '../types';
import NewLessonDialog from '../components/NewLessonDialog.vue';
import AssessmentGuideBanner from '../components/AssessmentGuideBanner.vue';
import ClassLectureReview from '../components/ClassLectureReview.vue';
import { useAssessmentGuide } from '../assessment/useAssessmentGuide';
import { assessmentGuideTab } from '../assessment/assessmentGuide';
const { progress: assessmentGuide, showSpotlight } = useAssessmentGuide();
const lessons = ref<Lesson[]>([]),
  tomorrowLessons = ref<Lesson[]>([]),
  tasks = ref<Followup[]>([]);
const selectedLessonId = ref(''),
  newLesson = ref(false),
  busy = ref(false),
  loading = ref(true);
const seating = ref<Seating | null>(null),
  roster = ref<Student[]>([]),
  readinessLoading = ref(false),
  router = useRouter();
const today = dateString();
function openAssessmentGuide() {
  const tab = assessmentGuideTab(assessmentGuide.value?.step);
  showSpotlight();
  void router.push(tab === 'publications' ? '/assessment?tab=publications' : '/assessment');
}
const tomorrow = dateString(new Date(new Date(today + 'T12:00:00+08:00').getTime() + 86400000));
const currentWeekday = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  weekday: 'short',
}).format(new Date(today + 'T12:00:00+08:00'));
const currentDateLabel = `${Number(today.slice(5, 7))}月${Number(today.slice(8, 10))}日 · ${currentWeekday}`;
const setupProgress = ref<SetupProgress | null>(null);
const availableLessons = computed(() =>
  lessons.value.filter((lesson) => lesson.status !== 'cancelled'),
);
const selectedLesson = computed(
  () =>
    availableLessons.value.find((lesson) => lesson.id === selectedLessonId.value) ||
    availableLessons.value[0],
);
const otherLessons = computed(() =>
  availableLessons.value.filter((lesson) => lesson.id !== selectedLesson.value?.id),
);
const showingTomorrow = computed(
  () => !otherLessons.value.length && !!tomorrowLessons.value.length,
);
const displayedLessons = computed(() =>
  showingTomorrow.value ? tomorrowLessons.value : availableLessons.value,
);
const selectedClass = computed(() =>
  termClasses.value.find((schoolClass) => schoolClass.id === selectedLesson.value?.class_id),
);
const pendingTasks = computed(() =>
  tasks.value.filter((task) => ['pending_confirmation', 'todo', 'submitted'].includes(task.status)),
);
const rosterReady = computed(() => !!selectedClass.value?.student_count);
const faultCount = computed(
  () =>
    seating.value?.items.filter((item) => item.kind === 'seat' && item.fault_status === 'fault')
      .length ?? 0,
);
const seatingReady = computed(
  () =>
    selectedLesson.value?.venue === 'classroom' ||
    (seating.value?.plan?.status === 'published' &&
      seating.value.plan.layout_version_id === seating.value.layout?.id &&
      seating.value.assignments.length === roster.value.length &&
      seating.value.assignments.every((a) =>
        seating.value!.items.some(
          (i) => i.id === a.layout_item_id && i.usable && i.fault_status !== 'fault',
        ),
      ) &&
      roster.value.every((student) =>
        seating.value!.assignments.some((assignment) => assignment.student_id === student.id),
      ) &&
      rosterReady.value),
);
let readinessRequest = 0;
async function loadReadiness() {
  const requestNumber = ++readinessRequest;
  seating.value = null;
  roster.value = [];
  readinessLoading.value = false;
  const lesson = selectedLesson.value;
  if (!lesson?.room_id || lesson.venue === 'classroom') return;
  readinessLoading.value = true;
  await runAction(async () => {
    const [currentSeating, currentRoster] = await Promise.all([
      request<Seating>(`/classes/${lesson.class_id}/seating?roomId=${lesson.room_id}`),
      request<Student[]>(`/classes/${lesson.class_id}/students`),
    ]);
    if (requestNumber === readinessRequest) {
      seating.value = currentSeating;
      roster.value = currentRoster;
    }
  });
  if (requestNumber === readinessRequest) readinessLoading.value = false;
}
watch(() => selectedLesson.value?.id, loadReadiness);
async function load() {
  loading.value = true;
  await runAction(async () => {
    const result = await Promise.all([
      request<Lesson[]>(
        appState.user?.role === 'teacher' && appState.termId
          ? `/timetable?termId=${appState.termId}&start=${today}&end=${tomorrow}`
          : `/lessons?start=${today}&end=${tomorrow}`,
      ),
      request<Followup[]>('/followups'),
      appState.user?.role === 'admin'
        ? request<SetupProgress>(
            `/setup/progress${appState.termId ? '?termId=' + appState.termId : ''}`,
          )
        : Promise.resolve(null),
    ]);
    const classIds = new Set(termClasses.value.map((schoolClass) => schoolClass.id));
    const currentTermLessons = result[0]
      .filter((lesson) => classIds.has(lesson.class_id))
      .sort((first, second) => first.scheduled_at.localeCompare(second.scheduled_at));
    lessons.value = currentTermLessons.filter((lesson) => lesson.lesson_date === today);
    tomorrowLessons.value = currentTermLessons.filter(
      (lesson) => lesson.lesson_date === tomorrow && lesson.status !== 'cancelled',
    );
    selectedLessonId.value =
      lessons.value.find((lesson) => lesson.status === 'in_progress')?.id ||
      lessons.value.find(
        (lesson) =>
          lesson.status === 'scheduled' && Date.parse(lesson.scheduled_ends_at) > now.value,
      )?.id ||
      lessons.value.find((lesson) => lesson.status === 'scheduled')?.id ||
      availableLessons.value[0]?.id ||
      '';
    tasks.value = result[1];
    setupProgress.value = result[2];
  });
  loading.value = false;
}
async function enterLesson() {
  const lesson = selectedLesson.value;
  if (!lesson || busy.value) return;
  busy.value = true;
  await runAction(async () => {
    if (lesson.status === 'scheduled') await request(`/lessons/${lesson.id}/start`, 'POST');
    await router.push(`/classroom/${lesson.id}`);
  });
  busy.value = false;
}
function viewSeating() {
  const lesson = selectedLesson.value;
  if (lesson)
    void router.push(
      `/seating?classId=${lesson.class_id}${lesson.room_id ? '&roomId=' + lesson.room_id : ''}`,
    );
}
function chooseLesson(lesson: Lesson) {
  if (lesson.lesson_date === today) selectedLessonId.value = lesson.id;
  else void router.push('/timetable');
}

const now = ref(Date.now());
let tick: number;
const greeting = computed(() => {
  const h = (new Date(now.value).getUTCHours() + 8) % 24;
  return h < 6 ? '夜深了' : h < 12 ? '上午好' : h < 18 ? '下午好' : '晚上好';
});
const nextUp = computed(() =>
  [...availableLessons.value, ...tomorrowLessons.value].find(
    (l) => l.status === 'scheduled' && Date.parse(l.scheduled_at) > now.value,
  ),
);
const left = computed(() =>
  nextUp.value ? Math.ceil((Date.parse(nextUp.value.scheduled_at) - now.value) / 60000) : 0,
);
const lessonCount = computed(
  () => availableLessons.value.filter((l) => l.status === 'completed').length,
);
const unclosed = ref<{ id: string; lesson_date: string; class_name: string }[]>([]);
onMounted(() => {
  void request<typeof unclosed.value>('/lessons/unclosed')
    .then((rows) => (unclosed.value = rows))
    .catch(() => {});
  void load();
  tick = window.setInterval(() => (now.value = Date.now()), 15000);
});
onBeforeUnmount(() => clearInterval(tick));
</script>
<template>
  <div class="glass-dashboard" v-loading="loading">
    <el-alert
      v-if="unclosed.length"
      type="warning"
      :closable="false"
      title="有较早的课堂尚未结束，请核实后在课堂内结课"
    >
      <el-button
        v-for="row in unclosed"
        :key="row.id"
        link
        @click="router.push('/classroom/' + row.id)"
        >{{ row.lesson_date }} · {{ row.class_name }} →</el-button
      >
    </el-alert>
    <header class="glass-page-header">
      <div>
        <h1>{{ greeting }}，{{ appState.user?.displayName }}</h1>
        <p class="qh-day">
          今日课堂 <b>{{ availableLessons.length }}</b> 节 · 已完成 {{ lessonCount }} 节
          <span v-if="nextUp"
            ><Clock3 :size="15" /> {{ nextUp.class_name }} ·
            {{
              left < 60
                ? '距上课 ' + left + ' 分钟'
                : (nextUp.lesson_date === today ? '今天 ' : '明天 ') +
                  clockTime(nextUp.scheduled_at)
            }}</span
          >
        </p>
      </div>
      <div class="glass-date-actions">
        <time :datetime="today">{{ currentDateLabel }}</time>
        <button
          v-if="selectedLesson"
          type="button"
          class="glass-text-action glass-quick-start"
          :disabled="!termClasses.length"
          @click="newLesson = true"
        >
          <Plus :size="17" aria-hidden="true" />临时开课
        </button>
      </div>
    </header>

    <AssessmentGuideBanner home @action="openAssessmentGuide" />

    <div class="cloud-day">
      <div class="glass-panels">
        <section class="glass-lesson card-border-beam" aria-labelledby="glass-lesson-title">
          <div class="glass-lesson-content">
            <template v-if="selectedLesson">
              <span class="glass-lesson-status">
                {{
                  selectedLesson.status === 'scheduled'
                    ? nextUp?.id === selectedLesson.id
                      ? '下一节课'
                      : '待上课'
                    : statusLabel(selectedLesson.status)
                }}
              </span>
              <p class="glass-time">
                {{ clockTime(selectedLesson.scheduled_at) }}–{{
                  clockTime(selectedLesson.scheduled_ends_at)
                }}
              </p>
              <h2 id="glass-lesson-title">{{ selectedLesson.class_name }}</h2>
              <p class="glass-course">
                {{ selectedLesson.course_name }} ·
                {{
                  selectedLesson.room_name ||
                  (selectedLesson.venue === 'classroom' ? '普通教室' : '地点待确认')
                }}
                <span v-if="selectedClass?.student_count">
                  · {{ selectedClass.student_count }} 人</span
                >
              </p>

              <div class="glass-lesson-actions">
                <el-button
                  type="primary"
                  class="glass-primary"
                  :loading="busy"
                  @click="enterLesson"
                >
                  {{
                    selectedLesson.status === 'scheduled'
                      ? '开始上课'
                      : selectedLesson.status === 'in_progress'
                        ? '继续课堂'
                        : '查看课堂'
                  }}
                  <ArrowRight :size="24" aria-hidden="true" />
                </el-button>
                <button
                  v-if="selectedLesson.venue !== 'classroom'"
                  type="button"
                  class="glass-text-action"
                  @click="viewSeating"
                >
                  查看座位<ChevronRight :size="20" aria-hidden="true" />
                </button>
              </div>
            </template>
            <template v-else>
              <h2 id="glass-lesson-title">今天暂无课程</h2>
              <p class="glass-course glass-lesson-empty">
                {{
                  appState.user?.role === 'teacher'
                    ? '可在我的课表安排课程，也可临时开课。'
                    : '可在全校课表查看教师安排。'
                }}
              </p>
              <div class="glass-lesson-actions">
                <el-button
                  v-if="termClasses.length"
                  type="primary"
                  class="glass-primary"
                  @click="newLesson = true"
                >
                  临时开课<ArrowRight :size="23" aria-hidden="true" />
                </el-button>
                <el-button
                  v-else
                  type="primary"
                  class="glass-primary"
                  @click="router.push(appState.user?.role === 'admin' ? '/setup' : '/settings')"
                >
                  完成教学准备<ArrowRight :size="23" aria-hidden="true" />
                </el-button>
                <router-link class="glass-text-action" to="/timetable"
                  >查看课表<ChevronRight :size="19" aria-hidden="true"
                /></router-link>
              </div>
            </template>
          </div>
        </section>

        <section class="glass-prep card-border-beam" aria-labelledby="glass-prep-title">
          <h2 id="glass-prep-title" class="glass-section-title">课前准备</h2>
          <ul>
            <li>
              <span class="glass-prep-icon" :class="{ 'is-ready': selectedLesson && rosterReady }"
                ><Check v-if="selectedLesson && rosterReady" aria-hidden="true" /><Circle
                  v-else
                  aria-hidden="true"
              /></span>
              <strong>班级名单</strong>
              <router-link class="glass-prep-state" to="/students">{{
                selectedLesson ? (rosterReady ? '已导入' : '待导入') : '查看名单'
              }}</router-link>
            </li>
            <li>
              <span
                class="glass-prep-icon"
                :class="{ 'is-ready': selectedLesson && !readinessLoading && seatingReady }"
                ><Check
                  v-if="selectedLesson && !readinessLoading && seatingReady"
                  aria-hidden="true" /><Circle v-else aria-hidden="true"
              /></span>
              <strong>座位方案</strong>
              <router-link v-if="!selectedLesson" class="glass-prep-state" to="/seating"
                >查看方案</router-link
              >
              <span v-else-if="selectedLesson.venue === 'classroom'" class="glass-prep-state"
                >普通教室</span
              >
              <button v-else type="button" class="glass-prep-state" @click="viewSeating">
                {{
                  readinessLoading
                    ? '检查中'
                    : faultCount
                      ? faultCount + ' 台故障 · ' + (seatingReady ? '已避开' : '请核对')
                      : seatingReady
                        ? '已发布'
                        : '待编排'
                }}
              </button>
            </li>
            <li>
              <span class="glass-prep-icon"><CalendarDays aria-hidden="true" /></span>
              <strong>课堂任务</strong>
              <router-link class="glass-prep-state" to="/assessment?tab=publications"
                >查看发布</router-link
              >
            </li>
          </ul>
          <router-link v-if="pendingTasks.length" class="glass-followup" to="/followups">
            {{ pendingTasks.length }} 项课后跟进<ChevronRight :size="15" aria-hidden="true" />
          </router-link>
        </section>
      </div>

      <section class="glass-schedule card-border-beam" aria-labelledby="glass-schedule-title">
        <div class="glass-schedule-head">
          <h2 id="glass-schedule-title" class="glass-section-title">
            {{ showingTomorrow ? '明日课表' : '今日课表' }}
          </h2>
          <router-link class="glass-text-action" to="/timetable"
            >查看课表<ChevronRight :size="19" aria-hidden="true"
          /></router-link>
        </div>
        <div v-if="displayedLessons.length" class="glass-schedule-list">
          <button
            v-for="lesson in displayedLessons"
            :key="lesson.id"
            type="button"
            class="glass-schedule-row"
            :aria-current="lesson.id === selectedLesson?.id ? 'true' : undefined"
            :class="{
              finished: lesson.status === 'completed',
              live: lesson.status === 'in_progress',
            }"
            @click="chooseLesson(lesson)"
          >
            <span class="glass-period">{{ lesson.period_label || '临时课堂' }}</span>
            <span class="glass-schedule-time"
              >{{ clockTime(lesson.scheduled_at) }}–{{ clockTime(lesson.scheduled_ends_at) }}</span
            >
            <strong>{{ lesson.class_name }}</strong>
            <span class="glass-room">{{
              lesson.room_name || (lesson.venue === 'classroom' ? '普通教室' : '地点待确认')
            }}</span>
          </button>
        </div>
        <p v-else class="glass-schedule-empty">
          {{ selectedLesson ? '今天没有其他课次。' : '当前学期今天暂无课次。' }}
        </p>
      </section>
    </div>
    <nav class="qh-quick" aria-label="常用操作">
      <strong>常用工具</strong> <router-link to="/seating"><Armchair />座位编排</router-link
      ><router-link to="/students"><Users />班级与学生</router-link
      ><router-link to="/assessment?tab=publications"><BookOpen />发布练习 / 考试</router-link
      ><router-link to="/followups"
        ><ClipboardCheck />课后跟进 <b>{{ pendingTasks.length }}</b></router-link
      >
    </nav>
    <ClassLectureReview
      v-if="appState.user?.role === 'teacher'"
      :key="appState.termId"
      :classes="termClasses"
      :preferred-class-id="selectedLesson?.class_id"
    />

    <div v-if="setupProgress && !setupProgress.complete" class="setup-dashboard-notice">
      <div>
        <strong>教学准备已完成 {{ setupProgress.completed }} / {{ setupProgress.total }} 项</strong>
        <p>下一项：{{ setupProgress.steps.find((step) => !step.complete)?.title }}。</p>
      </div>
      <el-button @click="router.push('/setup')">继续配置</el-button>
    </div>
    <p class="cloud-motto">为学生终生发展奠基！</p>
    <NewLessonDialog v-model="newLesson" @created="load" />
  </div>
</template>

<style src="./CloudDay.css"></style>
