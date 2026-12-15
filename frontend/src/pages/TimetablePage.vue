<script setup lang="ts">
import { computed, ref, watch, onUnmounted } from 'vue';
import { ChevronLeft, ChevronRight, Download, Plus, Printer, Upload } from 'lucide-vue-next';
import { useRouter } from 'vue-router';
import { downloadFile, request, runAction } from '../api';
import { printTimetable } from '../printTimetable';
import { appState, termClasses, termPeriods, selectedTerm } from '../store';
import { dateString, statusLabel, clockTime } from '../utils';
import type { Lesson } from '../types';
import PageHeading from '../components/PageHeading.vue';
import ImportDialog from '../components/ImportDialog.vue';
import AdjustLessonDialog from '../components/AdjustLessonDialog.vue';
import NewLessonDialog from '../components/NewLessonDialog.vue';
import AddTimetableEntryDialog from '../components/AddTimetableEntryDialog.vue';
import TimetableHandoverDialog from '../components/TimetableHandoverDialog.vue';
const router = useRouter(),
  week = ref(1),
  classId = ref(''),
  teacherId = ref(''),
  roomId = ref(''),
  daysOff = ref<Record<string, string>>({}),
  lessons = ref<Lesson[]>([]),
  importOpen = ref(false),
  adjustOpen = ref(false),
  adjusted = ref<Lesson | null>(null),
  newLesson = ref(false),
  addEntry = ref(false),
  handoverOpen = ref(false),
  inspectedLesson = ref<Lesson | null>(null),
  detailOpen = ref(false),
  loading = ref(false);
const timetableTable = ref<HTMLTableElement | null>(null);
const exporting = ref(false);
const loaded = ref(false);
import AdminSchedule from '../components/AdminSchedule.vue';
import type { Planning } from '../planning';
const planner = ref<InstanceType<typeof AdminSchedule>>();
const plan = ref<Planning>();
const canEdit = computed(
  () => !!plan.value && (administrator.value || plan.value.mode !== 'central'),
);
const occupancy = ref(false);
const selectedDay = ref('');
const roomsAt = computed(() => {
  const map = new Map<string, Lesson[]>();
  for (const l of lessons.value) {
    if (!l.room_id || l.status === 'cancelled' || l.lesson_date !== selectedDay.value) continue;
    for (const p of termPeriods.value) {
      const at = (v: string) => Date.parse(selectedDay.value + 'T' + v.slice(0, 5) + ':00+08:00');
      if (
        Date.parse(l.scheduled_at) < at(p.ends_at) &&
        Date.parse(l.scheduled_ends_at) > at(p.starts_at)
      ) {
        const k = l.room_id + '-' + p.id;
        map.set(k, [...(map.get(k) || []), l]);
      }
    }
  }
  return map;
});
const administrator = computed(() => appState.user?.role === 'admin');
const teacherOptions = computed(() => [
  ...new Map(lessons.value.map((lesson) => [lesson.teacher_id, lesson.teacher_name])).entries(),
]);
const timetableTitle = computed(() => (administrator.value ? '全校课表' : '我的课表'));
const canSchedule = computed(
  () =>
    canEdit.value &&
    (!administrator.value || plan.value?.mode !== 'teacher') &&
    !!appState.termId &&
    termClasses.value.length > 0 &&
    termPeriods.value.length > 0 &&
    selectedTerm.value?.status === 'active',
);
import RuleEditor from '../components/RuleEditor.vue';
const now = ref(Date.now());
const timer = window.setInterval(() => (now.value = Date.now()), 15000);
onUnmounted(() => window.clearInterval(timer));
const expired = (l: Lesson) =>
  l.status === 'scheduled' && Date.parse(l.scheduled_ends_at) <= now.value;
const labelFor = (l: Lesson) =>
  expired(l)
    ? '已过期未开课'
    : l.status === 'scheduled' && Date.parse(l.scheduled_at) <= now.value
      ? '已到上课时间'
      : statusLabel(l.status);
const publishedOpen = ref(false),
  editing = ref<Lesson | null>(null);
const published = computed(() => {
  const groups = new Map<string, Lesson[]>();
  if (selectedTerm.value?.status !== 'active') return groups;
  for (const l of lessons.value) {
    if (!l.origin_entry_id || !movable(l) || Number(l.individually_adjusted)) continue;
    const list = groups.get(l.origin_entry_id) ?? [];
    list.push(l);
    groups.set(l.origin_entry_id, list);
  }
  return groups;
});
const series = (l: Lesson | null) => published.value.get(l?.origin_entry_id || '') || [];
const nextRule = computed(() =>
  series(inspectedLesson.value).find(
    (l) => l.lesson_date >= (inspectedLesson.value?.lesson_date || ''),
  ),
);
function editRule(row: Lesson) {
  detailOpen.value = false;
  publishedOpen.value = false;
  editing.value = row;
}
function ruleSaved() {
  editing.value = null;
  void load();
}
const canAdjust = computed(
  () =>
    canEdit.value &&
    !!inspectedLesson.value &&
    inspectedLesson.value.status === 'scheduled' &&
    Date.parse(inspectedLesson.value.scheduled_at) > now.value &&
    (administrator.value || inspectedLesson.value.teacher_id === String(appState.user?.id)),
);
let loadSequence = 0;
const mode = ref<'week' | 'month' | 'term'>('week');
const weekend = ref(false),
  compact = ref(false);
