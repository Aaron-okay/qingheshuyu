<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { request, runAction } from '../api';
import { appState, termPeriods } from '../store';
import { randomUuid } from '../utils';
import type { Lesson } from '../types';
const props = defineProps<{ modelValue: boolean; lesson: Lesson | null }>();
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
          termPeriods.value.find((period) => period.label === props.lesson!.period_label)?.id || '',
        roomId:
          appState.catalogs.rooms.find((room) => room.name === props.lesson!.room_name)?.id || '',
        reason: '',
      });
  },
);
async function save() {
  if (!props.lesson) return;
  busy.value = true;
  await runAction(async () => {
    await request(`/lessons/${props.lesson!.id}/adjust`, 'POST', {
      ...form,
      version: props.lesson!.version,
      idempotencyKey: randomUuid(),
    });
    emit('saved');
    emit('update:modelValue', false);
  }, '课次调整已保存');
  busy.value = false;
}
</script>
<template>
  <el-dialog
    :model-value="modelValue"
    title="临时调整课次"
    width="580"
    @update:model-value="emit('update:modelValue', $event)"
    ><h3>{{ lesson?.class_name }} · {{ lesson?.course_name }}</h3>
    <p class="muted">只修改这一课次，学期周课表保留。</p>
    <el-form label-position="top"
      ><el-form-item label="调整方式"
        ><el-radio-group v-model="form.type"
          ><el-radio-button value="move">修改时间 / 地点</el-radio-button
          ><el-radio-button value="cancel">取消本次课程</el-radio-button></el-radio-group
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
        ><el-input
          v-model="form.reason"
          type="textarea"
          maxlength="255"
          :rows="3" /></el-form-item></el-form
    ><template #footer
      ><el-button @click="emit('update:modelValue', false)">返回</el-button
      ><el-button type="primary" :disabled="!valid" :loading="busy" @click="save"
        >保存调整</el-button
      ></template
    ></el-dialog
  >
</template>
