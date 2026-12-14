<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import {
  CircleCheck,
  CircleDashed,
  CircleMinus,
  Clock3,
  LayoutGrid,
  List,
  MonitorCheck,
  PencilLine,
  RefreshCw,
  Search,
} from 'lucide-vue-next';
import { ApiError, request, runAction } from '../api';
import { assessmentTime, type Publication } from '../assessment/managementTypes';
import { useAssessmentLive } from '../assessment/useAssessmentLive';

type StudentStatus = 'not_started' | 'in_progress' | 'submitted' | 'closed';
type BoardStatus = 'signed_out' | StudentStatus;
type StatusFilter = 'all' | 'not_submitted' | 'final_unsubmitted' | 'attention' | BoardStatus;
interface MonitorStudent {
  student_id: string;
  student_name: string;
  student_no: string;
  status: StudentStatus;
  signed_in: number | boolean;
  attempt_id: string | null;
  started_at: string | null;
  last_answer_saved_at: string | null;
  submitted_at: string | null;
  deadline_at: string | null;
  exam_last_activity_at: string | null;
  exam_extension_minutes: number | null;
  latest_extension_reason: string | null;
  submission_reason: 'manual' | 'timeout' | 'teacher_closed' | null;
}
interface MonitorData {
  task: Pick<Publication, 'status' | 'opens_at' | 'closes_at'> & {
    server_now: string;
    timed_practice?: number;
    class_extension_minutes?: number;
  };
  students: MonitorStudent[];
}

const props = defineProps<{ publication: Publication; showUnsubmittedOnOpen?: boolean }>();
const open = defineModel<boolean>({ required: true });
const emit = defineEmits<{ records: [] }>();
const data = ref<MonitorData>();
const busy = ref(false);
const error = ref('');
const filter = ref<StatusFilter>(props.showUnsubmittedOnOpen ? 'final_unsubmitted' : 'all');
const keyword = ref('');
const displayMode = ref<'board' | 'details'>('board');
const extension = ref<MonitorStudent>();
const classExtension = ref(false);
const extensionOpen = ref(false);
const extensionBusy = ref(false);
const extensionMinutes = ref(5);
const extensionReason = ref('');
let timer: ReturnType<typeof setInterval> | undefined;
let refreshPending = false;
let accessRevision = 0;
const liveConnection = useAssessmentLive(
  () =>
    open.value ? `/assessment/publications/${props.publication.id}/monitor/events` : undefined,
  'monitor-changed',
  () => void refresh(),
  () => {
    accessRevision++;
    data.value = undefined;
    void refresh();
  },
);
const labels: Record<BoardStatus, string> = {
  signed_out: '未登录',
  not_started: '已登录 · 未作答',
  in_progress: '作答中',
  submitted: '已交卷',
  closed: '已结束 · 未交卷',
};
const boardStatuses: BoardStatus[] = [
  'signed_out',
  'not_started',
  'in_progress',
  'submitted',
  'closed',
];
const statusNotes: Record<BoardStatus, string> = {
  signed_out: '无有效登录会话',
  not_started: '尚未开始这份答卷',
  in_progress: '已开始，尚未交卷',
  submitted: '已提交答卷',
  closed: '测评结束前未交卷',
};
const statusIcons = {
  signed_out: CircleDashed,
  not_started: Clock3,
  in_progress: PencilLine,
  submitted: CircleCheck,
  closed: CircleMinus,
};
const boardStatus = (student: MonitorStudent): BoardStatus =>
  student.status === 'not_started' && !student.signed_in ? 'signed_out' : student.status;
