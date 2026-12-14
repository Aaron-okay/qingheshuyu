<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { request, runAction } from '../api';

import ScoreRoomControls from './ScoreRoomControls.vue';
const tab = ref('room');
const props = defineProps<{ publicationId: string; title: string; className: string }>();
const opened = defineModel<boolean>({ required: true });
const busy = ref(true);
const expiresAt = ref<string | null>(null);
const link = ref('');
const copied = ref(false);
const urlInput = ref<HTMLInputElement>();
const endpoint = `/assessment/publications/${props.publicationId}/score-display`;
const formatTime = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
});

onMounted(async () => {
  await runAction(async () => {
    expiresAt.value = (await request<{ expiresAt: string | null }>(endpoint)).expiresAt;
  });
  busy.value = false;
});

async function generate() {
  busy.value = true;
  await runAction(async () => {
    const grant = await request<{ token: string; expiresAt: string }>(endpoint, 'POST');
    expiresAt.value = grant.expiresAt;
    link.value = `${window.location.origin}${window.location.pathname}#/projection/scores/${props.publicationId}/${grant.token}`;
    copied.value = false;
  });
  busy.value = false;
}

async function stop() {
  busy.value = true;
  await runAction(async () => {
    await request(endpoint, 'DELETE');
    expiresAt.value = null;
    link.value = '';
    copied.value = false;
  }, '已停止成绩大屏');
  busy.value = false;
}

async function copyLink() {
  try {
    await navigator.clipboard.writeText(link.value);
    copied.value = true;
  } catch {
    urlInput.value?.focus();
    urlInput.value?.select();
    copied.value = document.execCommand('copy');
  }
}
</script>

<template>
  <el-dialog
    v-model="opened"
    title="成绩大屏"
    width="min(540px, 96vw)"
    :close-on-click-modal="false"
  >
    <p>
      <strong>{{ title }}</strong> · {{ className }}
    </p>
    <el-tabs v-model="tab"
      ><el-tab-pane label="固定机房" name="room" /><el-tab-pane label="临时链接" name="link"
    /></el-tabs>
    <ScoreRoomControls v-if="tab === 'room'" :publication-id="publicationId" />
    <template v-else>
      <p>
        在大屏浏览器打开专用链接即可全屏显示。链接仅适用于本场测评，90
        分钟后失效，老师可以随时停止。
      </p>
      <p>投屏包含已开放的学生姓名和成绩，请仅在本班机房使用。成绩的开放时间沿用本场测评设置。</p>
      <p v-if="expiresAt && !link" role="status">
        当前链接有效至 {{ formatTime.format(new Date(expiresAt)) }}。重新生成将替换现有链接。
      </p>
      <template v-if="link">
        <input
          ref="urlInput"
          class="display-grant-url"
          :value="link"
          aria-label="成绩大屏专用链接"
          readonly
        />
        <p v-if="expiresAt">有效至 {{ formatTime.format(new Date(expiresAt)) }}</p>
        <el-button @click="copyLink">{{ copied ? '已复制' : '复制链接' }}</el-button>
        <a class="display-grant-open" :href="link" target="_blank" rel="noopener noreferrer"
          >打开大屏</a
        >
      </template>
    </template>
    <template v-if="tab === 'link'" #footer>
      <el-button v-if="expiresAt" :disabled="busy" @click="stop">停止投屏</el-button>
      <el-button type="primary" :loading="busy" @click="generate">
        {{ expiresAt ? '重新生成链接' : '生成投屏链接' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.display-grant-url {
  width: 100%;
  padding: 9px 12px;
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
}
.display-grant-open {
  margin-inline-start: 14px;
  color: var(--el-color-primary);
}
</style>
