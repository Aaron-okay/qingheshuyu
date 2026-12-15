<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { request } from '../api';
import { appState, termPeriods } from '../store';
import { randomUuid } from '../utils';
import type { Lesson } from '../types';
const props = defineProps<{
  modelValue: boolean;
  lesson: Lesson | null;
  lessons: Lesson[];
  target?: { date: string; periodId: string; roomId?: string };
}>();
const emit = defineEmits<{
  'update:modelValue': [value: boolean];
  saved: [];
}>();
const form = reactive({
    type: 'move',
    date: '',
    periodId: '',
    roomId: '',
    reason: '',
  }),
  busy = ref(false);
const valid = computed(
  () =>
    form.reason.trim() && (form.type === 'cancel' || (form.date && form.periodId && form.roomId)),
);
watch(
  () => props.modelValue,
  (open) => {
    if (open && props.lesson)
      Object.assign(form, {
        type: 'move',
        date: props.lesson.lesson_date,
        periodId:
          props.lesson.period_id ||
          termPeriods.value.find((period) => period.label === props.lesson!.period_label)?.id ||
          '',
        roomId:
          props.lesson.room_id ||
          appState.catalogs.rooms.find((room) => room.name === props.lesson!.room_name)?.id ||
          '',
        reason: '',
      });
  },
);
const scope = ref('one'),
  chosen = ref<string[]>([]);
const group = computed(() => {
  const l = props.lesson;
  if (!l) return [];
  if (!l.origin_entry_id) return [l];
  return props.lessons.filter(
    (x) =>
      x.origin_entry_id === l.origin_entry_id &&
      x.teacher_id === l.teacher_id &&
      x.class_id === l.class_id &&
      x.status === 'scheduled' &&
      Date.parse(x.scheduled_at) > Date.now(),
  );
});
const affected = computed(() =>
  group.value.filter((l) =>
    scope.value === 'one'
      ? l.id === props.lesson?.id
      : scope.value === 'following'
        ? l.scheduled_at >= props.lesson!.scheduled_at
        : scope.value === 'pick'
          ? chosen.value.includes(l.id)
          : true,
  ),
);
const changes = computed(() =>
  affected.value.map((l) => ({
    ...form,
    lessonId: l.id,
    version: l.version,
    date:
      form.type === 'move' && form.date
        ? new Date(
            Date.parse(form.date) +
              Date.parse(l.lesson_date) -
              Date.parse(props.lesson!.lesson_date),
          )
            .toISOString()
            .slice(0, 10)
        : l.lesson_date,
  })),
);
const checked = ref(false),
  problem = ref('');
watch([changes, () => props.modelValue], () => {
  checked.value = false;
  problem.value = '';
});
watch(
  () => props.modelValue,
  (v) => {
    if (v && props.lesson) {
      scope.value = 'one';
      chosen.value = [props.lesson.id];
      if (props.target) Object.assign(form, props.target);
    }
  },
);
async function save() {
  if (!props.lesson || busy.value || !valid.value || !changes.value.length) return;
  const preview = !checked.value;
  const snapshot = changes.value;
  busy.value = true;
  try {
    await request(
      '/timetable/adjustments?preview=' + preview,
      'POST',
      snapshot.map((row) => ({ ...row, idempotencyKey: randomUuid() })),
    );
    if (preview) {
      if (snapshot === changes.value) checked.value = true;
      return;
    }
    emit('saved');
    emit('update:modelValue', false);
  } catch (error) {
    checked.value = false;
    problem.value = error instanceof Error ? error.message : '请检查网络并刷新课表';
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <el-dialog
    :model-value="modelValue"
    title="调整课次"
    :show-close="!busy"
    :close-on-click-modal="!busy"
    :close-on-press-escape="!busy"
    width="580"
    @update:model-value="emit('update:modelValue', $event)"
    ><h3>{{ lesson?.class_name }} · {{ lesson?.course_name }}</h3>
    <p class="muted">仅调整尚未开始的课次，保留原排课模板。</p>
    <el-form :disabled="busy" label-position="top"
      ><el-form-item v-if="group.length > 1" label="同一排课条目的调整范围"
        ><el-radio-group v-model="scope"
          ><el-radio-button value="one">仅本次</el-radio-button
          ><el-radio-button value="following">本次及之后</el-radio-button
          ><el-radio-button value="pick">指定日期</el-radio-button
          ><el-radio-button value="all">全部未来课次</el-radio-button></el-radio-group
        >
        <el-checkbox-group v-if="scope === 'pick'" v-model="chosen"
          ><el-checkbox v-for="l in group" :key="l.id" :value="l.id">{{
            l.lesson_date
          }}</el-checkbox></el-checkbox-group
        ></el-form-item
      >
      <el-form-item label="调整方式"
        ><el-radio-group v-model="form.type"
          ><el-radio-button value="move">修改时间 / 地点</el-radio-button
          ><el-radio-button value="cancel">取消所选课程</el-radio-button></el-radio-group
        ></el-form-item
      ><template v-if="form.type === 'move'"
        ><el-form-item label="日期"
          ><el-date-picker
            v-model="form.date"
            type="date"
            value-format="YYYY-MM-DD" /></el-form-item
        ><el-form-item label="节次"
          ><el-select v-model="form.periodId"
            ><el-option
              v-for="period in termPeriods"
              :key="period.id"
              :value="period.id"
              :label="`${period.label} ${period.starts_at.slice(0, 5)}`" /></el-select></el-form-item
        ><el-form-item label="地点"
          ><el-select v-model="form.roomId"
            ><el-option
              v-for="room in appState.catalogs.rooms"
              :key="room.id"
              :value="room.id"
              :label="room.name" /></el-select></el-form-item></template
      ><el-form-item label="调整原因（必填）"
        ><el-input v-model="form.reason" type="textarea" maxlength="255" :rows="3" /></el-form-item
    ></el-form>
    <section class="preview">
      <strong>变更预览 · {{ changes.length }} 节</strong>
      <p v-if="changes.length > 1 && form.type === 'move'">
        按所选日期与原课次的天数差平移，统一使用所选节次和地点。
      </p>
      <div v-for="(item, i) in changes" :key="item.lessonId">
        {{ affected[i].lesson_date }} {{ affected[i].period_label }} →
        {{
          form.type === 'cancel'
            ? '取消'
            : item.date +
              ' ' +
              (termPeriods.find((p) => p.id === form.periodId)?.label || '') +
              ' ' +
              (appState.catalogs.rooms.find((r) => r.id === form.roomId)?.name || '')
        }}
      </div>
    </section>
    <p v-if="problem" role="alert">{{ problem }}</p>
    <p v-if="checked" role="status">冲突检查通过，确认后统一保存。</p>
    <template #footer
      ><el-button :disabled="busy" @click="emit('update:modelValue', false)">返回</el-button
      ><el-button
        type="primary"
        :disabled="!valid || !changes.length"
        :loading="busy"
        @click="save"
        >{{ checked ? '确认保存 ' + changes.length + ' 节' : '检查冲突' }}</el-button
      ></template
    ></el-dialog
  >
</template>
<style scoped>
.preview {
  background: var(--brand-soft);
  padding: 12px;
  max-height: 180px;
  overflow: auto;
  line-height: 1.8;
}
[role='alert'] {
  color: #ad351b;
}
</style>
