<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue';
import { RouterLink } from 'vue-router';
import {
  ArrowRight,
  BarChart3,
  Check,
  ChevronRight,
  Clock3,
  FileQuestion,
  LockKeyhole,
  NotebookPen,
  Shuffle,
  Star,
  Timer,
} from 'lucide-vue-next';
import taskArt from '../assets/student-task-art.svg';
import { formatQuestionTime } from '../assessment/answerModel';
import { assessmentTime } from '../assessment/managementTypes';
import {
  assessmentKind,
  assessmentKindLabel,
  assessmentKinds,
  featuredStudentTask,
  studentTaskDeadline,
  studentTaskSchedule,
  studentSubmissionLabel,
  type AssessmentKind,
  type StudentScoreCard,
  type StudentTask,
} from '../assessment/studentAssessment';

const props = defineProps<{
  tasks: StudentTask[];
  now: number;
  runningExam: boolean;
  recentScore?: StudentScoreCard;
}>();
const emit = defineEmits<{ open: [task: StudentTask]; openScore: [score: StudentScoreCard] }>();
const resultsRoute = { path: '/student', query: { view: 'results' } };
const studyRoute = (view: string) => ({ path: '/student', query: { view } });
const listFilters = [
  ['all', '全部'],
  ['waiting', '待完成'],
  ['completed', '已交卷'],
] as const;
type TaskFilter = (typeof listFilters)[number][0];
type TaskRow = { task: StudentTask; state: 'ready' | 'upcoming' | 'done' };
const kind = ref<AssessmentKind>('all');
const taskFilter = ref<TaskFilter>('all');
const pageSize = 8;
const visibleLimit = ref(pageSize);
const confirmation = ref<HTMLDialogElement>();
const selectedExam = ref<StudentTask>();
const started = (task: StudentTask) => task.attempt_status === 'in_progress';
const featured = computed(() => featuredStudentTask(props.tasks, props.now));
const schedule = computed(() => studentTaskSchedule(props.tasks, props.now, kind.value));
const completed = computed(() =>
  props.tasks
    .filter(
      (task) =>
        task.attempt_status === 'submitted' &&
        (kind.value === 'all' || assessmentKind(task) === kind.value),
    )
    .sort(
      (first, second) =>
        (Date.parse(second.submitted_at ?? '') || 0) - (Date.parse(first.submitted_at ?? '') || 0),
    ),
);
const taskRows = computed<TaskRow[]>(() => {
  const rows: TaskRow[] = [];
  if (taskFilter.value !== 'completed') {
    rows.push(
      ...schedule.value.pending
        .filter((task) => task.id !== featured.value?.id)
        .map((task): TaskRow => ({ task, state: 'ready' })),
      ...schedule.value.upcoming.map((task): TaskRow => ({ task, state: 'upcoming' })),
    );
  }
  if (taskFilter.value !== 'waiting')
    rows.push(...completed.value.map((task): TaskRow => ({ task, state: 'done' })));
  return rows;
});
watch([kind, taskFilter], () => {
  visibleLimit.value = pageSize;
});
const progress = computed(() => {
  const task = featured.value;
  if (
    !task ||
    task.mode === 'exam' ||
    !started(task) ||
    task.answered_count == null ||
    !task.question_count
  )
    return null;
  return {
    answered: Math.max(0, Math.min(task.answered_count, task.question_count)),
    total: task.question_count,
  };
});
const waitingCount = computed(
  () =>
    props.tasks.filter(
      (task) =>
        task.attempt_status === 'submitted' && studentSubmissionLabel(task) === '已交卷 · 待公布',
    ).length,
);
const examClosesAt = computed(() =>
  selectedExam.value ? Date.parse(selectedExam.value.closes_at) : 0,
);
const examSeconds = computed(() =>
  selectedExam.value
    ? Math.max(
        0,
        Math.min(
          selectedExam.value.duration_minutes * 60,
          Math.floor((examClosesAt.value - props.now) / 1000),
        ),
      )
    : 0,
);
const examSubmissionTime = computed(() =>
  examSeconds.value
    ? Math.min(examClosesAt.value, props.now + examSeconds.value * 1000)
    : examClosesAt.value,
);

