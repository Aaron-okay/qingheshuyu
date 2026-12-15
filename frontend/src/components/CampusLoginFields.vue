<script setup lang="ts">
import { ref } from 'vue';
import { ArrowRight, Eye, EyeOff, UserRound, LockKeyhole } from 'lucide-vue-next';
import { feedback } from '../uiFeedback';

const props = defineProps<{
  busy: boolean;
  error: string;
  traceCode?: string;
}>();
const emit = defineEmits<{ submit: []; edit: [] }>();
const identifier = defineModel<string>('identifier', { required: true });
const secret = defineModel<string>('secret', { required: true });
const showSecret = ref(false);
const traceInput = ref<HTMLInputElement>();

async function copyTrace() {
  if (!props.traceCode || !traceInput.value) return;
  const input = traceInput.value;
  if (navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(props.traceCode);
      feedback.success('排查编号已复制');
      return;
    } catch {
      /* The HTTP deployment needs a selection-based fallback. */
    }
  }
  input.focus();
  input.select();
  if (document.execCommand('copy')) feedback.success('排查编号已复制');
  else feedback.info('已选中排查编号，请按 Ctrl + C 复制。');
}
</script>

<template>
  <form
    class="campus-login-form"
    aria-labelledby="campus-login-title"
    :aria-busy="busy"
    @submit.prevent="emit('submit')"
  >
    <div class="campus-login-field">
      <label for="login-username">账号或答题编号</label>
      <div class="campus-login-control">
        <UserRound class="field-mark" aria-hidden="true" /><input
          id="login-username"
          v-model="identifier"
          name="username"
          autocomplete="username"
          maxlength="80"
          placeholder="输入账号或答题编号"
          :disabled="busy"
          required
          spellcheck="false"
          autocapitalize="none"
          @input="emit('edit')"
        />
      </div>
    </div>
    <div class="campus-login-field">
      <label for="login-password">密码或个人口令</label>
      <div class="campus-login-control">
        <LockKeyhole class="field-mark" aria-hidden="true" /><input
          id="login-password"
          v-model="secret"
          name="password"
          :type="showSecret ? 'text' : 'password'"
          autocomplete="current-password"
          maxlength="128"
          placeholder="输入密码或个人口令"
          :disabled="busy"
          :aria-describedby="error ? 'campus-login-error' : undefined"
          required
          @input="emit('edit')"
        />
        <button
          type="button"
          class="campus-login-eye"
          :disabled="busy"
          aria-label="显示密码或个人口令"
          :aria-pressed="showSecret"
          @click="showSecret = !showSecret"
        >
          <component :is="showSecret ? EyeOff : Eye" :size="21" aria-hidden="true" />
        </button>
      </div>
    </div>
    <button
      type="submit"
      class="campus-login-submit"
      :disabled="busy || !identifier.trim() || !secret"
    >
      {{ busy ? '正在登录…' : '登录' }}
      <ArrowRight v-if="!busy" :size="19" aria-hidden="true" />
    </button>
    <div class="campus-login-feedback" aria-live="polite">
      <p v-if="error" id="campus-login-error" class="campus-login-error">{{ error }}</p>
      <div v-if="error && traceCode" class="campus-login-trace">
        <input ref="traceInput" :value="traceCode" readonly aria-label="登录排查编号" />
        <button type="button" @click="copyTrace">复制排查编号</button>
      </div>
      <p v-else-if="!error" class="campus-login-help">
        忘记口令请联系老师。<br />忘记工作账号密码请联系管理员。
      </p>
    </div>
  </form>
</template>
