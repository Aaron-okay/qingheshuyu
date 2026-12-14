<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessageBox } from 'element-plus';
import { request } from '../api';
import type { LayoutPreview, LayoutTemplate } from '../types';
import SeatCanvas from './SeatCanvas.vue';
const props = defineProps<{
  modelValue: boolean;
  roomId: string;
  replaceExisting: boolean;
  publishDirect?: boolean;
  busy?: boolean;
}>();
const emit = defineEmits<{
  'update:modelValue': [open: boolean];
  applied: [preview: LayoutPreview];
}>();
const templates = ref<LayoutTemplate[]>([]);
const templateKey = ref('regular');
const rowCount = ref(6);
const columnCount = ref(6);
const preview = ref<LayoutPreview>();
const loading = ref(false);
const failure = ref('');
let requestSequence = 0;
const selectedTemplate = computed(() =>
  templates.value.find((template) => template.key === templateKey.value),
);
async function updatePreview() {
  if (!props.modelValue || !props.roomId) return;
  const sequence = ++requestSequence;
  preview.value = undefined;
  loading.value = true;
  failure.value = '';
  try {
    const result = await request<LayoutPreview>(
      `/rooms/${props.roomId}/layout/preview-template`,
      'POST',
      { templateKey: templateKey.value, rows: rowCount.value, columns: columnCount.value },
    );
    if (sequence === requestSequence) preview.value = result;
  } catch (error) {
    if (sequence === requestSequence)
      failure.value = error instanceof Error ? error.message : '无法生成布局预览';
  } finally {
    if (sequence === requestSequence) loading.value = false;
  }
}
function choose(template: LayoutTemplate) {
  templateKey.value = template.key;
  rowCount.value = template.defaultRows;
  columnCount.value = template.defaultColumns;
}
watch(
  () => props.modelValue,
  async (open) => {
    if (!open) {
      ++requestSequence;
      return;
    }
    failure.value = '';
    try {
      templates.value = await request<LayoutTemplate[]>('/layout-templates');
      if (templates.value[0]) choose(templates.value[0]);
      await updatePreview();
    } catch (error) {
      failure.value = error instanceof Error ? error.message : '无法读取布局模板';
    }
  },
);
watch([templateKey, rowCount, columnCount], updatePreview);
async function apply() {
  if (!preview.value || loading.value) return;
  if (props.publishDirect) {
    emit('applied', preview.value);
    return;
  }
  if (props.replaceExisting) {
    try {
      await ElMessageBox.confirm(
        '将当前画布替换为预览中的布局？已保存的历史版本会保留。',
        '应用布局模板',
        { confirmButtonText: '替换画布', cancelButtonText: '保留当前画布' },
      );
    } catch {
      return;
    }
  }
  emit('applied', preview.value);
  emit('update:modelValue', false);
}
</script>
<template>
  <el-dialog
    :model-value="modelValue"
    title="选择布局方式"
    width="1040"
    top="8vh"
    class="layout-template-dialog"
    :close-on-click-modal="false"
    :close-on-press-escape="!busy"
    :show-close="!busy"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <p class="muted">
      {{
        publishDirect
          ? '选择布局，设置竖列数量和每列座位数。保留原电脑上的学生，受影响学生补到可用空位，检查后再发布。'
          : '选择布局，设置竖列数量和每列座位数。应用后可拖动微调，点击“保存并发布布局”保存。'
      }}
    </p>
    <el-alert
      v-if="publishDirect"
      title="布局用于整个机房，其他班级也会保留原电脑上的学生；受影响学生列入待安排，已开始课堂保留原座位。"
      type="info"
      :closable="false"
      show-icon
    />
    <el-alert
      v-if="failure"
      :title="failure"
      type="error"
      :closable="false"
      show-icon
      class="import-failure"
    />
    <div class="layout-template-options" role="group" aria-label="布局模板">
      <button
        v-for="template in templates"
        :key="template.key"
        class="layout-template-option"
        :class="{ selected: template.key === templateKey }"
        :aria-pressed="template.key === templateKey"
        :disabled="busy"
        @click="choose(template)"
      >
        <span class="layout-template-sketch" :class="template.key" aria-hidden="true"
          ><i v-for="seat in 18" :key="seat"
        /></span>
        <strong>{{ template.name }}</strong
        ><small>{{ template.description }}</small>
      </button>
    </div>
    <div class="layout-template-controls">
      <label for="template-columns">竖列数量（组数）</label
      ><el-input-number
        id="template-columns"
        v-model="columnCount"
        :min="selectedTemplate?.minimumColumns || 1"
        :max="12"
        :disabled="busy"
        controls-position="right"
        aria-label="竖列数量（组数）"
      /><label for="template-rows">每列座位数（上 → 下）</label
      ><el-input-number
        id="template-rows"
        v-model="rowCount"
        :min="1"
        :max="10"
        :disabled="busy"
        controls-position="right"
        aria-label="每列座位数（上 → 下）"
      /><strong>{{ preview ? preview.seatCount + ' 个电脑位' : '正在生成预览' }}</strong>
    </div>
    <p class="muted">
      讲台位于画布上方。每个竖列为一组，组内从上到下排列；位置编号可调整，已保存电脑的 PC
      编号保持不变。
    </p>
    <div v-loading="loading" class="layout-template-preview">
      <SeatCanvas
        v-if="preview"
        :width="preview.width"
        :height="preview.height"
        :items="preview.items"
      />
      <p v-else class="muted">选择模板后显示实际布局。</p>
    </div>
    <template #footer
      ><el-button :disabled="busy" @click="emit('update:modelValue', false)">取消</el-button
      ><el-button
        type="primary"
        :loading="busy"
        :disabled="!preview || loading || busy"
        @click="apply"
        >{{ publishDirect ? '保存布局并保留座位' : '应用到画布' }}</el-button
      ></template
    >
  </el-dialog>
</template>
