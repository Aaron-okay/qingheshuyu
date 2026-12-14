<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue';
import { Hand, CheckCircle2 } from 'lucide-vue-next';
import { request } from '../api';
interface Signal {
  id?: string;
  course: string;
  seat?: string;
  raised_at: string | null;
  helping: number;
  done: number;
  revision: number;
}
const state = ref<Signal>(),
  failed = ref(false),
  busy = ref(false);
let timer: number,
  stopped = false,
  loading = false;
async function refresh(action = '') {
  if (loading || stopped) return;
  clearTimeout(timer);
  loading = true;
  busy.value = true;
  try {
    const result = await request<Signal>(
      '/student-assessment/live',
      'POST',
      action
        ? { id: state.value?.id, revision: state.value?.revision, action }
        : { id: 0, revision: 0 },
      { signal: AbortSignal.timeout(6500) },
    );
    state.value = result;
    failed.value = false;
  } catch {
    failed.value = true;
  } finally {
    loading = false;
    busy.value = false;
    if (!stopped)
      timer = window.setTimeout(
        () => refresh(),
        failed.value ? 4000 : state.value?.raised_at ? 5000 : 15000,
      );
  }
}
onMounted(() => refresh());
onUnmounted(() => {
  stopped = true;
  clearTimeout(timer);
});
</script>
<template>
  <section v-if="state?.id || failed" class="live-signal" aria-label="课堂互动">
    <strong v-if="state?.id">{{ state.course }} · {{ state.seat || '随堂互动' }}</strong>
    <span role="status">{{
      failed
        ? '互动连接中断，正在重试'
        : state?.helping
          ? '老师已接单'
          : state?.raised_at
            ? '已举手，等待老师'
            : '需要帮助？'
    }}</span>
    <template v-if="state?.id && !failed">
      <button
        type="button"
        :disabled="busy"
        :class="{ raised: state.raised_at }"
        @click="refresh(state.raised_at ? 'cancel' : 'raise')"
      >
        <Hand :size="16" />{{ state.raised_at ? '取消举手' : '举手求助' }}
      </button>
      <button
        type="button"
        :disabled="busy"
        :aria-pressed="!!state.done"
        @click="refresh(state.done ? 'undo' : 'done')"
      >
        <CheckCircle2 :size="16" />{{ state.done ? '任务已完成 · 撤销' : '完成课堂任务' }}
      </button>
    </template>
  </section>
</template>
<style scoped>
.live-signal {
  display: flex;
  align-items: center;
  gap: 8px 14px;
  flex-wrap: wrap;
  border-radius: 15px;
  padding: 10px 16px;
  margin: 8px 0 14px;
  background: color-mix(in srgb, var(--el-color-primary, #168571) 10%, transparent);
  font-size: 14px;
}
.live-signal span {
  margin-right: auto;
}
.live-signal button {
  display: inline-flex;
  gap: 6px;
  align-items: center;
  background: white;
  border: 1px solid #abc7c6;
  color: #155859;
  padding: 8px 13px;
  font: inherit;
  border-radius: 24px;
  cursor: pointer;
}
.live-signal button.raised {
  background: #ffedcd;
  color: #863c08;
  border-color: #efaf56;
}
.live-signal button[aria-pressed='true'] {
  background: #dcf7e9;
}
</style>
