<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { request, runAction } from '../api';
import { appState, selectedTerm, termClasses, termPeriods } from '../store';
import { randomUuid } from '../utils';

const open = defineModel<boolean>({ required: true });
import type { Grant, PlanRow } from '../planning';
import type { Lesson } from '../types';
const props = defineProps<{
  teachers?: Grant[];
  append?: (row: PlanRow) => Promise<boolean>;
  week: number;
  seed?: { weekday: number; periodNo: number; lesson?: Lesson };
  daysOff: Record<string, string>;
}>();
const chosen = ref<number[]>([]);
const custom = ref(false);
const candidates = computed(() => {
  const term = selectedTerm.value;
  if (!term) return [];
  return Array.from({ length: maxWeek.value }, (_, i) => i + 1)
    .filter(
      (w) =>
        w >= form.startWeek &&
        w <= form.endWeek &&
        (form.weekPattern === 'all' || (form.weekPattern === 'odd' ? w % 2 === 1 : w % 2 === 0)),
    )
    .map((w) => {
      const date = new Date(
        Date.parse(term.first_week_monday) + ((w - 1) * 7 + form.weekday - 1) * 86400000,
      )
        .toISOString()
        .slice(0, 10);
      const closed =
        date < term.starts_on ||
        date > term.ends_on ||
        !!props.daysOff[date] ||
        Date.parse(
          date + 'T' + (selectedPeriod.value?.starts_at.slice(0, 5) || '00:00') + ':00+08:00',
        ) <= Date.now();
      return { w, date, closed };
    });
});
const planned = computed(() =>
  candidates.value.filter((v) => !v.closed && (!custom.value || chosen.value.includes(v.w))),
);

const emit = defineEmits<{ saved: [] }>();
const form = reactive({
  classCode: '',
  courseCode: '',
  roomCode: '',
  weekday: 1,
  periodNo: 0,
  startWeek: 1,
  endWeek: 1,
  weekPattern: 'all',
});
const busy = ref(false);
const instructor = ref('');
const grants = computed(
  () =>
    props.teachers?.filter(
      (t) => t.class_id === termClasses.value.find((cl) => cl.code === form.classCode)?.id,
    ) || [],
);
watch(grants, (list) => {
  if (!list.some((t) => t.username === instructor.value))
    instructor.value = list.length === 1 ? list[0].username : '';
});
const key = ref('');
const maxWeek = computed(() => {
  const term = selectedTerm.value;
  if (!term) return 1;
  return Math.max(
    1,
    Math.min(
      54,
      Math.floor((Date.parse(term.ends_on) - Date.parse(term.first_week_monday)) / 604800000) + 1,
    ),
  );
});
const selectedPeriod = computed(() =>
  termPeriods.value.find((period) => period.period_no === form.periodNo),
);
const canSave = computed(
  () =>
    (!props.append || grants.value.some((t) => t.username === instructor.value)) &&
    planned.value.length > 0 &&
    form.classCode &&
    form.courseCode &&
    form.roomCode &&
    !!selectedPeriod.value &&
    form.startWeek >= 1 &&
    form.endWeek >= form.startWeek &&
    form.endWeek <= maxWeek.value,
);
watch(open, (visible) => {
  if (!visible) return;
  const currentWeek = Math.max(1, Math.min(props.week, maxWeek.value));
  Object.assign(form, {
    classCode: termClasses.value.length === 1 ? termClasses.value[0]!.code : '',
    courseCode: appState.catalogs.courses.length === 1 ? appState.catalogs.courses[0]!.code : '',
    roomCode: appState.catalogs.rooms.length === 1 ? appState.catalogs.rooms[0]!.code : '',
    weekday: 1,
    periodNo: termPeriods.value[0]?.period_no ?? 0,
    startWeek: currentWeek,
    endWeek: currentWeek,
    weekPattern: 'all',
  });
  instructor.value =
    props.teachers?.find((t) => t.id === props.seed?.lesson?.teacher_id)?.username || '';
  custom.value = false;
  chosen.value = [];
  if (props.seed) {
    form.weekday = props.seed.weekday;
    form.periodNo = props.seed.periodNo;
    const old = props.seed.lesson;
    if (old) {
      form.classCode = termClasses.value.find((x) => x.id === old.class_id)?.code || '';
      form.courseCode = appState.catalogs.courses.find((x) => x.id === old.course_id)?.code || '';
      form.roomCode = appState.catalogs.rooms.find((x) => x.id === old.room_id)?.code || '';
    }
  }
  key.value = randomUuid();
});

