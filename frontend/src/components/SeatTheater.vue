<script setup lang="ts">
import { computed, ref, onBeforeUnmount, nextTick, watch } from 'vue';
import {
  Minus,
  Plus,
  Scan,
  Search,
  X,
  Maximize,
  Minimize,
  ArrowLeftRight,
  RotateCw,
  Monitor,
} from 'lucide-vue-next';
import type { LayoutItem } from '../types';
import { layoutItemKey as id } from '../layoutOperations';
import SeatTile from './SeatTile.vue';
import '../seatTiles.css';
const props = defineProps<{
  items: LayoutItem[];
  names: Record<string, string>;
  signals?: Record<string, { label: string; tone: string }>;
  numbers?: Record<string, string>;
  pins?: string[];
  title: string;
  viewKey: string;
}>();
const shell = ref<HTMLElement>(),
  surface = ref<HTMLElement>(),
  shown = ref(false),
  native = ref(false),
  quiet = ref(false);
const mode = ref('大字'),
  teacher = ref(false),
  mirror = ref(false),
  query = ref(''),
  spot = ref(''),
  z = ref(1),
  x = ref(0),
  y = ref(0);
let auto = true,
  observer: ResizeObserver | undefined,
  idle = 0,
  previous: HTMLElement | null = null,
  overflow = '',
  priorInert = false;
