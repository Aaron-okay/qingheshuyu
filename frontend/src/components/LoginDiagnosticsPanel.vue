<script setup lang="ts">
import { computed, ref } from 'vue';
import { request, runAction } from '../api';

type Receipt =
  | { found: false }
  | {
      found: true;
      entrance: 'teacher' | 'student' | 'unified';
      status: number;
      receivedAt: string;
    };
const entranceLabel = { teacher: '旧教师入口', student: '旧学生入口', unified: '统一登录' };
const code = ref('');
const busy = ref(false);
const result = ref<Receipt>();
const valid = computed(() => /^L-[0-9A-F]{16}$/i.test(code.value.trim()));
const explanation = computed(() => {
  if (!result.value?.found) return '';
  const status = result.value.status;
  if (status === 200) return '登录验证已通过；如果仍进不去，请检查会话或工作台加载。';
  if (status === 401) return '登录请求已到达，账号或口令未通过验证。';
  if (status === 403) return '请求未通过页面或会话校验，请刷新后重试。';
  if (status === 429) return '触发登录频率限制，请稍后重试。';
  if (status >= 500) return '请求已到达，但服务器处理出错。';
  return '请求已到达，但未完成登录。';
});
async function lookup() {
  if (!valid.value || busy.value) return;
  busy.value = true;
  result.value = undefined;
  try {
    await runAction(async () => {
      result.value = await request(`/auth/login-diagnostics/${code.value.trim().toUpperCase()}`);
    });
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <section class="panel below-panel" aria-labelledby="login-diagnostics-heading">
    <div class="panel-heading"><h2 id="login-diagnostics-heading">登录排查</h2></div>
    <p class="muted">
      查询近一小时的请求。记录只含入口、时间和结果，不含账号或口令；服务重启后清空。
    </p>
    <form class="diagnostics-form" @submit.prevent="lookup">
      <el-input
        v-model="code"
        maxlength="24"
        placeholder="粘贴排查编号（L- 开头）"
        aria-label="登录排查编号"
        :disabled="busy"
        @input="result = undefined"
      />
      <el-button native-type="submit" type="primary" :disabled="!valid" :loading="busy"
        >查询编号</el-button
      >
    </form>
    <div v-if="result" class="diagnostics-result" role="status">
      <template v-if="result.found">
        <strong>{{ entranceLabel[result.entrance] }} · HTTP {{ result.status }}</strong>
        <p>
          {{
            new Date(result.receivedAt).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' })
          }}（北京时间）
        </p>
        <p>{{ explanation }}</p>
      </template>
      <p v-else>没有找到记录。请求可能未到达，也可能已过期；请让使用者重新提交并提供新的编号。</p>
    </div>
  </section>
</template>

<style scoped>
.diagnostics-form {
  display: flex;
  gap: 12px;
  max-width: 480px;
  margin: 14px 0;
}
.diagnostics-result {
  padding: 12px 16px;
  border-radius: 10px;
  background: var(--surface-subtle);
  line-height: 1.65;
}
.diagnostics-result p {
  margin: 0;
}
</style>
