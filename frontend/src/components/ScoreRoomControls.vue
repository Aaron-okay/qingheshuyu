<script setup lang="ts">
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import { request, runAction } from '../api';

const props = defineProps<{ publicationId: string }>();
type Room = {
  id: string;
  name: string;
  show: null | { publication: number; paused: boolean; masked: boolean; until: string };
};
const rooms = ref<Room[]>([]);
const id = ref('');
const selected = computed(() => rooms.value.find((r) => r.id === id.value));
const live = computed(() => selected.value?.show);
const same = computed(() => String(live.value?.publication) === props.publicationId);
const code = ref(''),
  name = ref(''),
  busy = ref(false),
  masked = ref(true);
const url = window.location.origin + window.location.pathname + '#/projection/room/scores';
const endpoint = '/assessment/score-rooms';
const syncFailed = ref(false);
const now = ref(Date.now());
const remain = computed(() =>
  live.value ? Math.max(0, Math.ceil((Date.parse(live.value.until) - now.value) / 1000)) : 0,
);
const remainText = computed(
  () => Math.floor(remain.value / 60) + ' 分 ' + String(remain.value % 60).padStart(2, '0') + ' 秒',
);
let clock: ReturnType<typeof setInterval> | undefined;
let serial = 0;
let loading = false;
let nextSync = 0;
async function load(last = false) {
  const seq = ++serial;
  const result = await request<Room[]>(endpoint);
  if (seq !== serial) return;
  rooms.value = result;
  syncFailed.value = false;
  if (last || !selected.value) id.value = (last ? rooms.value.at(-1) : rooms.value[0])?.id ?? '';
}
async function act(action: string) {
  const room = selected.value;
  if (action === 'unbind' && !window.confirm('解除与「' + room?.name + '」的绑定并停止投屏？'))
    return;
  if (
    action === 'start' &&
    live.value &&
    !same.value &&
    !window.confirm('替换该机房正在展示的任务？')
  )
    return;
  if (busy.value) return;
  ++serial;
  busy.value = true;
  await runAction(
    async () => {
      if (action === 'bind') {
        await request(endpoint, 'POST', { code: code.value, name: name.value });
        code.value = '';
        name.value = '';
      } else if (room) {
        await request(
          '/assessment/publications/' + props.publicationId + '/score-rooms/' + room.id,
          'POST',
          { action, masked: action === 'privacy' ? !room.show?.masked : masked.value },
        );
      }
      await load(action === 'bind');
    },
    action === 'bind' ? '绑定成功，请选择任务投屏' : '机房投屏已更新',
  );
  busy.value = false;
}
async function sync() {
  if (document.hidden || busy.value || loading) return;
  loading = true;
  try {
    await load();
  } catch {
    syncFailed.value = true;
  } finally {
    loading = false;
    nextSync = Date.now() + 5000;
  }
}
onMounted(() => {
  void sync();
  clock = setInterval(() => {
    now.value = Date.now();
    if (now.value >= nextSync) void sync();
  }, 1000);
  document.addEventListener('visibilitychange', sync);
});
onBeforeUnmount(() => {
  serial++;
  clearInterval(clock);
  document.removeEventListener('visibilitychange', sync);
});
</script>
<template>
  <div class="room-controls" v-loading="busy">
    <p>在机房大屏打开并收藏以下网址，无需登录。首次使用时，在这里输入屏幕上的配对码。</p>
    <a :href="url" target="_blank" rel="noopener noreferrer">{{ url }}</a>
    <div class="room-line">
      <el-input v-model="name" placeholder="机房名称" maxlength="24" />
      <el-input v-model="code" placeholder="6 位配对码" inputmode="numeric" maxlength="6" />
      <el-button :disabled="!name.trim() || !/^\d{6}$/.test(code)" @click="act('bind')"
        >绑定机房</el-button
      >
    </div>
    <p role="status" v-if="syncFailed" class="room-alert">
      同步中断，正在重连。<el-button text @click="sync">立即重试</el-button>
    </p>
    <template v-if="rooms.length && !syncFailed">
      <div class="room-line">
        <el-select v-model="id" placeholder="选择机房">
          <el-option v-for="room in rooms" :key="room.id" :label="room.name" :value="room.id" />
        </el-select>
        <el-button text @click="act('unbind')">解除绑定</el-button>
      </div>
      <div v-if="live" class="room-watch" :class="{ soon: remain <= 300 }">
        <span>{{ live.paused ? '已暂停 · 仍在计时' : same ? '正在投屏' : '其他任务投屏中' }}</span>
        <strong>{{ remain ? '剩余 ' + remainText : '正在核对截止时间' }}</strong>
      </div>
      <p v-if="live">
        {{ live.masked ? '姓名已隐藏' : '显示姓名' }} · 至
        {{
          new Date(live.until).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false })
        }}
      </p>
      <p v-if="live && remain <= 300 && remain > 0 && same" class="room-alert">
        投屏即将结束。如需继续展示，请延长投屏时间。
      </p>
      <div v-if="same && live" class="room-actions">
        <el-button type="primary" @click="act(live.paused ? 'resume' : 'pause')">{{
          live.paused ? '继续投屏' : '暂停投屏'
        }}</el-button>
        <el-button @click="act('privacy')">{{ live.masked ? '显示姓名' : '隐藏姓名' }}</el-button>
        <el-button @click="act('extend')">延长 30 分钟</el-button>
        <el-button type="danger" plain @click="act('stop')">停止投屏</el-button>
      </div>
      <div v-else class="room-line">
        <el-checkbox v-model="masked">隐藏姓名</el-checkbox>
        <el-button type="primary" @click="act('start')"
          >{{ live ? '切换至本场' : '开始投屏' }} · 90 分钟</el-button
        >
      </div>
    </template>
    <p>配对码 3 分钟有效。请只绑定自己管理的设备，清除浏览器站点数据后需重新配对。</p>
  </div>
</template>
<style scoped>
.room-controls {
  line-height: 1.65;
}
.room-controls a {
  color: var(--el-color-primary);
  overflow-wrap: anywhere;
}
.room-line,
.room-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 14px 0;
  justify-content: space-between;
}
.room-actions {
  flex-wrap: wrap;
}
.room-actions .el-button {
  margin: 0;
}
.room-watch {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 16px;
  border-radius: 9px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  font-weight: 600;
}
.room-watch strong {
  font-size: 18px;
  font-variant-numeric: tabular-nums;
}
.room-watch.soon,
.room-alert {
  color: var(--el-color-warning-dark-2);
  background: var(--el-color-warning-light-9);
}
.room-alert {
  padding: 8px 12px;
  border-radius: 8px;
}
</style>