const memory = () => 'qh-view4:' + props.viewKey;
const seats = computed(() => props.items.filter((i) => i.kind === 'seat'));
const results = computed(() => {
  const q = query.value.trim().toLowerCase();
  return q
    ? seats.value
        .filter((i) =>
          [i.label, i.deviceCode, i.device_code, props.names[id(i)], props.numbers?.[id(i)]].some(
            (s) =>
              String(s || '')
                .toLowerCase()
                .includes(q),
          ),
        )
        .slice(0, 15)
    : [];
});
const shapes = computed(() =>
  props.items.map((i) => {
    const a = ((Number(i.rotation) || 0) * Math.PI) / 180,
      c = Math.abs(Math.cos(a)),
      s = Math.abs(Math.sin(a));
    const w = Number(i.width) * c + Number(i.height) * s,
      h = Number(i.height) * c + Number(i.width) * s;
    return {
      i,
      cx: (+i.x + i.width / 2) * (teacher.value !== mirror.value ? -1 : 1),
      cy: (+i.y + i.height / 2) * (teacher.value ? -1 : 1),
      w,
      h,
    };
  }),
);
const box = computed(() => {
  const a = shapes.value;
  if (!a.length) return { cx: 0, cy: 0, w: 1, h: 1 };
  const l = Math.min(...a.map((p) => p.cx - p.w / 2)),
    r = Math.max(...a.map((p) => p.cx + p.w / 2)),
    t = Math.min(...a.map((p) => p.cy - p.h / 2)),
    b = Math.max(...a.map((p) => p.cy + p.h / 2));
  return { cx: (l + r) / 2, cy: (t + b) / 2, w: Math.max(1, r - l), h: Math.max(1, b - t) };
});
function pick(e: MouseEvent) {
  const k = document
    .elementFromPoint(e.clientX, e.clientY)
    ?.closest('[data-ref]')
    ?.getAttribute('data-ref');
  const p = shapes.value.find((a) => id(a.i) === k);
  if (p) focus(p.i);
  else fit();
}
function fit() {
  const el = surface.value;
  if (!el) return;
  const b = box.value;
  z.value = Math.max(0.1, Math.min(6, (el.clientWidth - 32) / b.w, (el.clientHeight - 30) / b.h));
  x.value = el.clientWidth / 2 - b.cx * z.value;
  y.value = el.clientHeight / 2 - b.cy * z.value;
  spot.value = '';
  auto = true;
}
function limit() {
  const el = surface.value;
  if (!el) return;
  const b = box.value;
  x.value = Math.min(
    el.clientWidth - 32 - (b.cx - b.w / 2) * z.value,
    Math.max(32 - (b.cx + b.w / 2) * z.value, x.value),
  );
  y.value = Math.min(
    el.clientHeight - 32 - (b.cy - b.h / 2) * z.value,
    Math.max(32 - (b.cy + b.h / 2) * z.value, y.value),
  );
}
function zoom(
  next: number,
  px = surface.value!.clientWidth / 2,
  py = surface.value!.clientHeight / 2,
) {
  auto = false;
  const k = Math.min(6, Math.max(0.1, next)) / z.value;
  x.value = px - (px - x.value) * k;
  y.value = py - (py - y.value) * k;
  z.value *= k;
  limit();
}
function focus(i: LayoutItem) {
  const el = surface.value!,
    p = shapes.value.find((s) => s.i === i);
  if (!p) return;
  auto = false;
  spot.value = id(i);
  query.value = '';
  z.value = Math.min(
    6,
    Math.max(
      z.value,
      Math.min(
        320 / elSafe(p.w),
        (el.clientWidth * 0.7) / elSafe(p.w),
        (el.clientHeight * 0.65) / elSafe(p.h),
      ),
    ),
  );
  x.value = el.clientWidth / 2 - p.cx * z.value;
  y.value = el.clientHeight / 2 - p.cy * z.value;
}
function elSafe(v: number) {
  return Math.max(1, v);
}
function wheel(e: WheelEvent) {
  const b = surface.value!.getBoundingClientRect();
  zoom(
    z.value * Math.exp(-e.deltaY * (e.deltaMode ? 0.04 : 0.0018)),
    e.clientX - b.left,
    e.clientY - b.top,
  );
  wake();
}
type Point = { x: number; y: number };
const fingers = new Map<number, Point>();
function center() {
  const [a, b] = [...fingers.values()];
  return b
    ? { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2, d: Math.max(1, Math.hypot(a.x - b.x, a.y - b.y)) }
    : { ...a, d: 1 };
}
function down(e: PointerEvent) {
  if (e.button !== 0) return;
  query.value = '';
  surface.value!.setPointerCapture(e.pointerId);
  fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
}
function move(e: PointerEvent) {
  if (!fingers.has(e.pointerId)) return;
  const before = center();
  fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
  const p = center(),
    b = surface.value!.getBoundingClientRect();
  if (fingers.size === 2) zoom((z.value * p.d) / before.d, before.x - b.left, before.y - b.top);
  x.value += p.x - before.x;
  y.value += p.y - before.y;
  limit();
  auto = false;
}
function wake() {
  quiet.value = false;
  clearTimeout(idle);
  idle = window.setTimeout(() => (quiet.value = true), 3400);
}
function fullChanged() {
  if (!shown.value) return;
  if (native.value && !document.fullscreenElement) {
    close();
    return;
  }
  native.value = document.fullscreenElement === shell.value;
}
function enter() {
  if (!document.fullscreenElement && shell.value?.requestFullscreen)
    void shell.value.requestFullscreen().catch(() => {
      native.value = false;
    });
}
function close() {
  if (!shown.value) return;
  try {
    localStorage.setItem(
      memory(),
      JSON.stringify({
        mode: mode.value,
        teacher: teacher.value,
        mirror: mirror.value,
        auto,
        z: z.value,
        x: x.value,
        y: y.value,
        w: surface.value?.clientWidth,
        h: surface.value?.clientHeight,
      }),
    );
  } catch {}
  shown.value = false;
  native.value = false;
  fingers.clear();
  clearTimeout(idle);
  observer?.disconnect();
  document.removeEventListener('fullscreenchange', fullChanged);
  window.removeEventListener('keydown', keys, true);
  if (document.fullscreenElement === shell.value) void document.exitFullscreen().catch(() => {});
  document.body.style.overflow = overflow;
  const app = document.getElementById('app');
  if (app) app.inert = priorInert;
  previous?.focus({ preventScroll: true });
}
function keys(e: KeyboardEvent) {
  wake();
  e.stopPropagation();
  if (e.key === 'Escape') {
    e.preventDefault();
    close();
    return;
  }
  if (e.target instanceof HTMLInputElement) return;
  if (e.key === '+' || e.key === '=') zoom(z.value * 1.25);
  if (e.key === '-') zoom(z.value / 1.25);
  if (e.key === '0') fit();
}
async function open() {
  if (shown.value) return;
  shown.value = true;
  previous = document.activeElement as HTMLElement;
  overflow = document.body.style.overflow;
  document.body.style.overflow = 'hidden';
  const app = document.getElementById('app');
  if (app) {
    priorInert = app.inert;
    app.inert = true;
  }
  window.addEventListener('keydown', keys, true);
  document.addEventListener('fullscreenchange', fullChanged);
  query.value = '';
  spot.value = '';
  wake();
  let prefs;
  try {
    prefs = JSON.parse(localStorage.getItem(memory()) || 'null');
  } catch {}
  mode.value = prefs?.mode || '大字';
  teacher.value = !!prefs?.teacher;
  mirror.value = !!prefs?.mirror;
  await nextTick();
  if (!shown.value) return;
  shell.value?.focus();
  enter();
  fit();
  const el = surface.value!;
  if (
    prefs &&
    !prefs.auto &&
    [prefs.x, prefs.y, prefs.z, prefs.w, prefs.h].every(Number.isFinite) &&
    prefs.z >= 0.1 &&
    prefs.z <= 6
  ) {
    auto = false;
    z.value = prefs.z;
    x.value = prefs.x + (el.clientWidth - prefs.w) / 2;
    y.value = prefs.y + (el.clientHeight - prefs.h) / 2;
    limit();
  }
  let w = el.clientWidth,
    h = el.clientHeight;
  observer = new ResizeObserver(() => {
    if (auto) fit();
    else {
      x.value += (el.clientWidth - w) / 2;
      y.value += (el.clientHeight - h) / 2;
      limit();
    }
    w = el.clientWidth;
    h = el.clientHeight;
  });
  observer.observe(el);
}
watch(() => props.viewKey, close);
onBeforeUnmount(close);
defineExpose({ open, shown });
</script>
<template>
  <Teleport to="body"
    ><div
      v-if="shown"
      ref="shell"
      tabindex="-1"
      class="qh-theater"
      role="dialog"
      aria-modal="true"
      aria-label="只读座位大图"
      @pointermove="wake"
      @pointerdown="wake"
      @contextmenu.prevent
    >
      <header>
        <strong><Monitor :size="21" />{{ title }}</strong
        ><span>只读预览 · {{ seats.length }} 座</span>
        <div class="qh-find">
          <Search :size="16" /><input
            v-model="query"
            placeholder="搜索姓名或机位"
            @keydown.enter="results[0] && focus(results[0])"
          />
          <div v-if="query.trim()" class="qh-found">
            <button v-for="i in results" :key="id(i)" @click="focus(i)">
              {{ i.label }}　{{ names[id(i)] || '空位' }}</button
            ><small v-if="!results.length">没有匹配项</small>
          </div>
        </div>
        <button v-if="!native" @click="enter" aria-label="浏览器全屏">
          <Maximize :size="18" />
        </button>
        <button @click="close" aria-label="退出预览" title="退出预览 (Esc)"><X /></button>
      </header>
      <div
        class="qh-surface"
        :data-mode="mode"
        ref="surface"
        @wheel.prevent="wheel"
        @pointerdown="down"
        @pointermove="move"
        @pointerup="fingers.delete($event.pointerId)"
        @pointercancel="fingers.delete($event.pointerId)"
        @lostpointercapture="fingers.delete($event.pointerId)"
        @dblclick.self="pick"
      >
        <div
          v-for="p in shapes"
          :key="id(p.i)"
          class="qh-map-item"
          :data-ref="id(p.i)"
          :class="[
            p.i.kind,
            {
              hit: spot === id(p.i),
              fault: p.i.fault_status === 'fault',
              empty: !names[id(p.i)],
              off: !p.i.usable,
              pin: pins?.includes(id(p.i)),
            },
          ]"
          :style="{
            left: x + (p.cx - p.w / 2) * z + 'px',
            top: y + (p.cy - p.h / 2) * z + 'px',
            width: p.w * z + 'px',
            height: p.h * z + 'px',
          }"
          @dblclick.stop="focus(p.i)"
        >
          <SeatTile
            v-if="p.i.kind === 'seat'"
            :item="p.i"
            :name="names[id(p.i)]"
            :pin="!!pins?.includes(id(p.i))"
          />
          <b v-else>{{ p.i.label }}</b>
          <span
            v-if="signals?.[id(p.i)] && p.w * z > 60"
            class="theater-status"
            :class="signals[id(p.i)].tone"
            >{{ signals[id(p.i)].label }}</span
          >
        </div>
      </div>
      <footer :class="{ quiet }">
        <button title="缩小" @click="zoom(z / 1.25)"><Minus :size="18" /></button
        ><span>{{ Math.round(z * 100) }}%</span
        ><button title="放大" @click="zoom(z * 1.25)"><Plus :size="18" /></button>
        <button @click="fit"><Scan :size="17" />适应</button><i />
        <button
          v-for="m in ['精美', '极简', '大字']"
          :key="m"
          :class="{ on: mode === m }"
          @click="mode = m"
        >
          {{ m }}</button
        ><i />
        <button
          @click="
            teacher = !teacher;
            fit();
          "
          title="切换视角，旋转 180°"
        >
          <RotateCw :size="16" />{{ teacher ? '教师视角' : '学生视角' }}
        </button>
        <button
          @click="
            mirror = !mirror;
            fit();
          "
          :class="{ on: mirror }"
        >
          <ArrowLeftRight :size="16" />镜像
        </button>
      </footer>
    </div></Teleport
  >