const first = computed(() => selectedTerm.value?.first_week_monday || dateString());
const weekOf = (day: string) =>
  Math.floor((Date.parse(day) - Date.parse(first.value)) / 604800000) + 1;
const maxWeek = computed(() =>
  Math.min(54, Math.max(1, weekOf(selectedTerm.value?.ends_on || first.value))),
);
const bounded = (w: number) => Math.max(1, Math.min(maxWeek.value, w));
const currentWeek = computed(() => bounded(weekOf(dateString())));
const offsetDay = (day: string, n: number) =>
  new Date(Date.parse(day) + n * 86400000).toISOString().slice(0, 10);
const month = ref('');
function changeView(v: 'week' | 'month' | 'term') {
  if (v === 'month')
    month.value = offsetDay(
      first.value,
      (week.value - 1) * 7 +
        (week.value === weekOf(dateString())
          ? new Date(dateString()).getUTCDay() === 0
            ? 6
            : new Date(dateString()).getUTCDay() - 1
          : 3),
    ).slice(0, 7);
  mode.value = v;
}
const monthDays = computed(() => {
  if (!month.value) return [];
  const start = month.value + '-01';
  const leading = (new Date(start).getUTCDay() + 6) % 7;
  return Array.from({ length: 42 }, (_, i) => offsetDay(start, i - leading)).slice(
    0,
    offsetDay(start, 28 - leading).slice(0, 7) !== month.value
      ? 28
      : offsetDay(start, 35 - leading).slice(0, 7) === month.value
        ? 42
        : 35,
  );
});
function shiftMonth(step: number) {
  const dt = new Date(month.value + '-01');
  dt.setUTCMonth(dt.getUTCMonth() + step);
  month.value = dt.toISOString().slice(0, 7);
}
const inTerm = (day: string) =>
  !!selectedTerm.value && day >= selectedTerm.value.starts_on && day <= selectedTerm.value.ends_on;
function jump(w: number) {
  week.value = bounded(w);
  mode.value = 'week';
}
const byDay = computed(() => {
  const index = new Map<string, Lesson[]>();
  for (const l of filtered.value) {
    const rows = index.get(l.lesson_date) || [];
    rows.push(l);
    index.set(l.lesson_date, rows);
  }
  return index;
});
const dayRows = (day: string) => byDay.value.get(day) || [];
const hasWeekend = computed(() =>
  [5, 6].some((i) =>
    dayRows(offsetDay(days.value[0].date, i)).some((l) => l.status !== 'cancelled'),
  ),
);
const shownDays = computed(() => days.value.slice(0, weekend.value || hasWeekend.value ? 7 : 5));
const summary = computed(() =>
  filtered.value.filter(
    (l) =>
      mode.value === 'term' ||
      (mode.value === 'month'
        ? l.lesson_date.startsWith(month.value)
        : weekOf(l.lesson_date) === week.value),
  ),
);
const stats = computed(() =>
  ['scheduled', 'expired', 'in_progress', 'completed', 'cancelled'].map((status) => ({
    label: status === 'expired' ? '已过期未开课' : statusLabel(status),
    n: summary.value.filter((l) => (expired(l) ? 'expired' : l.status) === status).length,
  })),
);
const grid = computed(() => {
  const rows = new Map<string, Lesson[][]>();
  for (const l of filtered.value) {
    const i = weekOf(l.lesson_date) - 1;
    if (i < 0 || i >= maxWeek.value) continue;
    if (!rows.has(l.class_id))
      rows.set(
        l.class_id,
        Array.from({ length: maxWeek.value }, () => []),
      );
    rows.get(l.class_id)![i].push(l);
  }
  return termClasses.value
    .filter(
      (cls) =>
        (!classId.value || classId.value === cls.id) &&
        (!(teacherId.value || roomId.value) || rows.has(cls.id)),
    )
    .map((cls) => ({
      cls,
      weeks: rows.get(cls.id) || Array.from({ length: maxWeek.value }, (): Lesson[] => []),
    }));
});
function tally(rows: Lesson[]) {
  const count = rows.filter((l) => l.status !== 'cancelled').length;
  return count
    ? rows.filter((l) => l.status === 'completed').length + '/' + count
    : rows.length
      ? '停'
      : '—';
}
const seed = ref<{ weekday: number; periodNo: number; lesson?: Lesson }>();
function createAt(day: string, periodNo: number, lesson?: Lesson) {
  if (!canSchedule.value || !inTerm(day) || daysOff.value[day] || day < dateString()) return;
  seed.value = { weekday: ((new Date(day).getUTCDay() + 6) % 7) + 1, periodNo, lesson };
  if (administrator.value) planner.value?.start(seed.value);
  else addEntry.value = true;
}
const dragged = ref<Lesson | null>(null),
  target = ref<{ date: string; periodId: string; roomId?: string }>();
