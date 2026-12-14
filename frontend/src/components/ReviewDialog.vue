<script setup lang="ts">
import { reactive, ref, watch } from 'vue';
import { request, runAction } from '../api';
import { reviewTemplates } from '../classroomTemplates';
const props = defineProps<{
  modelValue: boolean;
  lessonId: string;
  className: string;
}>();
const emit = defineEmits<{
  'update:modelValue': [value: boolean];
  saved: [];
}>();
const form = reactive({ result: 'good', reason: '' }),
  busy = ref(false);
const moveToClassroom = ref<boolean | null>(null);
watch(
  () => props.modelValue,
  (open) => {
    if (!open) return;
    Object.assign(form, { result: 'good', reason: '' });
    moveToClassroom.value = null;
    void request<{ moveToClassroom: boolean }>('/lessons/discipline-policy')
      .then((policy) => {
        moveToClassroom.value = policy.moveToClassroom;
      })
      .catch(() => undefined);
  },
);
async function save() {
  busy.value = true;
  await runAction(async () => {
    await request(`/lessons/${props.lessonId}/review`, 'POST', form);
    emit('saved');
    emit('update:modelValue', false);
  }, '课堂评价已保存');
  busy.value = false;
}
</script>
<template>
  <el-dialog
    :model-value="modelValue"
    title="课堂纪律确认"
    width="620"
    @update:model-value="emit('update:modelValue', $event)"
    ><h3>{{ className }}</h3>
    <p class="muted">结束课堂前确认整体表现。默认“好”，以老师的实际判断为准。</p>
    <div class="review-options">
      <button
        v-for="result in ['good', 'reminded', 'failed']"
        :key="result"
        :class="{ selected: form.result === result }"
        @click="form.result = result"
      >
        <strong>{{ { good: '好', reminded: '提醒后改善', failed: '未通过' }[result] }}</strong
        ><small>{{
          {
            good: '正常开展学习',
            reminded: '已提醒并恢复秩序',
            failed: moveToClassroom === true ? '下次课改在普通教室' : '按全校规则处理',
          }[result]
        }}</small>
      </button>
    </div>
    <div class="quick-template-row">
      <span>常用说明</span
      ><el-button
        v-for="reason in reviewTemplates[form.result as keyof typeof reviewTemplates]"
        :key="reason"
        size="small"
        @click="form.reason = reason"
        >{{ reason }}</el-button
      >
    </div>
    <el-form label-position="top"
      ><el-form-item :label="form.result === 'failed' ? '未通过原因（必填）' : '课堂说明（选填）'"
        ><el-input v-model="form.reason" type="textarea" :rows="3" maxlength="2000" /></el-form-item
    ></el-form>
    <div v-if="form.result === 'failed' && moveToClassroom === true" class="notice warning">
      确认后，同班同课程下一节未开始的课会改为普通教室；取消或调课后自动重新查找课次。若尚未排课，将在下次开始课堂时检查。请先在设置中配置普通教室。
    </div>
    <div v-else-if="form.result === 'failed'" class="notice warning">
      {{
        moveToClassroom === false
          ? '本次仅记录纪律结果，不自动改变下一节课的地点。'
          : '保存时将按管理员设置的全校纪律规则处理。'
      }}
    </div>
    <template #footer
      ><el-button @click="emit('update:modelValue', false)">继续上课</el-button
      ><el-button
        type="primary"
        :loading="busy"
        :disabled="form.result === 'failed' && !form.reason.trim()"
        @click="save"
        >确认并结束课堂</el-button
      ></template
    ></el-dialog
  >
</template>
