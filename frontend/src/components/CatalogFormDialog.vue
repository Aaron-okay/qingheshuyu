<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { request } from '../api';
import { appState, loadCatalogs } from '../store';

import type { CatalogFormKind } from '../types';
const props = withDefaults(
  defineProps<{
    modelValue: boolean;
    kind: CatalogFormKind;
    roomKind?: 'lab' | 'classroom';
  }>(),
  { roomKind: 'lab' },
);
const emit = defineEmits<{ 'update:modelValue': [open: boolean]; saved: [id: string] }>();
const form = reactive({
  name: '',
  code: '',
  grade: '',
  kind: 'lab',
  location: '',
  startsOn: '',
  endsOn: '',
  firstWeekMonday: '',
});
const saving = ref(false);
const failure = ref('');
const advanced = ref('');
const title = computed(
  () =>
    ({
      term: '新建学期',
      class: '新建班级',
      course: '添加学科',
      room: props.roomKind === 'classroom' ? '添加普通教室' : '添加机房',
    })[props.kind],
);
const nameLabel = computed(
  () => ({ term: '学期名称', class: '班级名称', course: '学科名称', room: '地点名称' })[props.kind],
);
const ready = computed(
  () =>
    form.name.trim() &&
    (props.kind !== 'term' || (form.startsOn && form.endsOn && form.firstWeekMonday)) &&
    (props.kind !== 'class' || appState.termId),
);
watch(
  () => props.modelValue,
  (open) => {
    if (!open) return;
    Object.assign(form, {
      name: '',
      code: '',
      grade: '',
      kind: props.roomKind,
      location: '',
      startsOn: '',
      endsOn: '',
      firstWeekMonday: '',
    });
    failure.value = '';
    advanced.value = '';
  },
);
watch(
  () => form.startsOn,
  (value) => {
    if (!value) return;
    const startsOn = new Date(value + 'T00:00:00Z');
    startsOn.setUTCDate(startsOn.getUTCDate() - ((startsOn.getUTCDay() + 6) % 7));
    form.firstWeekMonday = startsOn.toISOString().slice(0, 10);
  },
);
async function save() {
  if (!ready.value || saving.value) return;
  saving.value = true;
  failure.value = '';
  try {
    const endpoint = { term: 'terms', class: 'classes', course: 'courses', room: 'rooms' }[
      props.kind
    ];
    const result = await request<{ id: string }>(`/${endpoint}`, 'POST', {
      ...form,
      termId: appState.termId,
    });
    await loadCatalogs();
    if (props.kind === 'term') appState.termId = result.id;
    emit('update:modelValue', false);
    emit('saved', result.id);
  } catch (error) {
    failure.value = error instanceof Error ? error.message : '保存失败，请检查填写内容';
  } finally {
    saving.value = false;
  }
}
</script>
<template>
  <el-dialog
    :model-value="modelValue"
    :title="title"
    width="580"
    :close-on-click-modal="false"
    :close-on-press-escape="!saving"
    :show-close="!saving"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-alert
      v-if="failure"
      :title="failure"
      type="error"
      :closable="false"
      show-icon
      class="import-failure"
    />
    <el-form label-position="top" @submit.prevent="save">
      <el-form-item :label="nameLabel" required>
        <el-input
          v-model="form.name"
          maxlength="80"
          :aria-label="nameLabel"
          :placeholder="
            {
              term: '如 2026—2027 第一学期',
              class: '如 七年级（1）班',
              course: '如 信息科技',
              room: form.kind === 'lab' ? '如 机房一' : '如 七年级教室',
            }[kind]
          "
        />
      </el-form-item>
      <el-form-item v-if="kind === 'class'" label="年级（选填）"
        ><el-input v-model="form.grade" maxlength="40" aria-label="年级" placeholder="如 七年级"
      /></el-form-item>
      <template v-if="kind === 'term'">
        <div class="form-pair">
          <el-form-item label="开始日期" required
            ><el-date-picker
              v-model="form.startsOn"
              value-format="YYYY-MM-DD"
              aria-label="开始日期"
          /></el-form-item>
          <el-form-item label="结束日期" required
            ><el-date-picker v-model="form.endsOn" value-format="YYYY-MM-DD" aria-label="结束日期"
          /></el-form-item>
        </div>
        <el-form-item label="教学第一周周一" required
          ><el-date-picker
            v-model="form.firstWeekMonday"
            value-format="YYYY-MM-DD"
            aria-label="教学第一周周一"
        /></el-form-item>
        <p class="muted">
          第一周周一会根据开始日期填写。默认提供每天 8 节课，可在教学设置中修改上课时间。
        </p>
      </template>
      <template v-if="kind === 'room'">
        <el-form-item label="地点类型"
          ><el-radio-group v-model="form.kind"
            ><el-radio value="lab">机房</el-radio
            ><el-radio value="classroom">普通教室</el-radio></el-radio-group
          ></el-form-item
        >
        <el-form-item label="位置说明（选填）"
          ><el-input
            v-model="form.location"
            maxlength="120"
            aria-label="位置说明"
            placeholder="如 教学楼三层"
        /></el-form-item>
      </template>
      <el-collapse v-model="advanced" class="catalog-advanced">
        <el-collapse-item title="高级设置：自定义编码（选填）" name="code">
          <p class="muted">
            留空会自动生成，日常通过名称选择即可。与已有名单或其他系统对接时，可填写原来的编码。
          </p>
          <el-form-item label="自定义编码"
            ><el-input
              v-model="form.code"
              maxlength="40"
              aria-label="自定义编码"
              placeholder="留空自动生成"
          /></el-form-item>
        </el-collapse-item>
      </el-collapse>
    </el-form>
    <template #footer
      ><el-button :disabled="saving" @click="emit('update:modelValue', false)">取消</el-button
      ><el-button type="primary" :loading="saving" :disabled="!ready" @click="save">{{
        kind === 'class' ? '保存班级' : '保存'
      }}</el-button></template
    >
  </el-dialog>
</template>