const students = computed(() => data.value?.students ?? []);
const serverNow = computed(() => Date.parse(data.value?.task.server_now ?? ''));
const opensAt = computed(() => data.value?.task.opens_at ?? props.publication.opens_at);
const closesAt = computed(() => data.value?.task.closes_at ?? props.publication.closes_at);
const monitorTitle = computed(() => (props.publication.mode === 'exam' ? '考试监控' : '练习监控'));
const phase = computed(() => {
  if (
    (data.value?.task.status ?? props.publication.status) === 'closed' ||
    serverNow.value >= Date.parse(closesAt.value)
  )
    return 'closed';
  if (serverNow.value < Date.parse(opensAt.value)) return 'upcoming';
  return 'active';
});
const phaseText = computed(
  () => ({ closed: '已结束', upcoming: '待开始', active: '进行中' })[phase.value],
);
const timed = computed(
  () => props.publication.mode === 'exam' || !!data.value?.task.timed_practice,
);
const safeToExtend = computed(
  () =>
    timed.value &&
    data.value?.task.status === 'published' &&
    !props.publication.exam_review_released_at &&
    !(
      props.publication.mode === 'exam' &&
      props.publication.exam_score_release == null &&
      props.publication.answer_release === 'on_submit'
    ),
);
const canExtendClass = computed(
  () =>
    safeToExtend.value &&
    !!data.value &&
    Date.parse(data.value.task.closes_at) > serverNow.value &&
    (data.value.task.class_extension_minutes ?? 0) < 30,
);
const missingFilter = computed(() =>
  (data.value?.task.status ?? props.publication.status) === 'closed'
    ? 'final_unsubmitted'
    : 'not_submitted',
);
function attentionReason(student: MonitorStudent) {
  const task = data.value?.task;
  if (student.status === 'closed') return '结束前未交卷';
  if (props.publication.mode !== 'exam' || !task) return '';
  if (student.status === 'submitted')
    return student.submission_reason === 'timeout'
      ? '到时自动交卷'
      : student.submission_reason === 'teacher_closed'
        ? '教师结束后交卷'
        : '';
  if (student.status === 'not_started') {
    if (task.status === 'closed' || serverNow.value >= Date.parse(task.closes_at)) return '未参加';
    return serverNow.value - Date.parse(task.opens_at) >= 5 * 60_000 ? '开考 5 分钟仍未进入' : '';
  }
  if (student.deadline_at && serverNow.value >= Date.parse(student.deadline_at))
    return '到时待结算';
  const lastActivity = student.exam_last_activity_at ?? student.started_at;
  return lastActivity && serverNow.value - Date.parse(lastActivity) >= 60_000
    ? '超过 1 分钟未收到活动信号'
    : '';
}
function statusLabel(status: BoardStatus) {
  return status === 'in_progress' && missingFilter.value === 'final_unsubmitted'
    ? '到时待结算'
    : labels[status];
}
const attentionCount = computed(() => students.value.filter(attentionReason).length);
function canExtend(student: MonitorStudent) {
  return (
    safeToExtend.value &&
    student.status === 'in_progress' &&
    !!student.attempt_id &&
    !!student.deadline_at &&
    Date.parse(student.deadline_at) > serverNow.value &&
    (student.exam_extension_minutes ?? 0) < 30
  );
}
function startExtension(student?: MonitorStudent) {
  extension.value = student;
  classExtension.value = !student;
  extensionMinutes.value = 5;
  extensionReason.value = '';
  extensionOpen.value = true;
}
async function saveExtension() {
  const selected = extension.value;
  if (
    (!classExtension.value && !selected?.attempt_id) ||
    extensionBusy.value ||
    !extensionReason.value.trim()
  )
    return;
  const path = classExtension.value
    ? `/assessment/publications/${props.publication.id}/extension`
    : `/assessment/publications/${props.publication.id}/attempts/${selected!.attempt_id}/extension`;
  extensionBusy.value = true;
  const success = await runAction(
    () =>
      request(path, 'POST', {
        minutes: extensionMinutes.value,
        reason: extensionReason.value.trim(),
      }),
    classExtension.value ? '已完成整场补时' : '已完成个人补时',
  );
  extensionBusy.value = false;
  if (success) {
    extensionOpen.value = false;
    await refresh();
  }
}
const totals = computed(() => {
  const counts = { signed_out: 0, not_started: 0, in_progress: 0, submitted: 0, closed: 0 };
  for (const student of students.value) counts[boardStatus(student)]++;
  return counts;
});
const submittedRatio = computed(() =>
  students.value.length ? totals.value.submitted / students.value.length : 0,
);
const submittedPercent = computed(() => Math.round(submittedRatio.value * 100));
const progressSummary = computed(
  () =>
    [
      { key: 'submitted', label: '已交卷', count: totals.value.submitted },
      { key: 'in_progress', label: statusLabel('in_progress'), count: totals.value.in_progress },
      {
        key: 'other',
        label: '其余未交卷',
        count: totals.value.signed_out + totals.value.not_started + totals.value.closed,
      },
    ] as const,
);
const visible = computed(() => {
  const text = keyword.value.trim().toLocaleLowerCase();
  return students.value.filter((student) => {
    const matchesStatus =
      filter.value === 'all' ||
      (filter.value === 'attention'
        ? !!attentionReason(student)
        : filter.value === 'final_unsubmitted'
          ? student.status === 'closed' || student.status === 'not_started'
          : filter.value === 'not_submitted'
            ? student.status !== 'submitted'
            : boardStatus(student) === filter.value);
    return (
      matchesStatus &&
      [student.student_name, student.student_no].some((value) =>
        value.toLocaleLowerCase().includes(text),
      )
    );
  });
});
const timeFormat = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hour12: false,
});
function displayTime(value?: string | null) {
  return value ? timeFormat.format(new Date(value)) : '—';
}
const refreshTimeFormat = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hour12: false,
});

