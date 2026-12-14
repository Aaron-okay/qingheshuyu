<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { Hand, Minus, Plus, Scan, ScanLine } from 'lucide-vue-next';
import type { LayoutItem } from '../types';
import { fitCanvasZoom, resizeLayoutCanvas } from '../layoutGeometry';
import SeatCanvas from './SeatCanvas.vue';
import { layoutItemKey } from '../layoutOperations';

const props = withDefaults(
  defineProps<{
    width: number;
    height: number;
    items: LayoutItem[];
    names?: Record<string, string>;
    reminders?: Record<string, string>;
    selected?: string;
    selectedKeys?: string[];
    pins?: string[];
    problems?: string[];
    draggable?: boolean;
    viewKey?: string;
  }>(),
  {
    names: () => ({}),
    reminders: () => ({}),
    selected: '',
    selectedKeys: () => [],
    draggable: false,
    viewKey: '',
  },
);
const emit = defineEmits<{
  select: [item: LayoutItem, index: number, toggle?: boolean];
  reminder: [item: LayoutItem, index: number];
  'select-many': [keys: string[]];
  move: [index: number, x: number, y: number];
  resize: [width: number, height: number];
  'edit-start': [];
  'edit-end': [];
}>();
const viewport = ref<HTMLDivElement>();
const viewportWidth = ref(800);
const viewportHeight = ref(480);
const zoom = ref(1);
const handTool = ref(false);
const selectionTool = ref(false),
  selectionRectangle = ref<{ x: number; y: number; width: number; height: number }>();
const snapToGrid = ref(true);
const autoAlign = ref(true);
const gridSize = ref(10);
const panning = ref(false);
const resizing = ref(false);
let resizeObserver: ResizeObserver | undefined;
let automaticFit = true;
let stopGesture: (() => void) | undefined;

const worldStyle = computed(() => ({
  width: `${props.width * zoom.value + viewportWidth.value}px`,
  height: `${props.height * zoom.value + viewportHeight.value}px`,
}));
const canvasStyle = computed(() => ({
  width: `${props.width * zoom.value}px`,
  height: `${props.height * zoom.value}px`,
  left: `${viewportWidth.value / 2}px`,
  top: `${viewportHeight.value / 2}px`,
}));

async function fitView() {
  if (!viewport.value) return;
  automaticFit = true;
  zoom.value = props.pins
    ? Math.max(
        0.1,
        Math.min(
          6,
          (viewportWidth.value - 20) / props.width,
          (viewportHeight.value - 20) / props.height,
        ),
      )
    : fitCanvasZoom(props, { width: viewportWidth.value, height: viewportHeight.value });
  await nextTick();
  viewport.value.scrollLeft = (props.width * zoom.value) / 2;
  viewport.value.scrollTop = (props.height * zoom.value) / 2;
}

async function changeZoom(
  requested: number,
  anchorX = viewportWidth.value / 2,
  anchorY = viewportHeight.value / 2,
) {
  const surface = viewport.value;
  if (!surface) return;
  const nextZoom = Math.min(props.pins ? 6 : 3, Math.max(0.1, requested));
  const canvasX = (surface.scrollLeft + anchorX - viewportWidth.value / 2) / zoom.value;
  const canvasY = (surface.scrollTop + anchorY - viewportHeight.value / 2) / zoom.value;
  automaticFit = false;
  zoom.value = nextZoom;
  await nextTick();
  surface.scrollLeft = canvasX * nextZoom + viewportWidth.value / 2 - anchorX;
  surface.scrollTop = canvasY * nextZoom + viewportHeight.value / 2 - anchorY;
}

function zoomWheel(event: WheelEvent) {
  if ((!props.pins && !(event.ctrlKey || event.metaKey)) || panning.value || resizing.value) return;
  event.preventDefault();
  const bounds = viewport.value!.getBoundingClientRect();
  void changeZoom(
    zoom.value * Math.exp(-event.deltaY * 0.002),
    event.clientX - bounds.left,
    event.clientY - bounds.top,
  );
}

function captureGesture(
  event: PointerEvent,
  move: (event: PointerEvent) => void,
  finish: () => void,
) {
  const element = event.currentTarget as HTMLElement;
  stopGesture?.();
  element.setPointerCapture(event.pointerId);
  const stop = () => {
    element.removeEventListener('pointermove', move);
    element.removeEventListener('pointerup', stop);
    element.removeEventListener('pointercancel', stop);
    element.removeEventListener('lostpointercapture', stop);
    if (element.hasPointerCapture(event.pointerId)) element.releasePointerCapture(event.pointerId);
    stopGesture = undefined;
    finish();
  };
  stopGesture = stop;
  element.addEventListener('pointermove', move);
  element.addEventListener('pointerup', stop);
  element.addEventListener('pointercancel', stop);
  element.addEventListener('lostpointercapture', stop);
}

