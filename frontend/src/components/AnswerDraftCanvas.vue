<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { Eraser, Redo2, Trash2, Undo2, X } from 'lucide-vue-next';
import {
  appendDraftCommand,
  draftPoint,
  maxPointsPerStroke,
  moveDraftCursor,
  visibleDraftStrokes,
  type DraftHistory,
  type DraftPoint,
  type DraftStroke,
} from '../assessment/tabDraftStorage';

const props = defineProps<{
  history: DraftHistory;
  questionNumber: number;
  storageError: boolean;
}>();
const emit = defineEmits<{ change: [history: DraftHistory]; close: [] }>();
const canvas = ref<HTMLCanvasElement>();
const erasing = ref(false);
const canUndo = computed(() => props.history.cursor > 0);
const canRedo = computed(() => props.history.cursor < props.history.commands.length);
const canClear = computed(() =>
  visibleDraftStrokes(props.history).some((stroke) => stroke.kind === 'pen'),
);
let observer: ResizeObserver | undefined;
let drawing: { pointerId: number; stroke: DraftStroke } | undefined;
let logicalWidth = 1,
  logicalHeight = 1;

function setupStroke(context: CanvasRenderingContext2D, kind: DraftStroke['kind']) {
  context.globalCompositeOperation = kind === 'eraser' ? 'destination-out' : 'source-over';
  context.fillStyle = context.strokeStyle = '#ff0000';
  context.lineWidth = kind === 'eraser' ? 20 : 3;
  context.lineCap = context.lineJoin = 'round';
}
function dot(context: CanvasRenderingContext2D, point: DraftPoint) {
  context.beginPath();
  context.arc(
    point[0] * logicalWidth,
    point[1] * logicalHeight,
    context.lineWidth / 2,
    0,
    Math.PI * 2,
  );
  context.fill();
}
function paintStroke(context: CanvasRenderingContext2D, stroke: DraftStroke) {
  setupStroke(context, stroke.kind);
  const [start, ...rest] = stroke.points;
  if (!rest.length) {
    dot(context, start);
    return;
  }
  context.beginPath();
  context.moveTo(start[0] * logicalWidth, start[1] * logicalHeight);
  for (const [x, y] of rest) context.lineTo(x * logicalWidth, y * logicalHeight);
  context.stroke();
}
function repaint() {
  const context = canvas.value?.getContext('2d');
  if (!context) return;
  context.clearRect(0, 0, logicalWidth, logicalHeight);
  for (const stroke of visibleDraftStrokes(props.history)) paintStroke(context, stroke);
  if (drawing) paintStroke(context, drawing.stroke);
}
function resizeCanvas() {
  const board = canvas.value;
  if (!board) return;
  const rect = board.getBoundingClientRect();
  if (!rect.width || !rect.height) return;
  logicalWidth = rect.width;
  logicalHeight = rect.height;
  const scale = Math.min(window.devicePixelRatio || 1, 2, 4096 / Math.max(rect.width, rect.height));
  board.width = Math.max(1, Math.round(logicalWidth * scale));
  board.height = Math.max(1, Math.round(logicalHeight * scale));
  board
    .getContext('2d')
    ?.setTransform(board.width / logicalWidth, 0, 0, board.height / logicalHeight, 0, 0);
  repaint();
}
function pointFrom(event: PointerEvent, rect: DOMRect): DraftPoint {
  return draftPoint(
    (event.clientX - rect.left) / rect.width,
    (event.clientY - rect.top) / rect.height,
  );
}
function beginStroke(event: PointerEvent) {
  if (event.button !== 0 || drawing) return;
  const board = canvas.value;
  const context = board?.getContext('2d');
  if (!board || !context) return;
  event.preventDefault();
  board.focus({ preventScroll: true });
  board.setPointerCapture(event.pointerId);
  drawing = {
    pointerId: event.pointerId,
    stroke: {
      kind: erasing.value ? 'eraser' : 'pen',
      points: [pointFrom(event, board.getBoundingClientRect())],
    },
  };
  paintStroke(context, drawing.stroke);
}
function extendStroke(event: PointerEvent) {
  const board = canvas.value;
  const context = board?.getContext('2d');
  if (!board || !context || !drawing || drawing.pointerId !== event.pointerId) return;
  const rect = board.getBoundingClientRect();
  const stroke = drawing.stroke;
  const coalesced = event.getCoalescedEvents?.() ?? [];
  for (const sample of coalesced.length ? coalesced : [event]) {
    const next = pointFrom(sample, rect);
    const previous = stroke.points[stroke.points.length - 1];
    if (next[0] === previous[0] && next[1] === previous[1]) continue;
    paintStroke(context, { kind: stroke.kind, points: [previous, next] });
    // Thin very long strokes without cutting them off in the middle of drawing.
    if (stroke.points.length >= maxPointsPerStroke)
      stroke.points = stroke.points.filter(
        (_, index) => index % 2 === 0 || index === stroke.points.length - 1,
      );
    stroke.points.push(next);
  }
}
function finishStroke(event: PointerEvent) {
  if (!drawing || drawing.pointerId !== event.pointerId) return;
  if (event.type === 'pointerup') extendStroke(event);
  const completed = drawing.stroke;
  drawing = undefined;
  const board = canvas.value;
  if (board?.hasPointerCapture(event.pointerId)) board.releasePointerCapture(event.pointerId);
  emit('change', appendDraftCommand(props.history, completed));
}
function changeHistory(step: -1 | 1) {
  if (!drawing) emit('change', moveDraftCursor(props.history, step));
}
function clearCanvas() {
  if (!drawing && canClear.value)
    emit('change', appendDraftCommand(props.history, { kind: 'clear' }));
}
function handleShortcut(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    event.preventDefault();
    event.stopPropagation();
    emit('close');
  } else if (event.ctrlKey || event.metaKey) {
    const key = event.key.toLowerCase();
    if (key === 'z' || key === 'y') {
      event.preventDefault();
      changeHistory(key === 'y' || event.shiftKey ? 1 : -1);
    }
  }
}