async function refresh() {
  if (!open.value) return;
  if (busy.value) {
    refreshPending = true;
    return;
  }
  busy.value = true;
  const revision = accessRevision;
  try {
    const response = await request<MonitorData>(
      `/assessment/publications/${props.publication.id}/monitor`,
    );
    if (open.value && revision === accessRevision) {
      data.value = response;
      error.value = '';
    }
  } catch (failure) {
    if (revision === accessRevision) {
      if (failure instanceof ApiError && [401, 403, 404].includes(failure.status))
        data.value = undefined;
      error.value = failure instanceof Error ? failure.message : '进度加载失败';
    }
  } finally {
    busy.value = false;
    if (refreshPending) {
      refreshPending = false;
      if (open.value) void refresh();
    }
  }
}

onMounted(() => {
  void refresh();
  timer = setInterval(() => {
    if (!document.hidden) void refresh();
  }, 30_000);
});
onBeforeUnmount(() => clearInterval(timer));
</script>

<template>
  <el-dialog
    v-model="open"
    title="测评监控"
    class="assessment-monitor"
    width="min(1160px, 94vw)"
    top="4vh"
    append-to-body
  >
    <template #header="{ titleId }">
      <header class="monitor-heading">
        <div class="monitor-brand">
          <span class="monitor-brand-icon"><MonitorCheck :size="25" aria-hidden="true" /></span>
          <div>
            <p class="monitor-scope">{{ monitorTitle }} · {{ publication.class_name }}</p>
            <div class="monitor-title-row">
              <span :id="titleId" class="monitor-visually-hidden">测评监控</span>
              <h2>{{ publication.title }}</h2>
              <span v-if="data" class="monitor-phase" :data-phase="phase">{{ phaseText }}</span>
            </div>
            <p class="monitor-secondary">
              {{ assessmentTime(opensAt) }} 至 {{ assessmentTime(closesAt) }}
            </p>
          </div>
        </div>
        <div class="monitor-header-actions">
          <div class="monitor-actions">
            <el-button v-if="canExtendClass" @click="startExtension()">整场补时</el-button>
            <el-button :loading="busy" @click="refresh">
              <RefreshCw v-if="!busy" :size="15" aria-hidden="true" />刷新进度
            </el-button>
          </div>
          <p v-if="data" class="monitor-refresh">
            {{
              liveConnection === 'live'
                ? '实时同步'
                : liveConnection === 'connecting'
                  ? '正在建立实时连接'
                  : '每 30 秒自动刷新'
            }}
            · {{ error ? '上次成功' : '更新于' }}
            {{ refreshTimeFormat.format(serverNow) }}
          </p>
        </div>
      </header>
    </template>

    <div class="monitor-content" v-loading="busy && !data" aria-label="学生作答进度">
      <el-alert
        v-if="error"
        :title="`${error}${data ? '，下方为上次刷新结果。' : ''}`"
        type="warning"
        :closable="false"
      />
      <template v-if="data">
        <section class="monitor-hero" aria-labelledby="monitor-progress-title">
          <div class="monitor-hero-copy">
            <div class="monitor-hero-top">
              <h3 id="monitor-progress-title">全班交卷进度</h3>
            </div>
            <div class="monitor-hero-number">
              <strong>{{ submittedPercent }}<small>%</small></strong>
              <span>{{ totals.submitted }} / {{ students.length }} 人已交卷</span>
            </div>
            <div class="monitor-progress-bar" aria-hidden="true">
              <span
                v-for="segment in progressSummary"
                :key="segment.key"
                :data-state="segment.key"
                :style="{ flexGrow: segment.count }"
              ></span>
            </div>
            <ul class="monitor-legend" aria-label="进度分布">
              <li v-for="segment in progressSummary" :key="segment.key" :data-state="segment.key">
                <i aria-hidden="true"></i>{{ segment.label }} <strong>{{ segment.count }}</strong>
              </li>
            </ul>
          </div>
          <div class="monitor-ring" aria-hidden="true">
            <svg viewBox="0 0 128 128" focusable="false">
              <circle class="monitor-ring-track" cx="64" cy="64" r="54" />
              <circle
                v-if="submittedRatio > 0"
                class="monitor-ring-value"
                cx="64"
                cy="64"
                r="54"
                pathLength="100"
                :stroke-dasharray="`${submittedRatio * 100} 100`"
                transform="rotate(-90 64 64)"
              />
            </svg>
            <div>
              <strong>{{ totals.submitted }}</strong
              ><span>人已交卷</span>
            </div>
          </div>
        </section>

        <div class="monitor-section-heading">
          <span class="monitor-section-icon"><LayoutGrid :size="17" aria-hidden="true" /></span>
          <h3>状态分布</h3>
          <span>点击卡片筛选学生</span>
        </div>
        <div class="monitor-overview" role="group" aria-label="按作答状态筛选">
          <button
            v-for="status in boardStatuses"
            :key="status"
            type="button"
            :data-state="status"
            :aria-pressed="filter === status"
            @click="filter = filter === status ? 'all' : status"
          >
            <span
              ><component :is="statusIcons[status]" :size="16" aria-hidden="true" />{{
                statusLabel(status)
              }}</span
            >
            <strong>{{ totals[status] }}</strong>
            <small>{{
              status === 'in_progress' && missingFilter === 'final_unsubmitted'
                ? '到时后等待结果'
                : statusNotes[status]
            }}</small>
          </button>
        </div>

        <div class="monitor-section-heading">
          <span class="monitor-section-icon"><List :size="17" aria-hidden="true" /></span>
          <h3>学生名单</h3>
          <span>按原名单顺序展示</span>
        </div>
        <div class="monitor-filters" aria-label="筛选与视图工具">
          <el-input
            v-model="keyword"
            clearable
            placeholder="搜索姓名或答题编号"
            aria-label="搜索监控名单"
          >
            <template #prefix><Search :size="16" aria-hidden="true" /></template>
          </el-input>
          <div class="monitor-view-switch" role="group" aria-label="名单显示方式">
            <button
              type="button"
              :aria-pressed="displayMode === 'board'"
              @click="displayMode = 'board'"
            >
              <LayoutGrid :size="15" aria-hidden="true" />看板
            </button>
            <button
              type="button"
              :aria-pressed="displayMode === 'details'"
              @click="displayMode = 'details'"
            >
              <List :size="16" aria-hidden="true" />明细
            </button>
          </div>
          <span class="monitor-result-count" role="status"
            >显示 {{ visible.length }} / {{ students.length }} 人</span
          >
          <div class="monitor-actions">
            <el-button
              v-if="publication.mode === 'exam'"
              :aria-pressed="filter === 'attention'"
              @click="filter = filter === 'attention' ? 'all' : 'attention'"
              >需要关注 {{ attentionCount }}</el-button
            >
            <el-button
              :aria-pressed="filter === missingFilter"
              @click="filter = filter === missingFilter ? 'all' : missingFilter"
              >未交卷名单</el-button
            >
            <button
              v-if="filter !== 'all' || keyword"
              type="button"
              class="monitor-reset"
              @click="
                filter = 'all';
                keyword = '';
              "
            >
              清除筛选
            </button>
          </div>
        </div>
        <div class="monitor-roster">
          <template v-if="displayMode === 'board'">
            <div v-if="visible.length" class="monitor-board-scroll">
              <ul class="monitor-board" aria-label="全班答卷看板">
                <li
                  v-for="student in visible"
                  :key="student.student_id"
                  :data-state="boardStatus(student)"
                >
                  <span class="monitor-avatar" aria-hidden="true">{{
                    Array.from(student.student_name.trim())[0]
                  }}</span>
                  <div class="monitor-student">
                    <strong>{{ student.student_name }}</strong>
                    <div class="monitor-student-meta">
                      <span class="monitor-student-number">{{ student.student_no }}</span>
                      <span class="monitor-board-status">{{
                        statusLabel(boardStatus(student))
                      }}</span>
                    </div>
                  </div>
                </li>
              </ul>
            </div>
            <p v-else class="monitor-empty">
              {{ students.length ? '没有符合当前筛选的学生。' : '本场没有可显示的学生。' }}
            </p>
          </template>
          <el-table
            v-else
            :data="visible"
            row-key="student_id"
            max-height="415"
            :empty-text="data ? '没有符合条件的学生' : '暂无可显示的进度'"
          >
            <el-table-column label="学生" min-width="180"
              ><template #default="{ row }"
                ><strong>{{ row.student_name }}</strong>
                <p class="monitor-secondary">{{ row.student_no }}</p></template
              ></el-table-column
            >
            <el-table-column label="作答状态" min-width="155"
              ><template #default="{ row }"
                ><span
                  class="monitor-table-status monitor-board-status"
                  :data-state="boardStatus(row)"
                >
                  <component :is="statusIcons[boardStatus(row)]" :size="14" aria-hidden="true" />{{
                    statusLabel(boardStatus(row))
                  }}
                </span></template
              ></el-table-column
            >
            <el-table-column label="最近保存" min-width="150"
              ><template #default="{ row }">{{
                displayTime(row.last_answer_saved_at)
              }}</template></el-table-column
            >
            <el-table-column label="交卷时间" min-width="145"
              ><template #default="{ row }">{{
                displayTime(row.submitted_at)
              }}</template></el-table-column
            >
            <el-table-column v-if="timed" label="个人截止" min-width="145"
              ><template #default="{ row }">
                {{ displayTime(row.deadline_at) }}
                <p
                  v-if="row.exam_extension_minutes"
                  class="monitor-secondary"
                  :title="row.latest_extension_reason"
                >
                  已延时 {{ row.exam_extension_minutes }} 分钟
                </p>
              </template></el-table-column
            >
            <el-table-column v-if="timed" label="关注提示 / 操作" min-width="200">
              <template #default="{ row }">
                <p v-if="attentionReason(row)" class="monitor-alert">{{ attentionReason(row) }}</p>
                <el-button v-if="canExtend(row)" link type="primary" @click="startExtension(row)"
                  >为该生补时</el-button
                >
                <span v-else-if="!attentionReason(row)" class="monitor-secondary">—</span>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </template>
      <p v-else-if="!busy && !error" class="monitor-empty">暂无可显示的进度。</p>
      <p class="monitor-secondary monitor-note">
        未登录表示当前没有有效登录会话，不代表电脑不在线。最近保存、个人截止和补时可在「明细」查看。
      </p>
      <p v-if="publication.mode === 'exam'" class="monitor-secondary monitor-note">
        活动信号与答题保存分开统计。无信号可能是切到后台或断网，仅供人工关注。
      </p>
    </div>
    <template #footer>
      <el-button @click="open = false">关闭</el-button>
      <el-button type="primary" plain @click="emit('records')">查看答卷</el-button>
    </template>
  </el-dialog>
  <el-dialog
    v-model="extensionOpen"
    :title="classExtension ? '整场补时' : '为该生补时'"
    width="500"
    append-to-body
    :close-on-click-modal="false"
  >
    <p v-if="extension">
      {{ extension.student_name }} · 原截止 {{ displayTime(extension.deadline_at) }}
    </p>
    <p class="monitor-secondary">
      {{
        classExtension
          ? '延长本班截止时间，以及尚未到时、未交卷学生的作答时间。已交卷或已到时的答卷不会重新打开。'
          : '只延长这名学生当前的作答时间，不影响同班其他学生。'
      }}
      累计最多补时 30 分钟。
    </p>
    <el-form label-position="top">
      <el-form-item label="延长时间">
        <el-radio-group v-model="extensionMinutes">
          <el-radio-button :value="5">5 分钟</el-radio-button>
          <el-radio-button
            :value="10"
            :disabled="
              (classExtension
                ? (data?.task.class_extension_minutes ?? 0)
                : (extension?.exam_extension_minutes ?? 0)) > 20
            "
            >10 分钟</el-radio-button
          >
        </el-radio-group>
      </el-form-item>
      <el-form-item label="延时原因">
        <el-input
          v-model="extensionReason"
          type="textarea"
          :rows="3"
          maxlength="500"
          placeholder="例如：机位故障，换机后继续作答"
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="extensionOpen = false">取消</el-button>
      <el-button
        type="primary"
        :loading="extensionBusy"
        :disabled="!extensionReason.trim()"
        @click="saveExtension"
        >确认延时</el-button
      >
    </template>
  </el-dialog>
