<script setup lang="ts">
import SeatTile from './SeatTile.vue';
import '../seatTiles.css';
import { computed, onBeforeUnmount, ref } from 'vue';
import { Monitor, LockKeyhole, Flag } from 'lucide-vue-next';
import type { LayoutItem } from '../types';
import { snapLayoutPosition } from '../layoutGeometry';
const props = withDefaults(
  defineProps<{
    width: number;
    height: number;
    items: LayoutItem[];
    signals?: Record<string, { label: string; tone: string }>;
    names?: Record<string, string>;
    reminders?: Record<string, string>;
    selected?: string;
    selectedKeys?: string[];
    pins?: string[];
    problems?: string[];
    draggable?: boolean;
    snapToGrid?: boolean;
    autoAlign?: boolean;
    gridSize?: number;
    displayScale?: number;
  }>(),
  {
    names: () => ({}),
    reminders: () => ({}),
    selected: '',
    selectedKeys: () => [],
    draggable: false,
    snapToGrid: true,
    autoAlign: true,
    gridSize: 10,
    displayScale: 1,
  },
);
const emit = defineEmits<{
  select: [item: LayoutItem, index: number, toggle?: boolean];
  reminder: [item: LayoutItem, index: number];
  move: [index: number, x: number, y: number];
  'edit-start': [];
  'edit-end': [];
}>();
const canvas = ref<HTMLDivElement>();
const guideX = ref<number>();
const guideY = ref<number>();
let stopDragging: (() => void) | undefined;
onBeforeUnmount(() => stopDragging?.());
const frameStyle = computed(() => {
  const minorGrid = props.gridSize * props.displayScale;
  const visibleGrid = minorGrid * Math.max(1, Math.ceil(6 / minorGrid));
  return {
    aspectRatio: `${props.width}/${props.height}`,
    backgroundSize: props.draggable ? `${visibleGrid}px ${visibleGrid}px` : undefined,
  };
});
const itemKey = (item: LayoutItem, index: number) =>
  item.id || item.itemKey || item.item_key || String(index);
const hasReminder = (item: LayoutItem, index: number) =>
  item.kind === 'seat' && Object.hasOwn(props.reminders, itemKey(item, index));