const movable = (l: Lesson) =>
  canEdit.value &&
  l.status === 'scheduled' &&
  Date.parse(l.scheduled_at) > now.value &&
  (administrator.value || l.teacher_id === String(appState.user?.id));
function drop(e: DragEvent, date: string, periodId: string, no: number) {
  const l = dragged.value;
  dragged.value = null;
  if (!l || !movable(l) || !inTerm(date) || daysOff.value[date] || date < dateString()) return;
  if (e.ctrlKey) {
    createAt(date, no, l);
    return;
  }
  if (l.lesson_date === date && l.period_id === periodId) return;
  adjust(l, { date, periodId });
}
interface Change {
  type: string;
  reason: string;
  old_date: string;
  new_date: string;
  old_period: string;
  old_room: string;
  created_at: string;
}
const changes = ref<Change[]>([]);
const historyError = ref(false);
async function history(l: Lesson) {
  changes.value = [];
  historyError.value = false;
  try {
    const rows = await request<Change[]>('/lessons/' + l.id + '/adjustments');
    if (inspectedLesson.value?.id === l.id) changes.value = rows;
  } catch {
    if (inspectedLesson.value?.id === l.id) historyError.value = true;
  }
}
const monday = computed(() => {
  const date = new Date(`${selectedTerm.value?.first_week_monday || dateString()}T12:00:00`);
  date.setDate(date.getDate() + (week.value - 1) * 7);
  return date;
});
const days = computed(() =>
  Array.from({ length: 7 }, (_, index) => {
    const date = new Date(monday.value);
    date.setDate(date.getDate() + index);
    return {
      date: dateString(date),
      label: ['周一', '周二', '周三', '周四', '周五', '周六', '周日'][index],
    };
  }),
);
const filtered = computed(() =>
  lessons.value.filter(
    (lesson) =>
      termClasses.value.some((schoolClass) => schoolClass.id === lesson.class_id) &&
      (!classId.value || lesson.class_id === classId.value) &&
      (!teacherId.value || lesson.teacher_id === teacherId.value) &&
      (!roomId.value || lesson.room_id === roomId.value),
  ),
);
const cellLessons = (date: string, periodId: string) =>
  dayRows(date).filter((lesson) => lesson.period_id === periodId && lesson.status !== 'cancelled');