</template>
<style>
.qh-theater {
  position: fixed;
  inset: 0;
  z-index: 10000;
  display: grid;
  grid-template-rows: auto minmax(0, 1fr) 66px;
  background: #f5f9fd;
  color: #18374b;
  overflow: hidden;
  font:
    15px/1.3 'Microsoft Yahei',
    sans-serif;
  outline: 0;
}
.qh-theater header,
.qh-theater strong,
.qh-theater footer,
.qh-theater button,
.qh-find {
  display: flex;
  gap: 8px;
  align-items: center;
}
.qh-theater header {
  padding: 10px 20px;
  background: #fff;
  border-bottom: 1px solid #d9e6ef;
  z-index: 2;
  gap: 16px;
}
.qh-theater strong {
  font-size: 19px;
}
.qh-theater header > span {
  color: #607789;
}
.qh-theater button {
  border: 0;
  background: transparent;
  color: inherit;
  padding: 8px 11px;
  cursor: pointer;
  font: inherit;
  border-radius: 10px;
  justify-content: center;
  white-space: nowrap;
}
.qh-theater button:hover,
.qh-theater button.on {
  background: #dcf5f2;
  color: #006960;
}
.qh-find {
  margin-left: auto;
  position: relative;
  border: 1px solid #d4e4ee;
  background: #f7fafc;
  padding: 8px 12px;
  border-radius: 10px;
  max-width: 40%;
}
.qh-find input {
  outline: none;
  min-width: 0;
  width: 185px;
  font: inherit;
  background: none;
  border: none;
}
.qh-found {
  position: absolute;
  top: 105%;
  left: 0;
  right: 0;
  background: white;
  box-shadow: 0 6px 18px #27456525;
  padding: 8px;
  border-radius: 10px;
  max-height: 48vh;
  overflow: auto;
}
.qh-found button {
  width: 100%;
  justify-content: flex-start;
}
.qh-surface {
  position: relative;
  touch-action: none;
  cursor: grab;
  overflow: hidden;
  user-select: none;
}
.qh-surface:active {
  cursor: grabbing;
}
.qh-map-item {
  position: absolute;
  box-sizing: border-box;
  border: 1px solid #b4d8df;
  background: #ebf7f9;
  color: #165162;
  display: grid;
  place-items: center;
  container-type: size;
  border-radius: 11px;
}
.qh-map-item > b {
  font-size: min(7cqw, 50cqh, 32px);
}
.qh-map-item.seat {
  display: block;
  background: linear-gradient(160deg, white, #edfbfc);
  box-shadow: 0 2px 1px #265f7126;
  --pc: #1885c9;
  --sub: #3f6581;
  --who: #112f43;
}
.qh-map-item.seat.empty {
  background: #f8fbff;
  border-style: dashed;
  --who: #657b8c;
}
.qh-map-item.seat.pin {
  background: #fff5d9;
  border-color: #e1b359;
  --pc: #986009;
}
.qh-map-item.seat.off {
  background: #e5eaf0;
  --who: #596979;
}
.qh-map-item.seat.fault {
  background: #fff1ee;
  border-color: #ee917a;
  --who: #ab3a26;
  --pc: #be4934;
}
.qh-map-item.seat.hit {
  outline: 4px solid #0481e1;
  outline-offset: 2px;
  background: #ddf5ff;
}
.qh-theater footer {
  position: absolute;
  bottom: 10px;
  left: 50%;
  transform: translateX(-50%);
  background: #fff;
  box-shadow: 0 4px 24px #1839491a;
  border: 1px solid #d9e5ef;
  padding: 6px;
  border-radius: 16px;
  max-width: 96%;
  overflow: auto;
  gap: 4px;
  transition: opacity 0.2s;
}
.qh-theater footer.quiet:not(:hover) {
  opacity: 0;
  pointer-events: none;
}
.qh-theater footer i {
  height: 18px;
  border-left: 1px solid #dae3ec;
}
.qh-theater footer span {
  min-width: 46px;
  text-align: center;
}
@media (max-width: 760px) {
  .qh-theater header {
    padding: 7px;
    gap: 4px;
  }
  .qh-theater header > span {
    display: none;
  }
  .qh-theater strong {
    font-size: 14px;
    flex: 1;
  }
  .qh-theater footer {
    width: 96%;
    font-size: 13px;
  }
  .qh-theater button {
    padding: 8px;
  }
  .qh-theater strong svg {
    display: none;
  }
}
</style>

<style scoped>
.qh-map-item .theater-status {
  position: absolute;
  top: -8px;
  right: 0;
  z-index: 5;
  border: 1px solid white;
  border-radius: 16px;
  font-size: clamp(11px, 1vw, 17px);
  padding: 2px 7px;
  font-weight: 600;
  color: white !important;
  background: #546577;
  pointer-events: none;
}
.qh-map-item .theater-status.warn {
  background: #ae4314;
}
.qh-map-item .theater-status.busy {
  background: #3959ad;
}
.qh-map-item .theater-status.good {
  background: #087660;
}
</style>