function reminderLabel(item: LayoutItem, index: number) {
  const note = props.reminders[itemKey(item, index)];
  return `${item.label} ${props.names[itemKey(item, index)] || ''} · 课堂标注${note ? `：${note}` : '（暂无备注）'}`;
}
function accessibleLabel(item: LayoutItem, index: number) {
  if (item.kind !== 'seat') return item.label;
  const status =
    item.fault_status === 'fault'
      ? '故障'
      : !item.usable
        ? '停用'
        : props.names[itemKey(item, index)] || '空位';
  return `${item.label} ${item.deviceCode || item.device_code || ''} ${status}${hasReminder(item, index) ? ' · 已标注' : ''}`;
}
function pointerDown(event: PointerEvent, item: LayoutItem, index: number) {
  if (event.button !== 0) return;
  emit('select', item, index, event.ctrlKey || event.metaKey || event.shiftKey);
  if (!props.draggable || item.locked || event.ctrlKey || event.metaKey || event.shiftKey) return;
  stopDragging?.();
  event.preventDefault();
  const element = event.currentTarget as HTMLElement;
  element.focus({ preventScroll: true });
  emit('edit-start');
  element.setPointerCapture(event.pointerId);
  const rectangle = canvas.value!.getBoundingClientRect(),
    startX = event.clientX,
    startY = event.clientY,
    originalX = Number(item.x),
    originalY = Number(item.y);
  const move = (moving: PointerEvent) => {
    const deltaX = ((moving.clientX - startX) * props.width) / rectangle.width;
    const deltaY = ((moving.clientY - startY) * props.height) / rectangle.height;
    const lockHorizontal = moving.shiftKey && Math.abs(deltaX) >= Math.abs(deltaY);
    const lockVertical = moving.shiftKey && !lockHorizontal;
    const position = snapLayoutPosition(
      {
        ...item,
        x: originalX + deltaX,
        y: originalY + deltaY,
        width: Number(item.width),
        height: Number(item.height),
      },
      props.items.filter((peer, peerIndex) => peerIndex !== index && peer.kind === item.kind),
      { width: props.width, height: props.height },
      {
        gridSize: props.gridSize,
        snapToGrid: props.snapToGrid && !moving.altKey,
        autoAlign: props.autoAlign && !moving.altKey,
        tolerance: (8 * props.width) / rectangle.width,
      },
    );
    guideX.value = lockVertical ? undefined : position.guideX;
    guideY.value = lockHorizontal ? undefined : position.guideY;
    emit(
      'move',
      index,
      lockVertical ? originalX : position.x,
      lockHorizontal ? originalY : position.y,
    );
  };
  const stop = () => {
    element.removeEventListener('pointermove', move);
    element.removeEventListener('pointerup', stop);
    element.removeEventListener('pointercancel', stop);
    element.removeEventListener('lostpointercapture', stop);
    if (element.hasPointerCapture(event.pointerId)) element.releasePointerCapture(event.pointerId);
    guideX.value = undefined;
    guideY.value = undefined;
    stopDragging = undefined;
    emit('edit-end');
  };
  stopDragging = stop;
  element.addEventListener('pointermove', move);
  element.addEventListener('pointerup', stop);
  element.addEventListener('pointercancel', stop);
  element.addEventListener('lostpointercapture', stop);
}
</script>
<template>
  <div ref="canvas" class="seat-canvas" :class="{ editing: draggable }" :style="frameStyle">
    <button
      v-for="(item, index) in items"
      :key="itemKey(item, index)"
      :data-seat-key="itemKey(item, index)"
      :aria-label="
        [accessibleLabel(item, index), signals?.[itemKey(item, index)]?.label]
          .filter(Boolean)
          .join(' · ')
      "
      :title="accessibleLabel(item, index)"
      class="layout-object"
      :class="[
        item.kind,
        {
          selected:
            selected === itemKey(item, index) || selectedKeys.includes(itemKey(item, index)),
          'modern-seat': !!pins && item.kind === 'seat',
          pinned: pins?.includes(itemKey(item, index)),
          'rule-error': problems?.includes(itemKey(item, index)),
          occupied: !!names[itemKey(item, index)],
          'empty-seat':
            item.kind === 'seat' &&
            !!item.usable &&
            item.fault_status !== 'fault' &&
            !names[itemKey(item, index)],
          unavailable: !item.usable,
          'fault-seat': item.fault_status === 'fault',
          'fixed-seat': item.locked,
          'reminder-seat': hasReminder(item, index),
        },
      ]"
      :style="{
        left: `${(Number(item.x) / width) * 100}%`,
        top: `${(Number(item.y) / height) * 100}%`,
        width: `${(Number(item.width) / width) * 100}%`,
        height: `${(Number(item.height) / height) * 100}%`,
        transform: `rotate(${item.rotation}deg)`,
      }"
      @pointerdown="pointerDown($event, item, index)"
      @keydown.enter.prevent="emit('select', item, index)"
      @keydown.space.prevent="emit('select', item, index)"
    >
      <span
        v-if="signals?.[itemKey(item, index)]"
        class="seat-live"
        :class="signals[itemKey(item, index)].tone"
        >{{ signals[itemKey(item, index)].label }}</span
      >
      <SeatTile
        v-if="pins && item.kind === 'seat'"
        :item="item"
        :name="names[itemKey(item, index)]"
        :pin="pins.includes(itemKey(item, index))"
      /><template v-else
        ><img
          v-if="item.kind === 'seat' && item.usable && names[itemKey(item, index)]"
          class="seat-computer-icon"
          src="/themes/doodle/brand.png"
          alt=""
        />
        <Monitor
          v-else-if="item.kind === 'seat'"
          class="seat-computer-icon seat-status-icon"
          aria-hidden="true"
        />
        <span v-if="item.kind === 'seat'" class="seat-heading"
          ><b>{{ item.label }}</b
          ><small>{{ item.deviceCode || item.device_code }}</small></span
        >
        <span v-else>{{ item.label }}</span
        ><strong v-if="item.kind === 'seat'">{{
          item.fault_status === 'fault'
            ? '故障'
            : !item.usable
              ? '停用'
              : names[itemKey(item, index)] || '空位'
        }}</strong> </template
      ><LockKeyhole v-if="item.locked && !pins" class="seat-lock-icon" aria-label="位置固定" />
      <span
        v-if="hasReminder(item, index)"
        class="seat-reminder-control"
        role="button"
        tabindex="0"
        :aria-label="reminderLabel(item, index)"
        :title="reminderLabel(item, index)"
        @pointerdown.stop
        @click.stop="emit('reminder', item, index)"
        @keydown.enter.stop.prevent="emit('reminder', item, index)"
        @keydown.space.stop.prevent="emit('reminder', item, index)"
        ><Flag aria-hidden="true"
      /></span>
    </button>
    <span
      v-if="guideX !== undefined"
      class="canvas-alignment-guide vertical"
      :style="{ left: `${(guideX / width) * 100}%` }"
    />
    <span
      v-if="guideY !== undefined"
      class="canvas-alignment-guide horizontal"
      :style="{ top: `${(guideY / height) * 100}%` }"
    />
  </div>
</template>

<style scoped>
.seat-canvas .layout-object.seat.reminder-seat {
  overflow: visible;
}
.seat-canvas .layout-object.seat.reminder-seat:not(.fault-seat):not(.unavailable) {
  border: 2px solid #8a66b5;
  background: #f0e8fc;
  box-shadow: inset 0 0 0 1px #faf6ff;
}
.seat-canvas .layout-object.seat.reminder-seat.selected {
  outline: 3px solid #b092d6;
  outline-offset: 2px;
}
.seat-canvas .layout-object.seat .seat-reminder-control {
  position: absolute;
  top: -7px;
  right: -7px;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  padding: 3px;
  border: 1px solid #8a66b5;
  border-radius: 7px;
  background: #76549f;
  color: white;
  cursor: pointer;
}
.seat-reminder-control svg {
  width: 15px;
  height: 15px;
}
.seat-reminder-control:focus-visible {
  outline: 3px solid #b092d6;
  outline-offset: 2px;
}
</style>

<style scoped>
.seat-live {
  position: absolute;
  z-index: 4;
  right: -3px;
  top: -6px;
  background: #546577;
  color: #fff !important;
  font-weight: 600;
  font-size: clamp(11px, 0.9vw, 14px);
  line-height: 1.4;
  letter-spacing: 0;
  padding: 1px 6px;
  border-radius: 20px;
  border: 1px solid white;
  pointer-events: none;
}
.seat-live.good {
  background: #087660;
}
.seat-live.warn {
  background: #ae4314;
}
.seat-live.busy {
  background: #3959ad;
}
</style>
