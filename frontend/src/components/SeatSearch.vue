<script setup lang="ts">
import { computed, ref } from 'vue';
import { Search } from 'lucide-vue-next';
import type { LayoutItem } from '../types';
import { layoutItemKey } from '../layoutOperations';
const props = withDefaults(
  defineProps<{
    items: LayoutItem[];
    names?: Record<string, string>;
    numbers?: Record<string, string>;
  }>(),
  { names: () => ({}), numbers: () => ({}) },
);
const emit = defineEmits<{ select: [item: LayoutItem, index: number] }>();
const keyword = ref('');
const matches = computed(() => {
  const query = keyword.value.trim().toLocaleLowerCase();
  return query
    ? props.items
        .map((item, index) => ({ item, index }))
        .filter(
          ({ item }) =>
            item.kind === 'seat' &&
            [
              item.label,
              item.deviceCode || item.device_code,
              props.names[layoutItemKey(item)],
              props.numbers[layoutItemKey(item)],
            ].some((value) => value?.toLocaleLowerCase().includes(query)),
        )
        .slice(0, 12)
    : [];
});
</script>
<template>
  <div class="seat-search">
    <el-input
      v-model="keyword"
      :prefix-icon="Search"
      clearable
      placeholder="搜索姓名、答题编号、位置或 PC 编号"
      aria-label="搜索机位"
    />
    <div v-if="keyword.trim()" class="seat-search-results" role="status">
      <button
        v-for="match in matches"
        :key="layoutItemKey(match.item)"
        @click="
          emit('select', match.item, match.index);
          keyword = '';
        "
      >
        <strong
          >{{ match.item.label }} · {{ match.item.deviceCode || match.item.device_code }}</strong
        >
        <span>{{
          names[layoutItemKey(match.item)] ||
          (match.item.fault_status === 'fault' ? '故障' : match.item.usable ? '空位' : '停用')
        }}</span>
      </button>
      <span v-if="!matches.length" class="muted">没有找到匹配的机位</span>
    </div>
  </div>
</template>