function startPan(event: PointerEvent) {
  if (event.button !== 0 && event.button !== 1) return;
  const target = event.target as HTMLElement;
  if (target.closest('.seat-reminder-control')) return;
  if (target.closest('.canvas-resize-handle')) return;
  if (
    (props.draggable || props.pins) &&
    selectionTool.value &&
    event.button === 0 &&
    (!!props.pins || !target.closest('.layout-object'))
  ) {
    startSelection(event);
    return;
  }
  if (event.button === 0 && !handTool.value && target.closest('.layout-object')) return;
  event.preventDefault();
  event.stopPropagation();
  const surface = viewport.value!;
  surface.focus({ preventScroll: true });
  const startX = event.clientX;
  const startY = event.clientY;
  const scrollLeft = surface.scrollLeft;
  const scrollTop = surface.scrollTop;
  panning.value = true;
  captureGesture(
    event,
    (moving) => {
      surface.scrollLeft = scrollLeft - (moving.clientX - startX);
      surface.scrollTop = scrollTop - (moving.clientY - startY);
    },
    () => {
      panning.value = false;
    },
  );
}

function startSelection(event: PointerEvent) {
  event.preventDefault();
  event.stopPropagation();
  const bounds = viewport.value!.querySelector('.canvas-frame')!.getBoundingClientRect();
  const point = (clientX: number, clientY: number) => ({
    x: Math.max(0, Math.min(props.width, (clientX - bounds.left) / zoom.value)),
    y: Math.max(0, Math.min(props.height, (clientY - bounds.top) / zoom.value)),
  });
  const start = point(event.clientX, event.clientY),
    prior = event.ctrlKey || event.metaKey ? props.selectedKeys : [];
  captureGesture(
    event,
    (moving) => {
      const end = point(moving.clientX, moving.clientY);
      const area = {
        x: Math.min(start.x, end.x),
        y: Math.min(start.y, end.y),
        width: Math.abs(end.x - start.x),
        height: Math.abs(end.y - start.y),
      };
      selectionRectangle.value = area;
      const keys = props.items
        .filter(
          (item) =>
            item.kind === 'seat' &&
            item.x < area.x + area.width &&
            item.x + item.width > area.x &&
            item.y < area.y + area.height &&
            item.y + item.height > area.y,
        )
        .map(layoutItemKey);
      emit('select-many', [...new Set([...prior, ...keys])]);
    },
    () => {
      selectionRectangle.value = undefined;
    },
  );
}
async function focusItem(key: string) {
  const item = props.items.find((item) => layoutItemKey(item) === key);
  if (!item || !viewport.value) return;
  const level = props.pins ? Math.min(2, 165 / item.width) : 0.65;
  if (zoom.value < level) await changeZoom(level);
  viewport.value.scrollLeft = (item.x + item.width / 2) * zoom.value;
  viewport.value.scrollTop = (item.y + item.height / 2) * zoom.value;
}

function tool(t: string) {
  handTool.value = t === 'hand';
  selectionTool.value = t === 'box';
}
defineExpose({ focusItem, tool, handTool, selectionTool, fitView });

function startResize(event: PointerEvent, direction: 'width' | 'height' | 'both') {
  if (!props.draggable || event.button !== 0) return;
  event.preventDefault();
  event.stopPropagation();
  const startX = event.clientX;
  const startY = event.clientY;
  const originalWidth = props.width;
  const originalHeight = props.height;
  const originalZoom = zoom.value;
  (event.currentTarget as HTMLElement).focus({ preventScroll: true });
  resizing.value = true;
  emit('edit-start');
  captureGesture(
    event,
    (moving) => {
      let width = originalWidth + (moving.clientX - startX) / originalZoom;
      let height = originalHeight + (moving.clientY - startY) / originalZoom;
      if (snapToGrid.value && !moving.altKey) {
        width = Math.round(width / gridSize.value) * gridSize.value;
        height = Math.round(height / gridSize.value) * gridSize.value;
      }
      const size = resizeLayoutCanvas(
        {
          width: direction === 'height' ? originalWidth : width,
          height: direction === 'width' ? originalHeight : height,
        },
        props.items,
      );
      emit('resize', size.width, size.height);
    },
    () => {
      resizing.value = false;
      emit('edit-end');
    },
  );
}

