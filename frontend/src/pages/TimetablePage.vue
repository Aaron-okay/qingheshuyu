<script setup lang="ts">
import { computed, ref, watch } from 'vue';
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
const administrator = computed(() => appState.user?.role === 'admin');
const teacherOptions = computed(() => [
  ...new Map(lessons.value.map((lesson) => [lesson.teacher_id, lesson.teacher_name])).entries(),
]);
const timetableTitle = computed(() => (administrator.value ? '全校课表' : '我的课表'));
const canSchedule = computed(
  () =>
    !!appState.termId &&
    termClasses.value.length > 0 &&
    termPeriods.value.length > 0 &&
    selectedTerm.value?.status === 'active',
);
const canAdjust = computed(
  () =>
    !!inspectedLesson.value &&
    inspectedLesson.value.status === 'scheduled' &&
    Date.parse(inspectedLesson.value.scheduled_at) > Date.now() &&
    (administrator.value || inspectedLesson.value.teacher_id === String(appState.user?.id)),
);
let loadSequence = 0;
const monday = computed(() => {
  const date = new Date(`${selectedTerm.value?.first_week_monday || dateString()}T12:00:00`);
  date.setDate(date.getDate() + (week.value - 1) * 7);
  return date;
});
const days = computed(() =>
  Array.from({ length: 5 }, (_, index) => {
    const date = new Date(monday.value);
    date.setDate(date.getDate() + index);
    return {
      date: dateString(date),
      label: ['周一', '周二', '周三', '周四', '周五'][index],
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
  filtered.value.filter(
    (lesson) =>
      lesson.lesson_date === date && lesson.period_id === periodId && lesson.status !== 'cancelled',
  );
async function load() {
  const sequence = ++loadSequence;
  loaded.value = false;
  lessons.value = [];
  if (!appState.termId) {
    lessons.value = [];
    loading.value = false;
    return;
  }
  const start = days.value[0].date,
    end = days.value[4].date;
  loading.value = true;
  await runAction(async () => {
    const [response, schoolDaysOff] = await Promise.all([
      request<Lesson[]>(`/timetable?termId=${appState.termId}&start=${start}&end=${end}`),
      request<Record<string, string>>(`/terms/${appState.termId}/days-off`),
    ]);
    if (sequence === loadSequence) {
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
      `${scope} · ${days.value[0].date} — ${days.value[4].date}`,
    ),
  );
}
watch(
  () => appState.termId,
  () => {
    classId.value = '';
    teacherId.value = '';
    roomId.value = '';
    daysOff.value = {};
    week.value = 1;
    if (selectedTerm.value) {
      const elapsed =
        Math.floor(
          (Date.now() - new Date(selectedTerm.value.first_week_monday + 'T00:00:00').getTime()) /
            604800000,
        ) + 1;
      week.value = Math.max(1, Math.min(54, elapsed));
    }
  },
  { immediate: true },
);
watch([() => appState.termId, week], load, { immediate: true });
function inspect(lesson: Lesson) {
  inspectedLesson.value = lesson;
  detailOpen.value = true;
}
function adjust(lesson: Lesson) {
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
        ? '查看全校排课与机房占用。如需协调冲突，可在课次详情代调单次。'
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
      @click="addEntry = true"
      >添加课次</el-button
    ></PageHeading
  >
  <div class="panel filter-bar">
    <el-button
      :icon="ChevronLeft"
      aria-label="上一周"
      :disabled="week <= 1"
      @click="week--"
    /><strong>教学第 {{ week }} 周</strong
    ><el-button
      :icon="ChevronRight"
      aria-label="下一周"
      :disabled="week >= 54"
      @click="week++"
    /><span class="muted">{{ days[0].date }} — {{ days[4].date }} · 周一至周五</span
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
    <el-button :icon="Download" :disabled="!canExport" :loading="exporting" @click="exportWeek"
      >导出本周 Excel</el-button
    >
    <el-button :icon="Printer" :disabled="!canExport" @click="printWeek">A4 横向打印</el-button>
  </div>
  <section class="panel timetable-panel" v-loading="loading">
    <table ref="timetableTable" class="timetable">
      <thead>
        <tr>
          <th>节次 / 时间</th>
          <th v-for="day in days" :key="day.date" :class="{ today: day.date === dateString() }">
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
          <td v-for="day in days" :key="day.date">
            <button
              v-for="lesson in cellLessons(day.date, period.id)"
              :key="lesson.id"
              class="timetable-event"
              type="button"
              :class="{ classroom: lesson.venue === 'classroom' }"
              :aria-label="`${day.label} ${period.label} ${lesson.class_name} ${lesson.course_name}，查看课次详情`"
              @click="inspect(lesson)"
            >
              <strong>{{ lesson.class_name }}</strong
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
    周一至周五的节次在同一张课表中展示；课程较多时使用页面滚动。普通教室课次使用黄色标记。
  </div>
  <el-dialog v-model="detailOpen" title="课次详情" width="560">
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
          statusLabel(inspectedLesson.status)
        }}</el-descriptions-item>
      </el-descriptions>
    </template>
    <template #footer>
      <el-button @click="detailOpen = false">关闭</el-button>
      <el-button v-if="canAdjust && inspectedLesson" @click="adjust(inspectedLesson)">{{
        administrator ? '代调此课次' : '调整此课次'
      }}</el-button>
      <el-button
        v-if="inspectedLesson && !administrator"
        type="primary"
        @click="router.push(`/classroom/${inspectedLesson.id}`)"
        >进入课堂</el-button
      >
    </template>
  </el-dialog>
  <ImportDialog v-model="importOpen" kind="timetable" @imported="load" /><AdjustLessonDialog
    v-model="adjustOpen"
    :lesson="adjusted"
    @saved="load"
  /><NewLessonDialog v-model="newLesson" @created="load" />
  <AddTimetableEntryDialog v-model="addEntry" :week="week" @saved="load" />
  <TimetableHandoverDialog v-if="administrator" v-model="handoverOpen" @saved="load" />
</template>

<style scoped>
.timetable-filter {
  width: 123px;
}
.school-day-off {
  color: var(--el-color-warning-dark-2);
}
.timetable-lesson-details {
  margin-top: 20px;
}
</style>