async function load() {
  const sequence = ++loadSequence;
  loaded.value = false;
  plan.value = undefined;
  lessons.value = [];
  if (!appState.termId || !selectedTerm.value) {
    lessons.value = [];
    loading.value = false;
    return;
  }
  const start = selectedTerm.value.starts_on,
    end = selectedTerm.value.ends_on;
  loading.value = true;
  await runAction(async () => {
    const [response, schoolDaysOff, planning] = await Promise.all([
      Promise.all(
        Array.from(
          {
            length: Math.ceil((Date.parse(end) - Date.parse(start) + 86400000) / (365 * 86400000)),
          },
          (_, i) =>
            request<Lesson[]>(
              '/timetable?termId=' +
                appState.termId +
                '&start=' +
                offsetDay(start, i * 365) +
                '&end=' +
                (offsetDay(start, i * 365 + 364) < end ? offsetDay(start, i * 365 + 364) : end),
            ),
        ),
      ).then((groups) => groups.flat()),
      request<Record<string, string>>(`/terms/${appState.termId}/days-off`),
      request<Planning>('/timetable/planning/' + appState.termId),
    ]);
    if (sequence === loadSequence) {
      plan.value = planning;
      lessons.value = response;
      daysOff.value = schoolDaysOff;
      loaded.value = true;
    }
  });
  if (sequence === loadSequence) loading.value = false;
}
const printTitle = computed(
  () => `${selectedTerm.value?.name || '学期'} · ${timetableTitle.value} · 第 ${week.value} 周`,
);
const canExport = computed(() => loaded.value && !loading.value && termPeriods.value.length > 0);
async function exportWeek() {
  const query = new URLSearchParams({ termId: appState.termId, week: String(week.value) });
  if (classId.value) query.set('classId', classId.value);
  if (teacherId.value) query.set('teacherId', teacherId.value);
  if (roomId.value) query.set('roomId', roomId.value);
  exporting.value = true;
  try {
    await runAction(() => downloadFile(`/timetable/export?${query}`, `第${week.value}周课表.xlsx`));
  } finally {
    exporting.value = false;
  }
}
function printWeek() {
  if (!timetableTable.value) return;
  const scope =
    termClasses.value.find((schoolClass) => schoolClass.id === classId.value)?.name ||
    (administrator.value ? '全部班级' : '本人授课');
  const table = timetableTable.value;
  void runAction(async () =>
    printTimetable(
      table,
      printTitle.value,
      `${scope} · ${days.value[0].date} — ${shownDays.value[shownDays.value.length - 1].date}`,
    ),
  );
}
watch(
  () => appState.termId,
  () => {
    editing.value = null;
    publishedOpen.value = false;
    classId.value = '';
    teacherId.value = '';
    roomId.value = '';
    daysOff.value = {};
    week.value = 1;
    if (selectedTerm.value) {
      week.value = currentWeek.value;
      mode.value = 'week';
      detailOpen.value = false;
      adjustOpen.value = false;
      addEntry.value = false;
    }
  },
  { immediate: true },
);
watch([() => appState.termId], load, { immediate: true });
function inspect(lesson: Lesson) {
  now.value = Date.now();
  inspectedLesson.value = lesson;
  void history(lesson);
  detailOpen.value = true;
}
function adjust(lesson: Lesson, to?: { date: string; periodId: string; roomId?: string }) {
  target.value = to;
  detailOpen.value = false;
  adjusted.value = lesson;
  adjustOpen.value = true;
}
</script>
<template>
  <PageHeading
    :title="timetableTitle"
    :subtitle="
      administrator
        ? '点击「学期排课」新增或导入课表。拖动未来课次到另一节课上可交换时间和地点。'
        : '查看和安排自己的课次。上下课时间以管理员设置的作息为准。'
    "
    ><el-button
      v-if="appState.user?.role === 'admin'"
      :disabled="!appState.termId"
      @click="router.push('/school-times')"
      >作息设置</el-button
    ><el-button v-if="administrator" :disabled="!termClasses.length" @click="handoverOpen = true"
      >移交旧课表</el-button
    ><el-button v-if="!administrator" :disabled="!termClasses.length" @click="newLesson = true"
      >临时开课</el-button
    ><el-button
      v-if="!administrator"
      :icon="Upload"
      :disabled="!canSchedule"
      @click="importOpen = true"
      >导入课表</el-button
    ><el-button
      v-if="!administrator"
      type="primary"
      :icon="Plus"
      :disabled="!canSchedule"
      @click="
        seed = undefined;
        addEntry = true;
      "
      >添加课次</el-button
    ><AdminSchedule
      v-if="administrator && plan"
      ref="planner"
      :key="appState.termId"
      :plan="plan"
      :week="week"
      :days-off="daysOff"
      :lessons="lessons"
      @draft="plan.draft = $event"
      @mode="plan.mode = $event"
      @saved="load"
    />
  </PageHeading>
  <el-alert
    v-if="!administrator && plan?.mode === 'central'"
    type="info"
    :closable="false"
    title="本学期由管理员统一排课，如需调整请联系管理员。"
  />
  <div class="term-bar">
    <el-button v-if="administrator" :disabled="!loaded" @click="publishedOpen = true"
      >已发布规则</el-button
    >
    <el-button
      v-if="administrator"
      @click="
        selectedDay = days.find((d) => d.date === dateString())?.date || days[0].date;
        occupancy = true;
      "
      >机房占用</el-button
    >
    <el-drawer v-model="occupancy" title="机房占用 · 按本学期课表统计" size="min(920px,96vw)">
      <el-select v-model="selectedDay" aria-label="占用日期"
        ><el-option
          v-for="day in days"
          :key="day.date"
          :label="day.label + ' ' + day.date"
          :value="day.date"
      /></el-select>
      <p v-if="daysOff[selectedDay]">停课：{{ daysOff[selectedDay] }}</p>
      <el-table :data="appState.catalogs.rooms.filter((r) => r.kind === 'lab')"
        ><el-table-column label="机房" prop="name" fixed width="136" /><el-table-column
          v-for="p in termPeriods"
          :key="p.id"
          :label="p.label"
          min-width="125"
          ><template #default="{ row }"
            ><span v-if="!roomsAt.has(row.id + '-' + p.id)">未排课</span>
            <div v-for="l in roomsAt.get(row.id + '-' + p.id)" :key="l.id">
              {{ l.class_name }} · {{ l.teacher_name }}
            </div></template
          ></el-table-column
        ></el-table
      >
    </el-drawer>
    <div class="view-tabs" role="group" aria-label="课表视图">
      <button
        v-for="tab in ['week', 'month', 'term'] as const"
        :key="tab"
        :aria-pressed="mode === tab"
        @click="changeView(tab)"
      >
        {{ { week: '周课表', month: '月历', term: '学期总览' }[tab] }}
      </button>
    </div>
    <span v-if="selectedTerm">{{ selectedTerm.name }} · 共 {{ maxWeek }} 周</span>
    <span v-for="st in stats" :key="st.label"
      >{{ st.label }} <b>{{ loaded ? st.n : '—' }}</b></span
    >
    <el-button text @click="load" :loading="loading">刷新课表</el-button>
  </div>
  <div class="panel filter-bar calendar-controls">
    <template v-if="mode === 'week'">
      <el-button
        :icon="ChevronLeft"
        aria-label="上一周"
        :disabled="week <= 1"
        @click="week--"
      /><select aria-label="教学周" v-model.number="week">
        <option v-for="w in maxWeek" :key="w" :value="w">
          第 {{ w }} 周 · {{ w % 2 ? '单周' : '双周' }}
        </option></select
      ><el-button
        :icon="ChevronRight"
        aria-label="下一周"
        :disabled="week >= maxWeek"
        @click="week++"
      /><span class="muted"
        >{{ days[0].date.slice(5) }} — {{ shownDays[shownDays.length - 1].date.slice(5) }}</span
      >
      <el-checkbox
        :model-value="hasWeekend || weekend"
        @update:model-value="weekend = !!$event"
        :disabled="hasWeekend"
        :label="hasWeekend ? '周末有课' : '显示周末'"
      /><el-checkbox v-model="compact" label="紧凑" />
    </template>
    <template v-if="mode === 'month'"
      ><el-button
        :icon="ChevronLeft"
        aria-label="上月"
        :disabled="month <= (selectedTerm?.starts_on || '').slice(0, 7)"
        @click="shiftMonth(-1)" /><strong>{{ month }}</strong
      ><el-button
        :icon="ChevronRight"
        aria-label="下月"
        :disabled="month >= (selectedTerm?.ends_on || '').slice(0, 7)"
        @click="shiftMonth(1)"
    /></template>
    <el-button @click="jump(currentWeek)">回到本周</el-button
    ><el-select v-model="classId" clearable placeholder="全部班级" class="push-right"
      ><el-option
        v-for="schoolClass in termClasses"
        :key="schoolClass.id"
        :value="schoolClass.id"
        :label="schoolClass.name"
    /></el-select>
    <el-select
      v-if="administrator"
      v-model="teacherId"
      clearable
      filterable
      placeholder="全部教师"
      aria-label="筛选教师"
      class="timetable-filter"
    >
      <el-option v-for="[id, name] in teacherOptions" :key="id" :label="name" :value="id" />
    </el-select>
    <el-select
      v-if="administrator"
      v-model="roomId"
      clearable
      filterable
      placeholder="全部地点"
      aria-label="筛选上课地点"
      class="timetable-filter"
    >
      <el-option
        v-for="room in appState.catalogs.rooms"
        :key="room.id"
        :label="room.name"
        :value="room.id"
      />
    </el-select>
    <el-button
      v-if="mode === 'week'"
      :icon="Download"
      :disabled="!canExport"
      :loading="exporting"
      @click="exportWeek"
      >导出本周 Excel</el-button
    >
    <el-button v-if="mode === 'week'" :icon="Printer" :disabled="!canExport" @click="printWeek"
      >A4 横向打印</el-button
    >
  </div>
  <section v-if="mode === 'month'" class="panel month-board" v-loading="loading">
    <strong v-for="n in '一二三四五六日'" :key="n">周{{ n }}</strong>
    <button
      v-for="day in monthDays"
      :key="day"
      :class="{ faded: !day.startsWith(month), current: day === dateString() }"
      :disabled="!inTerm(day)"
      @click="
        weekend = true;
        jump(weekOf(day));
      "
    >
      <b>{{ Number(day.slice(8)) }}</b
      ><small v-if="daysOff[day]">停课 · {{ daysOff[day] }}</small>
      <span v-for="lesson in dayRows(day).slice(0, 2)" :key="lesson.id" :class="lesson.status"
        >{{ clockTime(lesson.scheduled_at) }} {{ lesson.class_name }}</span
      >
      <small v-if="dayRows(day).length > 2">共 {{ dayRows(day).length }} 节（含取消）</small>
    </button>
  </section>
  <section v-else-if="mode === 'term'" class="panel semester" v-loading="loading">
    <p>已完成 / 有效课次　·　停：全部取消　·　点击格子查看班级周课表</p>
    <table>
      <thead>
        <tr>
          <th>班级</th>
          <th v-for="w in maxWeek" :key="w">
            <button @click="jump(w)">第{{ w }}周</button>
          </th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in grid" :key="row.cls.id">
          <th>{{ row.cls.name }}</th>
          <td v-for="(entries, i) in row.weeks" :key="i">
            <button
              :class="{
                has: entries.length,
                done:
                  entries.some((l) => l.status === 'completed') &&
                  entries.every((l) => l.status === 'completed' || l.status === 'cancelled'),
              }"
              @click="
                classId = row.cls.id;
                jump(i + 1);
              "
            >
              {{ tally(entries) }}
            </button>
          </td>
        </tr>
      </tbody>
    </table>
    <p v-if="loaded && !grid.length">当前筛选范围没有班级。</p>
  </section>
  <section
    v-else
    class="panel timetable-panel studio-week"
    :class="{ compact }"
    v-loading="loading"
  >
    <table ref="timetableTable" class="timetable">
      <thead>
        <tr>
          <th>节次 / 时间</th>
          <th
            v-for="day in shownDays"
            :key="day.date"
            :class="{ today: day.date === dateString() }"
          >
            {{ day.label }}<small>{{ day.date.slice(5) }}</small>
            <small v-if="daysOff[day.date]" :title="daysOff[day.date]" class="school-day-off"
              >停课</small
            >
          </th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="period in termPeriods" :key="period.id">
          <th>
            {{ period.label
            }}<small>{{ period.starts_at.slice(0, 5) }}—{{ period.ends_at.slice(0, 5) }}</small>
          </th>
          <td
            v-for="day in shownDays"
            :key="day.date"
            :class="{
              today: day.date === dateString(),
              off: daysOff[day.date] || !inTerm(day.date),
              dropzone:
                dragged && inTerm(day.date) && !daysOff[day.date] && day.date >= dateString(),
            }"
            @dragover.prevent
            @drop.prevent="drop($event, day.date, period.id, period.period_no)"
          >
            <button
              v-if="
                canSchedule &&
                inTerm(day.date) &&
                !daysOff[day.date] &&
                Date.parse(day.date + 'T' + period.starts_at.slice(0, 5) + ':00+08:00') >
                  Date.now() &&
                !cellLessons(day.date, period.id).length
              "
              class="slot-add"
              :aria-label="'添加' + day.date + period.label"
              @click="createAt(day.date, period.period_no)"
            >
              ＋
            </button>
            <button
              v-for="lesson in cellLessons(day.date, period.id)"
              :key="lesson.id"
              class="timetable-event"
              type="button"
              :class="[lesson.status, { classroom: lesson.venue === 'classroom' }]"
              :draggable="movable(lesson)"
              @dragstart="
                dragged = lesson;
                $event.dataTransfer?.setData('text/plain', lesson.id);
              "
              @drop="
                if (
                  administrator &&
                  dragged &&
                  dragged.id !== lesson.id &&
                  movable(lesson) &&
                  !$event.ctrlKey
                ) {
                  $event.stopPropagation();
                  $event.preventDefault();
                  planner?.swap(dragged, lesson);
                  dragged = null;
                }
              "
              @dragend="dragged = null"
              :aria-label="`${day.label} ${period.label} ${lesson.class_name} ${lesson.course_name}，查看课次详情`"
              @click="inspect(lesson)"
            >
              <strong
                >{{ lesson.class_name }}
                <small v-if="lesson.status !== 'scheduled' || expired(lesson)">{{
                  labelFor(lesson)
                }}</small></strong
              ><span>{{ lesson.course_name }} · {{ lesson.room_name || '地点待确认' }}</span>
              <small v-if="administrator">{{ lesson.teacher_name }}</small>
              <small
                v-if="
                  clockTime(lesson.scheduled_at) !== period.starts_at.slice(0, 5) ||
                  clockTime(lesson.scheduled_ends_at) !== period.ends_at.slice(0, 5)
                "
              >
                已排时间 {{ clockTime(lesson.scheduled_at) }}–{{
                  clockTime(lesson.scheduled_ends_at)
                }}
              </small>
            </button>
          </td>
        </tr>
      </tbody>
    </table>
    <div v-if="!termPeriods.length" class="empty-state">
      {{
        administrator
          ? '先为当前学期设置作息，教师才能排课。'
          : '当前学期未设置作息，请联系管理员。'
      }}
    </div>
    <div v-else-if="!administrator && !termClasses.length" class="empty-state">
      还没有分配任课班级，请联系管理员。
    </div>
  </section>
  <div class="notice">
    {{
      mode === 'week'
        ? '可拖动未来课次，预览后再保存。普通教室以黄色标记。' +
          (administrator ? '' : '按住 Ctrl 拖动可复制课程。')
        : mode === 'month'
          ? '点击日期打开对应周课表，划线表示已取消。'
          : '已取消的课次不计入有效课次。'
    }}
  </div>
  <el-drawer v-model="detailOpen" title="课次详情" size="min(480px,100%)">
    <template v-if="inspectedLesson">
      <h2>{{ inspectedLesson.class_name }} · {{ inspectedLesson.course_name }}</h2>
      <el-descriptions :column="1" border class="timetable-lesson-details">
        <el-descriptions-item label="上课日期">{{
          inspectedLesson.lesson_date
        }}</el-descriptions-item>
        <el-descriptions-item label="节次 / 时间"
          >{{ inspectedLesson.period_label || '临时课堂' }} ·
          {{ clockTime(inspectedLesson.scheduled_at) }}—{{
            clockTime(inspectedLesson.scheduled_ends_at)
          }}</el-descriptions-item
        >
        <el-descriptions-item label="上课地点">{{
          inspectedLesson.room_name || '地点待确认'
        }}</el-descriptions-item>
        <el-descriptions-item label="授课教师">{{
          inspectedLesson.teacher_name
        }}</el-descriptions-item>
        <el-descriptions-item label="课堂状态">{{
          labelFor(inspectedLesson)
        }}</el-descriptions-item>
      </el-descriptions>
      <div class="rule-actions">
        <p v-if="!canEdit">本学期由管理员统一调课，请联系管理员。</p>
        <p v-else-if="!canAdjust">本次已到上课时间或不再待上课，不能调整本次，原记录保留。</p>
        <template v-if="canEdit">
          <p v-if="!inspectedLesson.origin_entry_id">独立课次，未关联学期排课规则。</p>
          <p v-else-if="!nextRule">
            本学期该规则下没有可调整的后续课次。已单独调整的课次不参与批量变更。
          </p>
          <template v-else>
            <p>
              从 {{ nextRule.lesson_date }}（第
              {{ weekOf(nextRule.lesson_date) }} 周）起，可修改本学期后续安排。
            </p>
            <el-button type="primary" @click="editRule(nextRule)">调整后续课程</el-button>
          </template>
        </template>
        <el-button
          v-if="administrator"
          @click="
            detailOpen = false;
            publishedOpen = true;
          "
          >编辑学期排课规则</el-button
        >
      </div>
      <h3>调课记录</h3>
      <p v-if="historyError">记录暂时无法读取。</p>
      <p v-else-if="!changes.length">暂无调整记录</p>
      <p v-for="(change, i) in changes" :key="i">
        {{ change.old_date }} → {{ change.type === 'cancel' ? '取消课程' : change.new_date }} ·
        {{ change.reason }}
        <el-button
          v-if="!i && canAdjust && change.type === 'move' && change.old_period && change.old_room"
          link
          type="primary"
          @click="
            adjust(inspectedLesson, {
              date: change.old_date,
              periodId: change.old_period,
              roomId: change.old_room,
            })
          "
          >恢复至调整前（预览）</el-button
        >
      </p>
    </template>
    <template #footer>
      <el-button @click="detailOpen = false">关闭</el-button>
      <el-button v-if="inspectedLesson" :disabled="!canAdjust" @click="adjust(inspectedLesson)">{{
        administrator ? '代调此课次' : '调整此课次'
      }}</el-button>
      <el-button
        v-if="inspectedLesson && !administrator"
        type="primary"
        @click="router.push(`/classroom/${inspectedLesson.id}`)"
        >进入课堂</el-button
      >
    </template>
  </el-drawer>
  <el-drawer v-model="publishedOpen" title="已发布规则" size="min(640px, 96vw)">
    <p>按排课来源分组，显示下一节可调整的课程。已单独调整的课次不计入。</p>
    <el-empty v-if="!published.size" description="暂无可调整的学期规则" />
    <div v-for="rows in Array.from(published.values())" :key="rows[0].id" class="published-row">
      <div>
        <b>{{ rows[0].class_name }} · {{ rows[0].course_name }}</b>
        <p>
          {{ rows[0].lesson_date }} · {{ rows[0].period_label }} · {{ rows[0].room_name }} ·
          {{ rows[0].teacher_name }} · 余 {{ rows.length }} 节
        </p>
      </div>
      <el-button @click="editRule(rows[0])">编辑规则</el-button>
    </div>
  </el-drawer>
  <RuleEditor
    v-if="editing"
    :lesson="editing"
    :rows="series(editing)"
    :first="first"
    :start="weekOf(editing.lesson_date)"
    :teachers="administrator ? plan?.teachers : undefined"
    @close="editing = null"
    @saved="ruleSaved"
  />
  <ImportDialog v-model="importOpen" kind="timetable" @imported="load" /><AdjustLessonDialog
    v-model="adjustOpen"
    :lesson="adjusted"
    :target="target"
    :lessons="lessons"
    @saved="load"
  /><NewLessonDialog v-model="newLesson" @created="load" />
  <AddTimetableEntryDialog
    v-model="addEntry"
    :week="week"
    :seed="seed"
    :days-off="daysOff"
    @saved="load"
  />
  <TimetableHandoverDialog v-if="administrator" v-model="handoverOpen" @saved="load" />