</template>

<style scoped>
:global(.assessment-monitor) {
  --el-dialog-bg-color: #f7f7f3;
  --el-dialog-border-radius: 1rem;
  display: flex;
  flex-direction: column;
  max-height: 92vh;
  overflow: hidden;
  padding: 0;
}
:global(.assessment-monitor .el-dialog__header) {
  padding: 0;
  flex: 0 0 auto;
  background: #fff;
  border-bottom: 1px solid #e7e5de;
}
:global(.assessment-monitor .el-dialog__headerbtn) {
  width: 2.5rem;
  height: 2.5rem;
  top: 0.65rem;
  right: 0.6rem;
}
:global(.assessment-monitor .el-dialog__body) {
  min-height: 0;
  overflow-y: auto;
  scrollbar-gutter: stable;
  padding: 0;
}
:global(.assessment-monitor .el-dialog__footer) {
  border-top: 1px solid #e7e5de;
  background: #fff;
  padding: 0.72rem 1.5rem;
}
.monitor-heading,
.monitor-content {
  --monitor-ink: #282b28;
  --monitor-muted: #5d5f58;
  --monitor-line: #e7e5de;
  --monitor-paper: #fff;
  --monitor-accent: #514a88;
  --monitor-accent-soft: #eeedf6;
  color: var(--monitor-ink);
}
.monitor-heading,
.monitor-brand,
.monitor-title-row,
.monitor-actions,
.monitor-hero-top,
.monitor-hero-number,
.monitor-section-heading,
.monitor-filters,
.monitor-student-meta {
  display: flex;
  align-items: center;
}
.monitor-heading {
  justify-content: space-between;
  gap: 0.8rem 1.3rem;
  padding: 0.85rem 3.4rem 0.85rem 1.5rem;
  flex-wrap: wrap;
}
.monitor-brand {
  gap: 0.8rem;
  min-width: 0;
}
.monitor-brand-icon,
.monitor-section-icon {
  display: grid;
  place-items: center;
  flex: none;
  background: var(--monitor-accent-soft);
  color: var(--monitor-accent);
}
.monitor-brand-icon {
  width: 2.85rem;
  height: 2.85rem;
  border-radius: 0.8rem;
}
.monitor-scope,
.monitor-secondary,
.monitor-refresh {
  margin: 0;
  color: var(--monitor-muted, #5d5f58);
  font-size: 0.82rem;
  line-height: 1.5;
}
.monitor-title-row {
  gap: 0.55rem;
  flex-wrap: wrap;
  margin: 0.12rem 0 0.18rem;
}
.monitor-visually-hidden {
  position: absolute;
  width: 1px;
  height: 1px;
  clip-path: inset(50%);
  overflow: hidden;
}
.monitor-title-row h2 {
  margin: 0;
  font-weight: 680;
  font-size: 1.3rem;
  line-height: 1.35;
  overflow-wrap: anywhere;
}
.monitor-phase {
  display: inline-flex;
  align-items: center;
  gap: 0.35rem;
  padding: 0.15rem 0.55rem;
  border-radius: 99px;
  background: #f1efea;
  color: #53554e;
  font-size: 0.75rem;
  white-space: nowrap;
}
.monitor-phase::before {
  content: '';
  width: 0.38rem;
  height: 0.38rem;
  border-radius: 50%;
  background: currentColor;
}
.monitor-phase[data-phase='active'] {
  color: #245e49;
  background: #e6f2e9;
}
.monitor-phase[data-phase='upcoming'] {
  color: var(--monitor-accent);
  background: var(--monitor-accent-soft);
}
.monitor-actions {
  gap: 0.42rem;
  flex-wrap: wrap;
}
.monitor-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
.monitor-actions :deep(.el-button > span) {
  gap: 0.35rem;
}
.monitor-header-actions {
  display: grid;
  justify-items: end;
  gap: 0.27rem;
}
.monitor-refresh {
  font-size: 0.74rem;
  font-variant-numeric: tabular-nums;
}
.monitor-content {
  min-height: 7rem;
  padding: 1.05rem 1.5rem 0.95rem;
}
.monitor-content :deep(.el-alert) {
  margin-bottom: 0.85rem;
}
.monitor-hero {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 9.1rem;
  align-items: center;
  gap: 1.5rem;
  padding: 1rem 1.35rem;
  border: 1px solid var(--monitor-line);
  border-radius: 0.9rem;
  background: var(--monitor-paper);
  box-shadow: 0 1px 2px #25291f0a;
}
.monitor-hero-top {
  gap: 0.45rem 1rem;
  flex-wrap: wrap;
  justify-content: space-between;
}
.monitor-hero-top h3 {
  color: var(--monitor-muted);
  margin: 0;
  font-size: 0.91rem;
  font-weight: 650;
}
.monitor-hero-number {
  margin: 0.25rem 0 0.62rem;
  align-items: baseline;
  gap: 0.3rem 0.9rem;
  flex-wrap: wrap;
  font-variant-numeric: tabular-nums;
}
.monitor-hero-number > strong {
  font-size: clamp(2.35rem, 4vw, 3.45rem);
  line-height: 1.05;
  letter-spacing: -0.04em;
}
.monitor-hero-number small {
  color: var(--monitor-muted);
  font-size: 0.48em;
  font-weight: 550;
  margin-left: 0.18em;
}
.monitor-hero-number > span {
  color: var(--monitor-muted);
  font-size: 0.92rem;
}
.monitor-progress-bar {
  display: flex;
  height: 0.63rem;
  border-radius: 99px;
  overflow: hidden;
  background: #eeede6;
}
.monitor-progress-bar > span {
  flex-basis: 0;
  background: var(--segment);
}
.monitor-progress-bar [data-state='submitted'],
.monitor-legend [data-state='submitted'] {
  --segment: #557a47;
}
.monitor-progress-bar [data-state='in_progress'],
.monitor-legend [data-state='in_progress'] {
  --segment: #c59546;
}
.monitor-progress-bar [data-state='other'],
.monitor-legend [data-state='other'] {
  --segment: #bcb9ae;
}
.monitor-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 0.3rem 1.1rem;
  margin: 0.55rem 0 0;
  padding: 0;
  list-style: none;
}
.monitor-legend li {
  display: inline-flex;
  align-items: center;
  gap: 0.32rem;
  font-size: 0.8rem;
  color: var(--monitor-muted);
}
.monitor-legend i {
  width: 0.48rem;
  height: 0.48rem;
  border-radius: 0.16rem;
  background: var(--segment);
}
.monitor-legend strong {
  color: var(--monitor-ink);
  font-variant-numeric: tabular-nums;
}
.monitor-ring {
  position: relative;
  width: 8.45rem;
  justify-self: end;
}
.monitor-ring svg {
  display: block;
  width: 100%;
}
.monitor-ring circle {
  fill: none;
  stroke-width: 10;
}
.monitor-ring-track {
  stroke: #edece5;
}
.monitor-ring-value {
  stroke: #557a47;
}
.monitor-ring > div {
  position: absolute;
  inset: 0;
  display: grid;
  place-content: center;
  text-align: center;
}
.monitor-ring strong {
  font-size: 2rem;
  line-height: 1.05;
  font-variant-numeric: tabular-nums;
}
.monitor-ring span {
  color: var(--monitor-muted);
  font-size: 0.74rem;
  margin-top: 0.2rem;
}
.monitor-section-heading {
  gap: 0.58rem;
  margin: 1.17rem 0 0.62rem;
  flex-wrap: wrap;
}
.monitor-section-icon {
  width: 2rem;
  height: 2rem;
  border-radius: 0.55rem;
}
.monitor-section-heading h3 {
  font-size: 1.07rem;
  margin: 0;
}
.monitor-section-heading > span:last-child {
  color: var(--monitor-muted);
  font-size: 0.78rem;
}
.monitor-content [data-state] {
  --state-ink: #50534b;
  --state-fill: #f2f1ec;
  --state-avatar: #e5e3da;
  --state-accent: #888c80;
}
.monitor-content [data-state='not_started'] {
  --state-ink: #365e72;
  --state-fill: #edf3f6;
  --state-avatar: #deebf2;
  --state-accent: #7094a7;
}
.monitor-content [data-state='in_progress'] {
  --state-ink: #735019;
  --state-fill: #f8f0df;
  --state-avatar: #f2e5c8;
  --state-accent: #c59546;
}
.monitor-content [data-state='submitted'] {
  --state-ink: #375d36;
  --state-fill: #eef3e8;
  --state-avatar: #e2ecda;
  --state-accent: #63905c;
}
.monitor-content [data-state='closed'] {
  --state-ink: #794a41;
  --state-fill: #f7eeeb;
  --state-avatar: #efdfd9;
  --state-accent: #ad7a6d;
}
.monitor-overview {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 0.63rem;
}
.monitor-overview button {
  min-width: 0;
  display: grid;
  gap: 0.28rem;
  border: 1px solid transparent;
  border-radius: 0.65rem;
  background: var(--state-fill);
  color: var(--state-ink);
  padding: 0.65rem 0.7rem;
  text-align: left;
  font: inherit;
  cursor: pointer;
  transition: border-color 140ms ease;
}
.monitor-overview button > span {
  display: flex;
  align-items: center;
  gap: 0.32rem;
  font-size: 0.79rem;
  font-weight: 650;
  line-height: 1.3;
}
.monitor-overview button svg {
  flex: none;
}
.monitor-overview button strong {
  font-size: 1.79rem;
  line-height: 1.05;
  font-variant-numeric: tabular-nums;
  color: var(--monitor-ink);
}
.monitor-overview button small {
  font-size: 0.72rem;
  line-height: 1.35;
}
.monitor-overview button:is(:hover, [aria-pressed='true']) {
  border-color: var(--state-accent);
}
.monitor-overview button[aria-pressed='true'] {
  box-shadow: inset 0 -2px var(--state-accent);
}
.monitor-filters {
  gap: 0.6rem;
  flex-wrap: wrap;
  padding: 0.58rem 0;
  border-block: 1px solid var(--monitor-line);
}
.monitor-filters .el-input {
  width: min(100%, 14rem);
}
.monitor-result-count {
  margin-left: auto;
  color: var(--monitor-muted);
  font-size: 0.8rem;
  font-variant-numeric: tabular-nums;
}
.monitor-view-switch {
  display: inline-flex;
  align-items: center;
  gap: 0.12rem;
  padding: 0.17rem;
  border: 1px solid var(--monitor-line);
  border-radius: 0.55rem;
  background: #efeee8;
}
.monitor-view-switch button,
.monitor-reset {
  display: inline-flex;
  align-items: center;
  gap: 0.3rem;
  border: 0;
  border-radius: 0.36rem;
  background: transparent;
  color: var(--monitor-muted);
  padding: 0.3rem 0.5rem;
  font: inherit;
  font-size: 0.8rem;
  cursor: pointer;
}
.monitor-view-switch button[aria-pressed='true'] {
  color: var(--monitor-accent);
  background: #fff;
  box-shadow: 0 1px 2px #25291f18;
}
.monitor-reset {
  color: var(--monitor-accent);
  text-decoration: underline;
  text-underline-offset: 0.15em;
}
.monitor-content button:focus-visible {
  outline: 2px solid var(--monitor-accent);
  outline-offset: 2px;
}
.monitor-filters :deep(.el-button[aria-pressed='true']) {
  color: var(--monitor-accent);
  background: var(--monitor-accent-soft);
  border-color: #dad5e9;
}
.monitor-roster {
  margin-top: 0.75rem;
}
.monitor-board {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 0.6rem;
  list-style: none;
  margin: 0.22rem 0 0;
  padding: 0;
}
.monitor-board li {
  display: flex;
  align-items: center;
  gap: 0.57rem;
  padding: 0.56rem 0.57rem;
  min-width: 0;
  background: var(--monitor-paper);
  border: 1px solid var(--monitor-line);
  border-inline-start: 3px solid var(--state-accent);
  border-radius: 0.58rem;
}
.monitor-avatar {
  display: grid;
  place-items: center;
  width: 2.12rem;
  height: 2.12rem;
  flex: none;
  border-radius: 50%;
  color: var(--state-ink);
  background: var(--state-avatar);
  font-weight: 650;
  font-size: 0.88rem;
}
.monitor-student {
  min-width: 0;
}
.monitor-student > strong {
  font-size: 0.97rem;
  line-height: 1.3;
  overflow-wrap: anywhere;
}
.monitor-student-meta {
  flex-wrap: wrap;
  gap: 0.19rem 0.47rem;
  margin-top: 0.2rem;
}
.monitor-student-number {
  color: var(--monitor-muted);
  font-size: 0.75rem;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.monitor-board-status {
  display: inline-flex;
  align-items: center;
  gap: 0.28rem;
  padding: 0.12rem 0.45rem;
  background: var(--state-fill);
  border-radius: 99px;
  color: var(--state-ink);
  font-size: 0.73rem;
  line-height: 1.38;
}
.monitor-board-status svg {
  flex: none;
}
.monitor-roster :deep(.el-table) {
  border: 1px solid var(--monitor-line);
  border-radius: 0.65rem;
}
.monitor-alert {
  margin: 0;
  color: #804815;
  font-size: 0.85rem;
}
.monitor-empty {
  margin: 0;
  padding: 1.45rem 0.9rem;
  border: 1px dashed var(--monitor-line);
  border-radius: 0.65rem;
  background: var(--monitor-paper);
  color: var(--monitor-muted);
  text-align: center;
  font-size: 0.9rem;
}
.monitor-note {
  margin-top: 0.7rem;
}
@media (max-width: 970px) {
  .monitor-overview {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .monitor-board {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 680px) {
  .monitor-heading {
    padding-left: 0.8rem;
  }
  .monitor-content {
    padding-inline: 0.8rem;
  }
  .monitor-hero {
    padding-inline: 0.8rem;
    grid-template-columns: minmax(0, 1fr) 4.9rem;
    gap: 0.6rem;
  }
  .monitor-ring {
    width: 4.7rem;
  }
  .monitor-ring strong {
    font-size: 1.3rem;
  }
  .monitor-ring span {
    font-size: 0.62rem;
  }
  .monitor-board {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (prefers-reduced-motion: reduce) {
  .monitor-overview button {
    transition: none;
  }
}
</style>
