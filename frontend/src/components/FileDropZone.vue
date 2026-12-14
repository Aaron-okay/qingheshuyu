<script setup lang="ts">
import { ref } from 'vue';
import { Upload } from 'lucide-vue-next';

const props = defineProps<{ accept: string; busy: boolean; filename?: string }>();
const emit = defineEmits<{ file: [File]; invalid: [string] }>();
const fileInput = ref<HTMLInputElement>();
const dragDepth = ref(0);

function acceptFile(files: FileList | null) {
  if (props.busy || !files?.length) return;
  if (files.length !== 1) return emit('invalid', '每次只能导入一个文件。');
  const file = files[0];
  const supported = props.accept
    .split(',')
    .some((extension) => file.name.toLowerCase().endsWith(extension.trim()));
  if (!supported)
    return emit('invalid', `请选择 ${props.accept.replaceAll(',', '、')} 格式的文件。`);
  if (!file.size || file.size > 5 * 1024 * 1024)
    return emit('invalid', '文件不能为空，也不能超过 5 MB。');
  emit('file', file);
}
function chooseFile(event: Event) {
  const input = event.target as HTMLInputElement;
  acceptFile(input.files);
  input.value = '';
}
function enterFileDrag(event: DragEvent) {
  if (event.dataTransfer?.types.includes('Files')) dragDepth.value++;
}
function leaveFileDrag() {
  dragDepth.value = Math.max(0, dragDepth.value - 1);
}
function dragOver(event: DragEvent) {
  if (event.dataTransfer) event.dataTransfer.dropEffect = props.busy ? 'none' : 'copy';
}
function dropFile(event: DragEvent) {
  dragDepth.value = 0;
  acceptFile(event.dataTransfer?.files ?? null);
}
</script>

<template>
  <div
    class="import-upload-area file-drop-zone"
    :class="{ 'is-dragging': dragDepth > 0 && !busy }"
    :aria-busy="busy"
    @dragenter.prevent.stop="enterFileDrag"
    @dragover.prevent.stop="dragOver"
    @dragleave.prevent.stop="leaveFileDrag"
    @drop.prevent.stop="dropFile"
  >
    <Upload :size="28" aria-hidden="true" />
    <strong>{{ busy ? '正在检查文件…' : '将填写好的文件拖到这里' }}</strong>
    <p><slot /></p>
    <el-button :disabled="busy" @click="fileInput?.click()">选择文件并预览</el-button>
    <small v-if="filename" class="drop-filename">已选择：{{ filename }}</small>
    <input
      ref="fileInput"
      type="file"
      :accept="accept"
      hidden
      :disabled="busy"
      @change="chooseFile"
    />
  </div>
</template>

<style scoped>
.file-drop-zone.is-dragging {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  box-shadow: 0 0 0 2px var(--el-color-primary-light-7);
}
.drop-filename {
  overflow-wrap: anywhere;
  color: var(--el-text-color-secondary);
}
</style>