function deadlineLabel(task: StudentTask) {
  return displayTime(studentTaskDeadline(task));
}
function displayTime(timestamp: number) {
  return Number.isFinite(timestamp) && timestamp > 0
    ? assessmentTime(new Date(timestamp).toISOString())
    : '—';
}
function actionLabel(task: StudentTask) {
  if (started(task)) return task.mode === 'exam' ? '继续考试' : '继续练习';
  return assessmentKind(task) === 'correction' ? '开始订正' : `开始${assessmentKindLabel(task)}`;
}
function rowLabel(row: TaskRow) {
  const { task, state } = row;
  if (state === 'upcoming') return '待开放';
  if (state === 'done') return studentSubmissionLabel(task);
  return started(task) ? '作答中' : '未开始';
}
function rowDate(row: TaskRow) {
  const { task, state } = row;
  if (state === 'upcoming') return `${assessmentTime(task.opens_at)} 开放`;
  if (state === 'done') return task.submitted_at ? `${assessmentTime(task.submitted_at)} 交卷` : '';
  return `${deadlineLabel(task)} 截止`;
}
function rowElement(row: TaskRow) {
  if (row.state === 'ready') return 'button';
  if (row.state === 'done' && row.task.latest_attempt_id) return RouterLink;
  return 'div';
}
function rowAttributes(row: TaskRow) {
  if (row.state === 'ready') return { type: 'button' as const };
  if (row.state === 'done' && row.task.latest_attempt_id)
    return { to: `/student/review/${row.task.latest_attempt_id}` };
  return {};
}
async function open(task: StudentTask) {
  if (task.mode !== 'exam' || started(task)) {
    emit('open', task);
    return;
  }
  selectedExam.value = task;
  await nextTick();
  confirmation.value?.showModal();
}
function startExam() {
  if (!selectedExam.value || examSeconds.value <= 0) return;
  const task = selectedExam.value;
  confirmation.value?.close();
  emit('open', task);
}
</script>

