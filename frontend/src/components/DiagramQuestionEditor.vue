<script setup lang="ts">
import { computed, ref, toRef, watch } from 'vue';
import { Crosshair, Eye, PencilLine, Plus, Trash2 } from 'lucide-vue-next';
import {
  diagramScale,
  diagramSlotStyle,
  type AnswerQuestion,
  type DiagramSlot,
} from '../assessment/answerModel';
import DiagramPlacementFields from './DiagramPlacementFields.vue';

const props = defineProps<{ question: AnswerQuestion; disabled?: boolean }>();
const question = toRef(props, 'question');
const slots = computed(() => question.value.diagram?.slots ?? []);
const correct = computed(() =>
  Array.isArray(question.value.correct) ? question.value.correct : [],
);
const drawing = ref<'add' | 'replace'>();
const activeSlot = ref<string>();
const preview = ref(false);
const previewResponse = ref<string[]>();
const loaded = ref(false);
const imageFailed = ref(false);
const notice = ref('');
const stage = ref<HTMLElement>();
type Rectangle = Omit<DiagramSlot, 'id' | 'points'>;
const draft = ref<Rectangle>();
let origin: { pointerId: number; x: number; y: number } | undefined;
const canAddSlot = computed(() => slots.value.length < Math.min(8, question.value.options.length));
const readyToPreview = computed(
  () => !!question.value.image && slots.value.length > 0 && !props.disabled,
);
const totalPoints = computed(() =>
  slots.value.reduce((total, slot) => total + (slot.points || 0), 0),
);
const draftStyle = computed(
  () => draft.value && diagramSlotStyle({ ...draft.value, id: '', points: 0 }),
);

watch(
  () => question.value.image,
  () => {
    loaded.value = false;
    imageFailed.value = false;
    preview.value = false;
    drawing.value = undefined;
    resetPointer();
  },
);
watch(
  () => props.disabled,
  (disabled) => {
    if (disabled) resetPointer();
  },
);
function updateChanges() {
  previewResponse.value = undefined;
  question.value.score = totalPoints.value;
}
function addWord() {
  const id = ['A', 'B', 'C', 'D', 'E', 'F', 'G', 'H'].find(
    (value) => !question.value.options.some((word) => word.id === value),
  );
  if (id) question.value.options.push({ id, text: '' });
  updateChanges();
}
function removeWord(index: number) {
  const word = question.value.options[index];
  if (
    !word ||
    question.value.options.length <= 2 ||
    question.value.options.length <= slots.value.length
  )
    return;
  question.value.options.splice(index, 1);
  question.value.correct = correct.value.map((value) => (value === word.id ? '' : value));
  updateChanges();
}
function setAnswer(index: number, wordId: string) {
  question.value.correct = slots.value.map((_, position) =>
    position === index ? wordId : (correct.value[position] ?? ''),
  );
  updateChanges();
}
function removeSlot(index: number) {
  slots.value.splice(index, 1);
  correct.value.splice(index, 1);
  activeSlot.value = undefined;
  drawing.value = undefined;
  updateChanges();
}
function startDrawing(mode: 'add' | 'replace', slot?: DiagramSlot) {
  if (props.disabled || !loaded.value) return;
  notice.value = '';
  drawing.value = mode;
  activeSlot.value = slot?.id;
}
function coordinates(event: PointerEvent) {
  const bounds = stage.value!.getBoundingClientRect();
  const clamp = (value: number) => Math.round(Math.min(1, Math.max(0, value)) * diagramScale);
  return {
    x: clamp((event.clientX - bounds.left) / bounds.width),
    y: clamp((event.clientY - bounds.top) / bounds.height),
  };
}
function pointerDown(event: PointerEvent) {
  if (!drawing.value || props.disabled || origin || event.button !== 0) return;
  const { x, y } = coordinates(event);
  origin = { pointerId: event.pointerId, x, y };
  draft.value = { x, y, width: 0, height: 0 };
  stage.value!.setPointerCapture(event.pointerId);
  event.preventDefault();
}
function pointerMove(event: PointerEvent) {
  if (origin?.pointerId !== event.pointerId) return;
  const { x, y } = coordinates(event);
  draft.value = {
    x: Math.min(x, origin.x),
    y: Math.min(y, origin.y),
    width: Math.abs(x - origin.x),
    height: Math.abs(y - origin.y),
  };
}
function resetPointer(event?: PointerEvent) {
  if (event && origin?.pointerId !== event.pointerId) return;
  const pointerId = origin?.pointerId;
  origin = undefined;
  draft.value = undefined;
  if (pointerId !== undefined && stage.value?.hasPointerCapture(pointerId))
    stage.value.releasePointerCapture(pointerId);
}
function pointerUp(event: PointerEvent) {
  if (origin?.pointerId !== event.pointerId) return;
  pointerMove(event);
  const rectangle = draft.value;
  resetPointer(event);
  if (!rectangle || rectangle.width < 380 || rectangle.height < 380) {
    notice.value = '空位太小。请重新拖出较大的矩形，让词条有足够空间。';
    return;
  }
  const overlaps = slots.value.some(
    (slot) =>
      slot.id !== activeSlot.value &&
      rectangle.x < slot.x + slot.width &&
      slot.x < rectangle.x + rectangle.width &&
      rectangle.y < slot.y + slot.height &&
      slot.y < rectangle.y + rectangle.height,
  );
  if (overlaps) {
    notice.value = '空位与已有空位重叠，请重新框选。';
    return;
  }
  if (drawing.value === 'replace') {
    const existing = slots.value.find((slot) => slot.id === activeSlot.value);
    if (existing) Object.assign(existing, rectangle);
  } else if (canAddSlot.value) {
    const nextId = Array.from({ length: 8 }, (_, index) => `slot-${index + 1}`).find(
      (id) => !slots.value.some((slot) => slot.id === id),
    );
    if (!nextId) return;
    question.value.correct = [...correct.value, ''];
    const slot = { id: nextId, ...rectangle, points: 5 };
    slots.value.push(slot);
    activeSlot.value = slot.id;
  }
  notice.value = '';
  drawing.value = undefined;
  updateChanges();
}
function cancelDraw() {
  resetPointer();
  drawing.value = undefined;
  notice.value = '';
}
function togglePreview() {
  cancelDraw();
  previewResponse.value = undefined;
  preview.value = !preview.value;
  if (!preview.value) {
    loaded.value = false;
    imageFailed.value = false;
  }
}
</script>