watch(() => props.history, repaint);
onMounted(() => {
  resizeCanvas();
  if (canvas.value) {
    observer = new ResizeObserver(resizeCanvas);
    observer.observe(canvas.value);
    canvas.value.focus({ preventScroll: true });
  }
  window.addEventListener('resize', resizeCanvas);
});
onUnmounted(() => {
  observer?.disconnect();
  window.removeEventListener('resize', resizeCanvas);
});
</script>

<template>
  <div
    class="draft-overlay"
    :aria-label="`第 ${questionNumber} 题草稿`"
    role="region"
    @keydown="handleShortcut"
  >
    <canvas
      ref="canvas"
      class="draft-canvas"
      :class="{ 'is-erasing': erasing }"
      tabindex="0"
      aria-label="草稿画板"
      @pointerdown.stop="beginStroke"
      @pointermove="extendStroke"
      @pointerup="finishStroke"
      @pointercancel="finishStroke"
      @lostpointercapture="finishStroke"
      @contextmenu.prevent
    />
    <div class="draft-toolbar" role="group" aria-label="草稿工具栏">
      <button type="button" :disabled="!canUndo" @click="changeHistory(-1)"><Undo2 />撤销</button>
      <button type="button" :disabled="!canRedo" @click="changeHistory(1)"><Redo2 />反撤</button>
      <button type="button" :aria-pressed="erasing" @click="erasing = !erasing">
        <Eraser />橡皮
      </button>
      <button type="button" @click="clearCanvas"><Trash2 />清空</button>
      <button type="button" @click="emit('close')"><X />退出</button>
      <p v-if="storageError" class="draft-storage-warning" role="status">
        草稿未能暂存，请勿刷新页面。
      </p>
    </div>
  </div>
</template>

<style scoped>
.draft-overlay {
  position: absolute;
  z-index: 5;
  inset: -1px;
  border-radius: inherit;
  background: rgb(0 0 0 / 6%);
  animation: draft-in 160ms ease-out;
}
@keyframes draft-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}
.draft-canvas {
  display: block;
  width: 100%;
  height: 100%;
  border-radius: inherit;
  touch-action: none;
  cursor:
    url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='24' height='24' viewBox='0 0 24 24'%3E%3Cpath fill='%233c464f' stroke='white' stroke-width='1.1' d='m3 21 1.8-6.1L16.4 3.3a2 2 0 0 1 2.8 0l1.5 1.5a2 2 0 0 1 0 2.8L9 19.2z'/%3E%3Cpath stroke='%23f00' stroke-width='1.5' stroke-linecap='round' d='m2.5 21.5 3-1'/%3E%3C/svg%3E")
      3 21,
    crosshair;
}
.draft-canvas.is-erasing {
  cursor:
    url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='24' height='24' viewBox='0 0 24 24'%3E%3Ccircle cx='12' cy='12' r='9.5' fill='%23ffffff55' stroke='%233c464f' stroke-width='1.2'/%3E%3C/svg%3E")
      12 12,
    crosshair;
}
.draft-canvas:focus {
  outline: none;
}
.draft-toolbar {
  position: absolute;
  inset: 0 auto auto 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: space-evenly;
  width: 44px;
  height: 300px;
  box-sizing: border-box;
  padding: 8px 0;
  border-radius: 0 12px 12px 0;
  background: #3c464f;
  color: rgb(255 255 255 / 60%);
}
.draft-toolbar button {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 0;
  border: 0;
  background: none;
  color: inherit;
  font: inherit;
  font-size: 12px;
  line-height: 12px;
  cursor: pointer;
  min-width: 26px;
}
.draft-toolbar button svg {
  width: 20px;
  height: 20px;
  stroke-width: 1.7;
  color: #e4edf1;
}
.draft-toolbar button:hover:not(:disabled) {
  color: #fff;
}
.draft-toolbar button[aria-pressed='true'] svg {
  color: #4385ff;
}
.draft-toolbar button:disabled {
  cursor: default;
  opacity: 0.42;
}
.draft-storage-warning {
  position: absolute;
  z-index: 1;
  top: 100%;
  right: 0;
  margin: 6px 0 0;
  padding: 5px 9px;
  border-radius: 5px;
  background: #3c464f;
  color: white;
  font-size: 12px;
  white-space: nowrap;
}
@media (prefers-reduced-motion: reduce) {
  .draft-overlay {
    animation: none;
  }
}
</style>