async function save() {
  if (!canSave.value || busy.value) return;
  busy.value = true;
  try {
    if (props.append) {
      if (
        await props.append({
          ...form,
          teacherUsername: instructor.value,
          selectedWeeks: planned.value.map((v) => v.w),
        })
      )
        open.value = false;
      return;
    }
    const saved = await runAction(
      () =>
        request('/timetable/entries', 'POST', {
          ...form,
          selectedWeeks: planned.value.map((v) => v.w),
          termId: appState.termId,
          idempotencyKey: key.value,
        }),
      '已保存到我的课表',
    );
    if (saved) {
      open.value = false;
      emit('saved');
    }
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <el-dialog
    v-model="open"
    :title="append ? '新增学期排课' : '添加我的课次'"
    append-to-body
    width="590"
    :close-on-click-modal="false"
    :close-on-press-escape="!busy"
    :show-close="!busy"
  >
    <div class="schedule-entry-note">
      <strong v-if="append">先选择班级，再指定任课教师。加入草稿后统一发布。</strong
      ><strong v-else>授课教师：{{ appState.user?.displayName }}</strong>
      <span>按管理员设置的作息排课，不会替换已有课表。</span>
    </div>
    <el-form label-position="top" :disabled="busy" @submit.prevent="save">
      <div class="schedule-entry-fields">
        <el-form-item label="班级">
          <el-select
            v-model="form.classCode"
            filterable
            placeholder="选择负责班级"
            aria-label="班级"
          >
            <el-option
              v-for="item in termClasses"
              :key="item.id"
              :value="item.code"
              :label="item.name"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="append" label="任课教师"
          ><el-select
            v-model="instructor"
            aria-label="任课教师"
            filterable
            :placeholder="
              !form.classCode ? '请先选择班级' : grants.length ? '选择教师' : '请先为教师分配该班级'
            "
            ><el-option
              v-for="t in grants"
              :key="t.id"
              :label="t.display_name + ' · ' + t.username"
              :value="t.username" /></el-select
        ></el-form-item>
        <el-form-item label="课程">
          <el-select v-model="form.courseCode" filterable placeholder="选择课程" aria-label="课程">
            <el-option
              v-for="item in appState.catalogs.courses"
              :key="item.id"
              :value="item.code"
              :label="item.name"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="星期">
          <el-select v-model="form.weekday" aria-label="星期">
            <el-option
              v-for="(label, index) in ['周一', '周二', '周三', '周四', '周五', '周六', '周日']"
              :key="label"
              :label="label"
              :value="index + 1"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="节次">
          <el-select v-model="form.periodNo" aria-label="节次">
            <el-option
              v-for="item in termPeriods"
              :key="item.id"
              :value="item.period_no"
              :label="`${item.label} · ${item.starts_at.slice(0, 5)}–${item.ends_at.slice(0, 5)}`"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="上课地点">
          <el-select
            v-model="form.roomCode"
            filterable
            placeholder="选择机房或教室"
            aria-label="上课地点"
          >
            <el-option
              v-for="item in appState.catalogs.rooms"
              :key="item.id"
              :value="item.code"
              :label="item.name"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="重复方式">
          <el-select v-model="form.weekPattern" aria-label="重复方式">
            <el-option label="每周" value="all" /><el-option label="单周" value="odd" /><el-option
              label="双周"
              value="even"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="开始周"
          ><el-input-number v-model="form.startWeek" :min="1" :max="maxWeek" aria-label="开始周"
        /></el-form-item>
        <el-form-item label="结束周"
          ><el-input-number
            v-model="form.endWeek"
            :min="form.startWeek"
            :max="maxWeek"
            aria-label="结束周"
        /></el-form-item>
      </div>
      <el-checkbox
        v-model="custom"
        @change="chosen = candidates.filter((v) => !v.closed).map((v) => v.w)"
        >指定教学周</el-checkbox
      >
      <el-checkbox-group v-if="custom" v-model="chosen"
        ><el-checkbox
          v-for="v in candidates"
          :key="v.w"
          :value="v.w"
          :disabled="v.closed"
          :title="v.date"
          >第{{ v.w }}周</el-checkbox
        ></el-checkbox-group
      >
      <div class="schedule-entry-note">
        <strong>计划排入 {{ planned.length }} 节 · 已排除过去时间、停课日及学期外日期</strong
        ><span>{{ planned.map((v) => v.date.slice(5)).join('、') }}</span>
      </div>
      <p class="muted">保存时校验教师、班级和地点冲突，已有相同课次不重复添加。</p>
      <div class="schedule-entry-actions">
        <el-button :disabled="busy" @click="open = false">取消</el-button>
        <el-button type="primary" native-type="submit" :disabled="!canSave" :loading="busy">{{
          append ? '加入草稿' : '保存课次'
        }}</el-button>
      </div>
    </el-form>
  </el-dialog>
</template>

<style scoped>
.schedule-entry-note {
  display: grid;
  gap: 4px;
  margin: 0 0 17px;
  padding: 11px 14px;
  background: var(--el-fill-color-light);
  border-radius: 9px;
}
.schedule-entry-fields {
  display: grid;
  grid-template-columns: 1fr 1fr;
  column-gap: 16px;
}
.schedule-entry-fields .el-select,
.schedule-entry-fields .el-input-number {
  width: 100%;
}
.schedule-entry-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