<template>
  <div class="student-depth-board">
    <div class="depth-overview">
      <div class="depth-shell depth-interactive">
        <section
          class="depth-surface depth-hero"
          :class="{ 'depth-hero-empty': !featured }"
          aria-labelledby="student-priority-title"
        >
          <img :src="taskArt" class="depth-art" alt="" width="390" height="325" />
          <div v-if="featured" class="depth-hero-content">
            <span class="depth-hero-badge">
              <i aria-hidden="true" />
              {{
                started(featured) && featured.mode === 'exam'
                  ? '考试进行中'
                  : `${started(featured) ? '进行中' : '待完成'} · ${assessmentKindLabel(featured)}`
              }}
            </span>
            <h2 id="student-priority-title">{{ featured.title }}</h2>
            <div class="depth-meta">
              <span
                ><Clock3 :size="16" aria-hidden="true" />{{ deadlineLabel(featured) }} 截止</span
              >
              <span>{{ featured.question_count }} 道题</span>
              <span v-if="featured.mode === 'exam' && !started(featured)"
                >限时 {{ featured.duration_minutes }} 分钟</span
              >
            </div>
            <div v-if="progress" class="depth-progress">
              <span>作答进度</span><strong>{{ progress.answered }} / {{ progress.total }}</strong>
              <progress :value="progress.answered" :max="progress.total" aria-label="已作答题数" />
            </div>
            <button type="button" class="depth-primary" @click="open(featured)">
              {{ actionLabel(featured) }} <ArrowRight :size="17" aria-hidden="true" />
            </button>
          </div>
          <div v-else class="depth-hero-content">
            <span class="depth-hero-badge"><i aria-hidden="true" />课内任务</span>
            <h2 id="student-priority-title">现在没有待完成任务</h2>
            <p>
              {{
                schedule.upcoming.length
                  ? '可以在任务列表查看接下来的安排。'
                  : '老师发布新任务后，会在这里显示。'
              }}
            </p>
            <router-link class="depth-primary" :to="studyRoute('smart-practice')">
              去智能练习 <ArrowRight :size="17" aria-hidden="true" />
            </router-link>
          </div>
        </section>
      </div>

      <div class="depth-shell depth-interactive">
        <section class="depth-surface depth-score" aria-labelledby="student-recent-score-title">
          <header class="depth-score-top">
            <span class="depth-icon depth-sage"><BarChart3 :size="21" aria-hidden="true" /></span>
            <span v-if="recentScore?.isNew" class="depth-score-badge"
              ><i aria-hidden="true" />成绩已公布</span
            >
          </header>
          <h2 id="student-recent-score-title">最近成绩</h2>
          <template v-if="recentScore">
            <p class="depth-score-paper">{{ recentScore.task.title }}</p>
            <div class="depth-score-value" v-if="recentScore.task.total_score != null">
              <strong>{{ recentScore.task.total_score }}</strong
              ><span>/ {{ recentScore.task.maximum_score }} 分</span>
            </div>
            <button type="button" class="depth-secondary" @click="emit('openScore', recentScore)">
              查看成绩 <ArrowRight :size="16" aria-hidden="true" />
            </button>
          </template>
          <template v-else>
            <p class="depth-score-empty">
              {{ waitingCount ? `${waitingCount} 份答卷等待成绩公布。` : '暂无已公布的成绩。' }}
            </p>
            <router-link class="depth-secondary" :to="resultsRoute"
              >我的成绩 <ArrowRight :size="16" aria-hidden="true"
            /></router-link>
          </template>
        </section>
      </div>
    </div>

    <div class="depth-lower">
      <section aria-labelledby="student-task-list-title" class="depth-list-column">
        <header class="depth-section-head">
          <div>
            <h2 id="student-task-list-title">其他任务</h2>
            <span aria-live="polite">{{ taskRows.length }} 项</span>
          </div>
          <div class="depth-filter" role="group" aria-label="任务完成状态">
            <button
              v-for="[value, label] in listFilters"
              :key="value"
              type="button"
              :aria-pressed="taskFilter === value"
              @click="taskFilter = value"
            >
              {{ label }}
            </button>
          </div>
        </header>
        <div class="depth-list-tools">
          <label for="student-task-kind">任务类型</label>
          <select id="student-task-kind" v-model="kind">
            <option v-for="[value, label] in assessmentKinds" :key="value" :value="value">
              {{ label }}
            </option>
          </select>
          <router-link v-if="waitingCount" :to="resultsRoute" class="depth-waiting">
            {{ waitingCount }} 份成绩待公布 <ChevronRight :size="14" aria-hidden="true" />
          </router-link>
        </div>
        <ul v-if="taskRows.length" class="depth-task-list">
          <li
            v-for="row in taskRows.slice(0, visibleLimit)"
            :key="row.task.id"
            class="depth-shell"
            :class="{ 'depth-interactive': rowElement(row) !== 'div' }"
          >
            <component
              :is="rowElement(row)"
              v-bind="rowAttributes(row)"
              class="depth-surface depth-task-row"
              @click="row.state === 'ready' && open(row.task)"
            >
              <span
                class="depth-icon"
                :class="
                  row.task.mode === 'exam'
                    ? 'depth-amber'
                    : row.state === 'done'
                      ? 'depth-mist'
                      : 'depth-sage'
                "
              >
                <component
                  :is="row.task.mode === 'exam' ? Timer : FileQuestion"
                  :size="19"
                  aria-hidden="true"
                />
              </span>
              <span class="depth-row-title">
                <strong>{{ row.task.title }}</strong>
                <small
                  >{{ assessmentKindLabel(row.task) }} · {{ row.task.question_count }} 道题<template
                    v-if="rowDate(row)"
                  >
                    · {{ rowDate(row) }}</template
                  >
                  <template v-if="row.task.source_title">
                    · 来自 {{ row.task.source_title }}</template
                  ></small
                >
              </span>
              <span class="depth-status" :data-state="row.state">
                <Check v-if="row.state === 'done'" :size="13" aria-hidden="true" />{{
                  rowLabel(row)
                }}
              </span>
              <ChevronRight
                v-if="rowElement(row) !== 'div'"
                class="depth-row-arrow"
                :size="16"
                aria-hidden="true"
              />
            </component>
          </li>
        </ul>
        <p v-else class="depth-no-tasks">
          {{
            taskFilter === 'completed' ? '此范围内还没有已交卷的任务。' : '当前筛选下没有其他任务。'
          }}
        </p>
        <button
          v-if="taskRows.length > visibleLimit"
          type="button"
          class="depth-more"
          @click="visibleLimit += pageSize"
        >
          再显示 {{ Math.min(pageSize, taskRows.length - visibleLimit) }} 项
        </button>
        <details v-if="schedule.expired.length" class="depth-expired">
          <summary>
            已截止的未完成任务 <span>{{ schedule.expired.length }}</span>
          </summary>
          <ul>
            <li v-for="task in schedule.expired" :key="task.id">
              <span
                ><strong>{{ task.title }}</strong
                ><small>{{ assessmentKindLabel(task) }}</small></span
              >
              <small>{{
                task.attempt_status === 'closed'
                  ? '老师已结束，未交卷'
                  : started(task)
                    ? '待确认交卷'
                    : '已截止，未作答'
              }}</small>
              <button
                v-if="started(task)"
                type="button"
                class="depth-secondary"
                @click="open(task)"
              >
                查看交卷状态
              </button>
            </li>
          </ul>
        </details>
      </section>

      <aside class="depth-study" aria-labelledby="student-study-title">
        <header class="depth-section-head"><h2 id="student-study-title">复习工具</h2></header>
        <div v-if="runningExam" class="depth-study-lock">
          <LockKeyhole :size="18" aria-hidden="true" />
          <div>
            <strong>考试进行中</strong>
            <p>交卷后可使用智能练习、收藏和笔记。</p>
          </div>
        </div>
        <template v-else>
          <div class="depth-shell depth-interactive">
            <router-link class="depth-surface depth-practice" :to="studyRoute('smart-practice')">
              <span class="depth-icon depth-amber"><Shuffle :size="19" aria-hidden="true" /></span>
              <span class="depth-row-title"
                ><strong>智能练习</strong><small>自选题型和难度，不计入排名</small></span
              >
              <ArrowRight class="depth-row-arrow" :size="16" aria-hidden="true" />
            </router-link>
          </div>
          <div class="depth-study-links">
            <div class="depth-shell depth-interactive">
              <router-link class="depth-surface depth-study-link" :to="studyRoute('favorites')">
                <Star :size="17" aria-hidden="true" />我的收藏<ChevronRight
                  class="depth-row-arrow"
                  :size="14"
                  aria-hidden="true"
                />
              </router-link>
            </div>
            <div class="depth-shell depth-interactive">
              <router-link class="depth-surface depth-study-link" :to="studyRoute('notes')">
                <NotebookPen :size="17" aria-hidden="true" />我的笔记<ChevronRight
                  class="depth-row-arrow"
                  :size="14"
                  aria-hidden="true"
                />
              </router-link>
            </div>
          </div>
        </template>
      </aside>
    </div>

    <dialog ref="confirmation" class="start-exam-dialog" aria-labelledby="student-start-exam-title">
      <h2 id="student-start-exam-title">
        开始{{ selectedExam ? assessmentKindLabel(selectedExam) : '考试' }}？
      </h2>
      <p>{{ selectedExam?.title }}</p>
      <dl>
        <div>
          <dt>本次可作答</dt>
          <dd>{{ formatQuestionTime(examSeconds * 1000) }}</dd>
        </div>
        <div>
          <dt>最晚交卷</dt>
          <dd>{{ displayTime(examSubmissionTime) }}</dd>
        </div>
      </dl>
      <p>{{ examSeconds <= 0 ? '考试已截止。' : '确认进入后开始计时，到时自动交卷。' }}</p>
      <footer>
        <button class="depth-secondary" type="button" autofocus @click="confirmation?.close()">
          稍后再做
        </button>
        <button
          class="depth-primary depth-dialog-confirm"
          type="button"
          :disabled="examSeconds <= 0"
          @click="startExam"
        >
          确认开始
        </button>
      </footer>
    </dialog>
  </div>
</template>
<style scoped src="./StudentTaskBoard.css"></style>