<template>
  <section class="diagram-editor" aria-label="示意图填空设置" @keydown.esc.stop="cancelDraw">
    <header class="editor-head">
      <div>
        <strong>示意图设置</strong>
        <p>上传不含答案的底图，框出学生需要填写的位置。图上已给出的步骤可以保留。</p>
      </div>
      <el-button :disabled="!readyToPreview" @click="togglePreview">
        <PencilLine v-if="preview" :size="15" /><Eye v-else :size="15" />{{
          preview ? '返回编辑' : '学生视角预览'
        }}
      </el-button>
    </header>
    <DiagramPlacementFields
      v-if="preview"
      :question="question"
      :response="previewResponse"
      @answer="previewResponse = $event"
    />
    <template v-else>
      <div class="editor-body">
        <div class="canvas-area">
          <div class="canvas-tools">
            <el-button
              type="primary"
              plain
              :disabled="!loaded || !canAddSlot || disabled"
              @click="startDrawing('add')"
            >
              <Crosshair :size="15" />框选空位
            </el-button>
            <el-button v-if="drawing" link @click="cancelDraw">取消框选</el-button>
            <span v-if="drawing">在下方按住鼠标拖出矩形</span>
            <span v-else-if="!canAddSlot && slots.length < 8">添加词条后可继续框选</span>
            <span v-else>空位 {{ slots.length }} 个 · 合计 {{ totalPoints }} 分</span>
          </div>
          <div
            v-if="question.image"
            ref="stage"
            class="editor-stage"
            :class="{ 'is-drawing': drawing }"
            @pointerdown="pointerDown"
            @pointermove="pointerMove"
            @pointerup="pointerUp"
            @pointercancel="resetPointer"
            @lostpointercapture="resetPointer"
          >
            <img
              :src="question.image"
              alt="示意图底图"
              draggable="false"
              @load="
                loaded = true;
                imageFailed = false;
              "
              @error="
                loaded = false;
                imageFailed = true;
              "
            />
            <template v-if="loaded">
              <button
                v-for="(slot, index) in slots"
                :key="slot.id"
                type="button"
                class="editor-slot"
                :class="{
                  'is-current': slot.id === activeSlot,
                  'is-replacing': drawing === 'replace' && slot.id === activeSlot,
                }"
                :style="diagramSlotStyle(slot)"
                :aria-label="`选中空位 ${index + 1}`"
                :aria-pressed="slot.id === activeSlot"
                @click="!drawing && (activeSlot = slot.id)"
              >
                {{ index + 1 }}
              </button>
              <span v-if="draftStyle" class="editor-slot is-draft" :style="draftStyle" />
            </template>
          </div>
          <p v-if="!question.image || imageFailed" class="editor-empty">
            {{ imageFailed ? '底图加载失败，请重新上传。' : '先在上方上传示意图底图。' }}
          </p>
          <p v-if="notice" class="editor-notice" role="status">{{ notice }}</p>
        </div>
        <div class="editor-controls">
          <div class="editor-control-title">
            <strong>待选词条</strong>
            <el-button
              link
              type="primary"
              :disabled="disabled || question.options.length >= 8"
              @click="addWord"
              ><Plus :size="14" />添加</el-button
            >
          </div>
          <div v-for="(word, index) in question.options" :key="word.id" class="editor-word">
            <el-input
              v-model="word.text"
              :aria-label="`词条 ${index + 1}`"
              :placeholder="`词条 ${index + 1}`"
              maxlength="30"
              :disabled="disabled"
              @update:model-value="updateChanges"
            />
            <el-button
              text
              :disabled="disabled || question.options.length <= Math.max(2, slots.length)"
              :aria-label="`移除词条 ${index + 1}`"
              @click="removeWord(index)"
              ><Trash2 :size="15"
            /></el-button>
          </div>
          <div class="editor-control-title slots-title"><strong>空位与分值</strong></div>
          <p v-if="!slots.length">在底图上框选空位后，在这里设置正确词条和分值。</p>
          <div
            v-for="(slot, index) in slots"
            :key="slot.id"
            class="editor-slot-card"
            :class="{ 'is-current': slot.id === activeSlot }"
          >
            <div class="editor-control-title">
              <strong>空位 {{ index + 1 }}</strong>
              <div>
                <el-button
                  link
                  :disabled="disabled || !loaded"
                  @click="startDrawing('replace', slot)"
                  >重画</el-button
                >
                <el-button link type="danger" :disabled="disabled" @click="removeSlot(index)"
                  >删除</el-button
                >
              </div>
            </div>
            <div class="editor-slot-inputs">
              <el-select
                :model-value="correct[index] || undefined"
                :aria-label="`空位 ${index + 1} 正确词条`"
                placeholder="正确词条"
                :disabled="disabled"
                @change="setAnswer(index, $event)"
              >
                <el-option
                  v-for="(word, wordIndex) in question.options"
                  :key="word.id"
                  :value="word.id"
                  :label="word.text.trim() || `词条 ${wordIndex + 1}`"
                  :disabled="
                    !word.text.trim() || (correct.includes(word.id) && correct[index] !== word.id)
                  "
                />
              </el-select>
              <el-input-number
                v-model="slot.points"
                controls-position="right"
                :aria-label="`空位 ${index + 1} 分值`"
                :min="1"
                :max="100"
                :precision="0"
                :disabled="disabled"
                @change="updateChanges"
              />
            </div>
          </div>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.diagram-editor {
  margin: 16px 0;
  padding: 16px;
  border: 1px solid #dce4dc;
  border-radius: 12px;
  background: #fbfcfa;
  min-width: 0;
}
.editor-head,
.editor-control-title {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  color: #21493b;
}
.editor-head p,
.editor-controls p,
.canvas-tools span {
  margin: 4px 0 0;
  color: #5e6b62;
  font-size: 12px;
}
.editor-head :deep(button svg),
.canvas-tools :deep(button svg),
.editor-control-title :deep(button svg) {
  margin-right: 5px;
}
.editor-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 260px;
  gap: 16px;
  margin-top: 14px;
}
.canvas-area {
  background: #f0f4ee;
  border: 1px solid #dae4da;
  border-radius: 8px;
  padding: 10px;
  min-width: 0;
}
.canvas-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 7px 10px;
  margin-bottom: 10px;
}
.canvas-tools :deep(.el-button + .el-button),
.editor-control-title :deep(.el-button + .el-button) {
  margin-left: 6px;
}
.editor-stage {
  position: relative;
  width: fit-content;
  max-width: 100%;
}
.editor-stage img {
  display: block;
  max-width: 100%;
  max-height: 565px;
  user-select: none;
}
.editor-stage.is-drawing {
  cursor: crosshair;
  touch-action: none;
}
.editor-stage.is-drawing .editor-slot {
  pointer-events: none;
}
.editor-slot {
  position: absolute;
  display: grid;
  place-items: center;
  box-sizing: border-box;
  border: 2px dashed #487d63;
  background: #e1f1e6ee;
  border-radius: 3px;
  color: #214b3a;
  font-weight: 700;
  cursor: pointer;
  padding: 0;
}
.editor-slot.is-current {
  border-style: solid;
  border-color: #176a49;
}
.editor-slot.is-replacing {
  opacity: 0.35;
}
.editor-slot.is-draft {
  outline: 1px solid #246751;
  pointer-events: none;
  background: #9ad0af80;
}
.editor-empty {
  padding: 30px 8px;
  text-align: center;
  color: #596961;
}
.editor-notice {
  margin: 9px 0 1px;
  color: #914531;
  font-size: 13px;
}
.editor-word {
  display: flex;
  gap: 4px;
  margin-top: 5px;
}
.editor-word :deep(button) {
  padding-inline: 6px;
}
.slots-title {
  margin-top: 14px;
}
.editor-slot-card {
  margin-top: 8px;
  padding: 8px;
  background: #fff;
  border: 1px solid #e1e8e0;
  border-radius: 7px;
}
.editor-slot-card.is-current {
  border-color: #80ad95;
  background: #f4faf5;
}
.editor-slot-inputs {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 73px;
  gap: 6px;
}
.editor-slot-inputs :deep(.el-input-number) {
  width: 100%;
}
</style>