function nudgeSize(event: KeyboardEvent, direction: 'width' | 'height' | 'both') {
  if (!props.draggable || !['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(event.key))
    return;
  event.preventDefault();
  event.stopPropagation();
  const step = event.shiftKey ? 50 : gridSize.value;
  const size = resizeLayoutCanvas(
    {
      width:
        props.width +
        (direction !== 'height'
          ? event.key === 'ArrowRight'
            ? step
            : event.key === 'ArrowLeft'
              ? -step
              : 0
          : 0),
      height:
        props.height +
        (direction !== 'width'
          ? event.key === 'ArrowDown'
            ? step
            : event.key === 'ArrowUp'
              ? -step
              : 0
          : 0),
    },
    props.items,
  );
  emit('edit-start');
  emit('resize', size.width, size.height);
  emit('edit-end');
}

onMounted(() => {
  resizeObserver = new ResizeObserver(() => {
    if (!viewport.value) return;
    viewportWidth.value = viewport.value.clientWidth;
    viewportHeight.value = viewport.value.clientHeight;
    if (automaticFit) void fitView();
  });
  resizeObserver.observe(viewport.value!);
  void fitView();
});
watch(
  () => props.viewKey,
  () => nextTick(fitView),
);
onBeforeUnmount(() => {
  resizeObserver?.disconnect();
  stopGesture?.();
});
</script>

<template>
  <div class="canvas-view-tools">
    <el-button
      :icon="Minus"
      aria-label="缩小画布视图"
      :disabled="zoom <= 0.1"
      @click="changeZoom(zoom / 1.2)"
    />
    <span class="canvas-zoom-value">{{ Math.round(zoom * 100) }}%</span>
    <el-button
      :icon="Plus"
      aria-label="放大画布视图"
      :disabled="zoom >= (pins ? 6 : 3)"
      @click="changeZoom(zoom * 1.2)"
    />
    <el-button :icon="Scan" @click="fitView">适应窗口</el-button>
    <el-button
      v-if="!pins"
      :icon="Hand"
      :type="handTool ? 'primary' : 'default'"
      :aria-pressed="handTool"
      @click="
        handTool = !handTool;
        selectionTool = false;
      "
      >拖动画布</el-button
    >
    <template v-if="draggable">
      <el-button
        :icon="ScanLine"
        :type="selectionTool ? 'primary' : 'default'"
        :aria-pressed="selectionTool"
        @click="
          selectionTool = !selectionTool;
          handTool = false;
        "
        >框选机位</el-button
      >
      <el-checkbox v-model="snapToGrid">吸附网格</el-checkbox>
      <el-checkbox v-model="autoAlign">自动对齐</el-checkbox>
      <el-select v-model="gridSize" class="canvas-grid-step" aria-label="网格间距">
        <el-option v-for="step in [5, 10, 20]" :key="step" :value="step" :label="`${step} 像素`" />
      </el-select>
    </template>
  </div>
  <div
    ref="viewport"
    class="canvas-viewport"
    :class="{ 'hand-tool': handTool, panning, resizing }"
    tabindex="0"
    aria-label="座位画布视图"
    @wheel="zoomWheel"
    @pointerdown.capture="startPan"
  >
    <div class="canvas-world" :style="worldStyle">
      <div class="canvas-frame" :style="canvasStyle">
        <SeatCanvas
          :width="width"
          :height="height"
          :items="items"
          :names="names"
          :reminders="reminders"
          :selected="selected"
          :selected-keys="selectedKeys"
          :pins="pins"
          :problems="problems"
          :draggable="draggable"
          :snap-to-grid="snapToGrid"
          :auto-align="autoAlign"
          :grid-size="gridSize"
          :display-scale="zoom"
          @select="(item, index, toggle) => emit('select', item, index, toggle)"
          @reminder="(item, index) => emit('reminder', item, index)"
          @move="(index, x, y) => emit('move', index, x, y)"
          @edit-start="emit('edit-start')"
          @edit-end="emit('edit-end')"
        />
        <div
          v-if="selectionRectangle"
          class="canvas-selection-box"
          :style="{
            left: `${selectionRectangle.x * zoom}px`,
            top: `${selectionRectangle.y * zoom}px`,
            width: `${selectionRectangle.width * zoom}px`,
            height: `${selectionRectangle.height * zoom}px`,
          }"
        />
        <template v-if="draggable">
          <button
            v-for="direction in ['width', 'height', 'both'] as const"
            :key="direction"
            class="canvas-resize-handle"
            :class="direction"
            :aria-label="
              { width: '拖动调整画布宽度', height: '拖动调整画布高度', both: '拖动调整画布大小' }[
                direction
              ]
            "
            :title="
              { width: '拖动调整画布宽度', height: '拖动调整画布高度', both: '拖动调整画布大小' }[
                direction
              ]
            "
            @pointerdown="startResize($event, direction)"
            @keydown="nudgeSize($event, direction)"
          />
        </template>
      </div>
    </div>
  </div>
  <p class="canvas-view-hint">
    拖动空白区域或按住鼠标中键移动视图，Ctrl + 滚轮缩放。<template v-if="draggable"
      >点击“框选机位”批量选择，Ctrl + 点击增减选择；固定的对象不会移动。拖动画布边缘调整大小，Alt
      暂停吸附，Shift 限定水平或垂直移动。</template
    >
  </p>
</template>