</template>

<style scoped>
.rule-actions {
  margin: 16px 0 24px;
  line-height: 1.65;
}
.rule-actions p,
.published-row p {
  margin: 8px 0;
  color: var(--el-text-color-regular);
}
.published-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  border-bottom: 1px solid var(--el-border-color-lighter);
  padding: 16px 0;
  gap: 12px;
}
.timetable-filter {
  width: 123px;
}
.school-day-off {
  color: var(--el-color-warning-dark-2);
}
.timetable-lesson-details {
  margin-top: 20px;
}

.term-bar,
.view-tabs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
}
.term-bar {
  gap: 18px;
  margin: 10px 0 16px;
  color: #52666b;
  font-size: 14px;
}
.term-bar b {
  font-size: 17px;
  color: #114c47;
}
.view-tabs {
  background: #dbece9;
  padding: 4px;
  border-radius: 10px;
  margin-right: auto;
}
.view-tabs button,
.semester button,
.month-board button,
.slot-add {
  color: inherit;
  border: 0;
  cursor: pointer;
  background: none;
  font: inherit;
}
.view-tabs button {
  padding: 8px 22px;
  border-radius: 7px;
  font-weight: 600;
}
.view-tabs button[aria-pressed='true'] {
  background: #fff;
  color: #006a5c;
  box-shadow: 0 1px 4px #264f4a18;
}
.calendar-controls {
  gap: 12px;
  flex-wrap: wrap;
}
.calendar-controls select {
  border: 1px solid #c6dedd;
  border-radius: 7px;
  padding: 8px 12px;
  font: inherit;
  color: #105149;
  background: white;
}
.calendar-controls .el-checkbox {
  margin: 0;
}
.calendar-controls .el-select {
  max-width: 155px;
}
.studio-week {
  overflow: auto;
  max-height: 72vh;
  isolation: isolate;
}
.studio-week .timetable {
  min-width: 850px;
  font-size: 15px;
  border-collapse: separate;
  border-spacing: 0;
}
.studio-week .timetable th:first-child,
.semester th:first-child {
  position: sticky;
  left: 0;
  background: #f4faf9;
  z-index: 1;
}
.studio-week .timetable thead th:first-child,
.semester thead th:first-child {
  z-index: 2;
}
.studio-week .timetable th {
  font-weight: 600;
  height: 54px;
  color: #274b4b;
}
.studio-week .timetable small {
  font-size: 12px;
  line-height: 1.6;
}
.studio-week .timetable td {
  height: 75px;
  vertical-align: middle;
}
.studio-week .timetable td.today {
  background: #f1faf6;
}
.studio-week .timetable th.today small {
  color: white;
}
.studio-week .timetable th.today {
  background: #006e61;
  color: white;
}
.studio-week .timetable td.off {
  background: #f2f5f5;
}
.studio-week .timetable td.dropzone:hover {
  box-shadow: inset 0 0 0 2px #139481;
}
.studio-week .timetable-event.scheduled:not(.classroom) {
  background: #e2f5f1;
  border-color: #007768;
  color: #103e38;
}
.studio-week .timetable-event {
  font-size: 14px;
  padding: 8px 12px;
}
.studio-week .timetable-event[draggable='true'] {
  cursor: grab;
}
.studio-week .timetable-event.completed {
  background: #edf1f3;
  color: #506069;
  border-color: #96a8ac;
}
.studio-week .timetable-event.in_progress {
  background: #006e61;
  color: white;
}
.studio-week .timetable-event.in_progress span {
  color: white;
}
.studio-week.compact .timetable td {
  height: 47px;
  padding: 2px;
}
.studio-week.compact .timetable-event {
  font-size: 13px;
  padding: 3px 7px;
}
.slot-add {
  width: 100%;
  min-height: 38px;
  color: #87a5a3;
  border-radius: 6px;
  font-size: 18px;
}
.slot-add:hover,
.slot-add:focus-visible {
  background: #e6f4f0;
  color: #006e61;
}
.month-board {
  display: grid;
  grid-template-columns: repeat(7, minmax(104px, 1fr));
  overflow: auto;
  gap: 1px;
  background: #dfeae9;
  padding: 1px;
}
.month-board strong {
  padding: 11px;
  background: #f3faf9;
  color: #315c56;
  text-align: center;
}
.month-board button {
  background: white;
  text-align: left;
  padding: 10px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-height: 112px;
  color: #25403f;
}
.month-board button:disabled,
.month-board button.faded {
  color: #788585;
  background: #f5f7f8;
}
.month-board button:hover:not(:disabled),
.month-board .current {
  box-shadow: inset 0 0 0 2px #128273;
}
.month-board span {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  width: 100%;
  color: #006b5b;
  font-size: 13px;
}
.month-board .cancelled {
  text-decoration: line-through;
  color: #777;
}
.month-board small {
  color: #955d24;
}
.semester {
  overflow: auto;
  max-height: 70vh;
}
.semester table {
  border-spacing: 4px;
}
.semester th,
.semester td {
  min-width: 65px;
  font-size: 14px;
}
.semester thead th {
  position: sticky;
  top: 0;
  background: white;
  z-index: 1;
}
.semester th:first-child {
  min-width: 130px;
}
.semester button {
  min-width: 100%;
  padding: 10px 6px;
  border-radius: 6px;
  background: #f5f8f8;
}
.semester .has {
  background: #def4ec;
  color: #164e46;
}
.semester .done {
  color: white;
  background: #087268;
}
.semester button:hover {
  outline: 2px solid #e4aa3e;
}
@media print {
  .slot-add {
    display: none;
  }
}
</style>
