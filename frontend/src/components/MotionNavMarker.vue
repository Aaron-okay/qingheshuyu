<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue';

const props = defineProps<{
  axis: 'vertical' | 'horizontal';
  selection: string;
  initialFrom?: string;
  activeSelector?: string;
}>();
const marker = ref<HTMLElement>();
let observer: ResizeObserver | undefined;
let initialFrame = 0;
let opening = true;

function position(selector = props.activeSelector ?? '[aria-current="page"], .current-section') {
  const indicator = marker.value;
  const nav = indicator?.parentElement;
  if (!indicator || !nav) return;
  const active = nav.querySelector<HTMLElement>(selector);
  if (!active || !active.offsetWidth || !active.offsetHeight) {
    indicator.dataset.placed = 'false';
    return;
  }
  const navBox = nav.getBoundingClientRect();
  const itemBox = active.getBoundingClientRect();
  const horizontal = props.axis === 'horizontal';
  const shift = horizontal
    ? itemBox.left - navBox.left + nav.scrollLeft
    : itemBox.top - navBox.top + nav.scrollTop + (itemBox.height - 20) / 2;
  indicator.style.setProperty('--marker-shift', `${shift}px`);
  indicator.style.setProperty('--marker-width', horizontal ? `${itemBox.width}px` : '3px');
  indicator.dataset.placed = 'true';
}

watch(
  () => props.selection,
  () => position(),
  { flush: 'post' },
);
onMounted(() => {
  position(props.initialFrom);
  initialFrame = requestAnimationFrame(() => {
    initialFrame = requestAnimationFrame(() => {
      opening = false;
      if (marker.value) marker.value.dataset.animated = 'true';
      position();
    });
  });
  const nav = marker.value?.parentElement;
  if (nav && 'ResizeObserver' in window) {
    observer = new ResizeObserver(() => {
      if (!opening) position();
    });
    observer.observe(nav);
    for (const item of Array.from(nav.children)) {
      if (item !== marker.value) observer.observe(item);
    }
    nav.querySelectorAll('a, button').forEach((item) => observer?.observe(item));
  }
});
onUnmounted(() => {
  cancelAnimationFrame(initialFrame);
  observer?.disconnect();
});
</script>

<template>
  <span ref="marker" class="motion-nav-marker" :class="`motion-nav-${axis}`" aria-hidden="true" />
</template>
