<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue';

const props = defineProps<{
  selection: string | null;
  animateSelection: boolean;
  compact: boolean;
}>();
const layer = ref<HTMLElement>();
const pill = ref<HTMLElement>();
const trail = ref<SVGPathElement>();

type Bounds = { x: number; y: number; width: number; height: number };
const duration = 220;
let navigation: HTMLElement | null = null;
let activeItem: HTMLElement | null = null;
let drawn: Bounds | undefined;
let destination: Bounds | undefined;
let motion: { from: Bounds; start: number } | undefined;
let frame = 0;
let observer: ResizeObserver | undefined;
let motionPreference: MediaQueryList | undefined;

function measure(item: HTMLElement): Bounds | undefined {
  if (!navigation || !item.offsetWidth || !item.offsetHeight) return;
  const navBox = navigation.getBoundingClientRect();
  const itemBox = item.getBoundingClientRect();
  return {
    x: itemBox.left - navBox.left - navigation.clientLeft + navigation.scrollLeft,
    y: itemBox.top - navBox.top - navigation.clientTop + navigation.scrollTop,
    width: itemBox.width,
    height: itemBox.height,
  };
}

function draw(bounds: Bounds) {
  if (!pill.value || !layer.value) return;
  pill.value.style.transform = `translate3d(${bounds.x}px, ${bounds.y}px, 0)`;
  if (bounds.width !== drawn?.width) pill.value.style.width = `${bounds.width}px`;
  if (bounds.height !== drawn?.height) pill.value.style.height = `${bounds.height}px`;
  drawn = bounds;
  layer.value.dataset.placed = 'true';
}

function clearTrail() {
  trail.value?.removeAttribute('d');
  if (layer.value) layer.value.dataset.moving = 'false';
}

function drawTrail(origin: Bounds, head: Bounds, progress: number) {
  if (!trail.value) return;
  const headX = head.x + head.width / 2;
  const headY = head.y + head.height / 2;
  const originX = origin.x + origin.width / 2;
  const originY = origin.y + origin.height / 2;
  const direction = Math.sign(headY - originY);
  const distance = Math.abs(headY - originY);
  if (distance < 5 || progress >= 0.95) {
    trail.value.removeAttribute('d');
    return;
  }
  // The tail catches up to the moving pill, so long jumps don't light up every row.
  const pull = progress ** 2;
  const tailX = originX + (headX - originX) * pull;
  const tailY = headY - direction * Math.min(distance * (1 - pull), 136);
  const neckY = tailY + (headY - tailY) * 0.53;
  const headWidth = Math.min(head.width * 0.29, 60);
  const tailWidth = Math.min(origin.width * 0.29, 60) * (1 - 0.75 * progress);
  const neckX = (tailX + headX) / 2;
  const tailCap = (headY - tailY) * -0.15;
  const neckWidth = Math.min(13, headWidth * 0.22);
  trail.value.setAttribute(
    'd',
    `M ${tailX - tailWidth} ${tailY}
       Q ${tailX} ${tailY + tailCap} ${tailX + tailWidth} ${tailY}
       C ${tailX + tailWidth} ${neckY}, ${neckX + neckWidth} ${neckY}, ${headX + headWidth} ${headY}
       L ${headX - headWidth} ${headY}
       C ${neckX - neckWidth} ${neckY}, ${tailX - tailWidth} ${neckY}, ${tailX - tailWidth} ${tailY} Z`,
  );
  trail.value.style.opacity = String(Math.min(progress * 8, 1) * (1 - progress ** 1.7));
}

function tick(timestamp: number) {
  frame = 0;
  const target = destination;
  if (!motion || !target) return;
  const progress = Math.min(1, Math.max(0, (timestamp - motion.start) / duration));
  const eased = 1 - (1 - progress) ** 3;
  const { from } = motion;
  const blend = (first: number, last: number) => first + (last - first) * eased;
  const bounds = {
    x: blend(from.x, target.x),
    y: blend(from.y, target.y),
    width: target.width,
    height: target.height,
  };
  draw(bounds);
  if (progress < 1) {
    drawTrail(from, bounds, progress);
    frame = requestAnimationFrame(tick);
  } else {
    motion = undefined;
    clearTrail();
  }
}

function cancelMotion() {
  cancelAnimationFrame(frame);
  frame = 0;
  motion = undefined;
  clearTrail();
}

function sync(snap = false) {
  if (!navigation || !layer.value) return;
  const nextItem = props.selection
    ? navigation.querySelector<HTMLElement>(`[data-glass-nav-key="${CSS.escape(props.selection)}"]`)
    : null;
  const target = nextItem && measure(nextItem);
  if (!nextItem || !target) {
    cancelMotion();
    activeItem = null;
    drawn = undefined;
    destination = undefined;
    layer.value.dataset.placed = 'false';
    return;
  }
  const changed = activeItem !== nextItem;
  activeItem = nextItem;
  destination = target;
  const resized =
    drawn &&
    (Math.abs(drawn.width - target.width) > 0.5 || Math.abs(drawn.height - target.height) > 0.5);
  if (
    snap ||
    resized ||
    motionPreference?.matches ||
    !drawn ||
    (changed && !props.animateSelection)
  ) {
    cancelMotion();
    draw(target);
  } else if (changed) {
    // Retarget from the last painted position; resize events update the destination separately.
    motion = { from: drawn, start: performance.now() };
    layer.value.dataset.moving = 'true';
    if (!frame) frame = requestAnimationFrame(tick);
  } else if (!motion) {
    draw(target);
  }
}

const syncLayout = () => sync();
const syncPreference = () => sync(true);
watch(
  () => [props.selection, props.compact] as const,
  ([, compact], [, previousCompact]) => sync(compact !== previousCompact),
  { flush: 'post' },
);
onMounted(() => {
  navigation = layer.value?.parentElement ?? null;
  motionPreference = matchMedia('(prefers-reduced-motion: reduce)');
  motionPreference.addEventListener('change', syncPreference);
  if (navigation && 'ResizeObserver' in window) {
    observer = new ResizeObserver(syncLayout);
    observer.observe(navigation);
    for (const item of Array.from(navigation.children)) {
      if (item !== layer.value) observer.observe(item);
    }
  }
  sync();
});
onUnmounted(() => {
  observer?.disconnect();
  motionPreference?.removeEventListener('change', syncPreference);
  cancelMotion();
});
</script>

<template>
  <span ref="layer" class="glass-liquid-selection" aria-hidden="true">
    <svg class="glass-liquid-trail" focusable="false"><path ref="trail" /></svg>
    <span ref="pill" class="glass-liquid-pill"></span>
  </span>
</template>
