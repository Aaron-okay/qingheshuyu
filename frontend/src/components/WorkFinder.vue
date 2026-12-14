<script setup lang="ts">
import { computed, ref, nextTick, onMounted, onUnmounted, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { Search, Star, ChevronRight, SlidersHorizontal } from 'lucide-vue-next';
import { teacherHome, menuHref, type TeacherMenuItem } from '../navigation';
const props = defineProps<{
  groups: { label: string; items: TeacherMenuItem[] }[];
  account: number;
  collapsed: boolean;
}>();
const router = useRouter(),
  route = useRoute();
const key = 'qh-finder4:' + props.account;
let saved: { stars: string[]; recent: string[]; density: string } = {
  stars: [],
  recent: [],
  density: '标准',
};
try {
  Object.assign(saved, JSON.parse(localStorage.getItem(key) || '{}'));
} catch {}
const stars = ref(saved.stars),
  recent = ref(saved.recent),
  density = ref(saved.density),
  open = ref(false),
  query = ref(''),
  input = ref<HTMLInputElement>();
const items = computed(() => [teacherHome, ...props.groups.flatMap((g) => g.items)]);
const results = computed(() =>
  items.value
    .filter((i) =>
      (i.label + ' ' + i.path).toLowerCase().includes(query.value.trim().toLowerCase()),
    )
    .sort((l, r) => score(l) - score(r)),
);
function score(i: TeacherMenuItem) {
  const k = menuHref(i);
  return stars.value.includes(k) ? -1 : recent.value.includes(k) ? recent.value.indexOf(k) : 99;
}
function persist() {
  document.documentElement.dataset.density = density.value;
  try {
    localStorage.setItem(
      key,
      JSON.stringify({ stars: stars.value, recent: recent.value, density: density.value }),
    );
  } catch {}
}
function star(k: string) {
  stars.value = stars.value.includes(k) ? stars.value.filter((x) => x !== k) : [k, ...stars.value];
  persist();
}
function jump(i?: TeacherMenuItem) {
  if (!i) return;
  open.value = false;
  void router.push(menuHref(i));
}
function show() {
  query.value = '';
  open.value = true;
  nextTick(() => input.value?.focus());
}
function keys(e: KeyboardEvent) {
  if (
    (e.ctrlKey || e.metaKey) &&
    e.key.toLowerCase() === 'k' &&
    !document.querySelector(
      '.qh-theater,.el-overlay:not([style*="display: none"]) .el-dialog[aria-modal=true]',
    )
  ) {
    e.preventDefault();
    show();
  }
}
watch(
  () => route.fullPath,
  () => {
    const entry = items.value.find(
      (i) => i.path === route.path && (!i.tab || i.tab === (route.query.tab || 'questions')),
    );
    if (entry) {
      const k = menuHref(entry);
      recent.value = [k, ...recent.value.filter((x) => x !== k)].slice(0, 6);
    }
    persist();
  },
  { immediate: true },
);
onMounted(() => window.addEventListener('keydown', keys));
onUnmounted(() => {
  window.removeEventListener('keydown', keys);
  delete document.documentElement.dataset.density;
});
</script>
<template>
  <button class="qh-find-nav" title="搜索功能 Ctrl+K" aria-label="搜索功能" @click="show">
    <Search :size="17" /><template v-if="!collapsed">搜索功能<kbd>Ctrl K</kbd></template>
  </button>
  <el-dialog
    v-model="open"
    title="快速访问"
    width="min(530px,94vw)"
    append-to-body
    @opened="input?.focus()"
  >
    <div class="qh-query">
      <Search :size="18" /><input
        ref="input"
        v-model="query"
        placeholder="搜索课程、排座、测评等功能"
        @keydown.enter="jump(results[0])"
      />
    </div>
    <div class="qh-results">
      <div v-for="i in results" :key="menuHref(i)">
        <button @click="jump(i)">
          <component :is="i.icon" :size="18" />{{ i.label
          }}<small>{{
            stars.includes(menuHref(i)) ? '常用' : recent.includes(menuHref(i)) ? '最近访问' : ''
          }}</small
          ><ChevronRight :size="15" />
        </button>
        <button
          :aria-label="'收藏' + i.label"
          :aria-pressed="stars.includes(menuHref(i))"
          @click="star(menuHref(i))"
        >
          <Star :size="17" :fill="stars.includes(menuHref(i)) ? '#f9bd44' : 'none'" />
        </button>
      </div>
      <p v-if="!results.length">没有匹配的功能</p>
    </div>
    <template #footer
      ><div class="qh-density">
        <SlidersHorizontal :size="16" />表格密度<el-radio-group
          v-model="density"
          @change="persist"
          size="small"
          ><el-radio-button v-for="d in ['紧凑', '标准', '宽松']" :key="d" :value="d">{{
            d
          }}</el-radio-button></el-radio-group
        >
      </div></template
    >
  </el-dialog>
</template>
