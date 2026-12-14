<script setup lang="ts">
import { reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { ApiError, request } from '../api';
import { appState } from '../store';

const visible = defineModel<boolean>({ required: true });
defineProps<{ forced?: boolean }>();
const emit = defineEmits<{ 'cancel-session': [] }>();
const passwordForm = reactive({ currentPassword: '', newPassword: '', confirmPassword: '' });
const busy = ref(false);
const formError = ref('');

watch(visible, (isOpen) => {
  if (isOpen) return;
  Object.assign(passwordForm, { currentPassword: '', newPassword: '', confirmPassword: '' });
  formError.value = '';
});

async function changePassword() {
  if (busy.value) return;
  const { currentPassword, newPassword, confirmPassword } = passwordForm;
  if (!currentPassword.trim()) {
    formError.value = '请输入原密码。';
    return;
  }
  if (newPassword.length < 10 || !newPassword.trim()) {
    formError.value = '新密码至少需要 10 个字符，不能全为空格。';
    return;
  }
  if (new TextEncoder().encode(newPassword).length > 72) {
    formError.value = '新密码不能超过 72 字节，含中文或表情时请适当缩短。';
    return;
  }
  if (currentPassword === newPassword) {
    formError.value = '新密码不能与原密码相同。';
    return;
  }
  if (newPassword !== confirmPassword) {
    formError.value = '两次输入的新密码不一致。';
    return;
  }

  busy.value = true;
  formError.value = '';
  try {
    const result = await request<{ message: string }>('/auth/password', 'POST', {
      currentPassword,
      newPassword,
    });
    visible.value = false;
    appState.user = null;
    ElMessage.success(result.message);
  } catch (error) {
    if (error instanceof ApiError && (error.status === 401 || error.status === 409)) {
      visible.value = false;
      appState.user = null;
      ElMessage.warning(error.message);
    } else {
      formError.value = error instanceof Error ? error.message : '密码未修改，请稍后重试。';
    }
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="forced ? '设置你的新密码' : '修改登录密码'"
    width="440px"
    destroy-on-close
    :close-on-click-modal="false"
    :close-on-press-escape="!forced && !busy"
    :show-close="!forced && !busy"
  >
    <p class="password-help">
      {{
        forced
          ? '你使用的是临时密码。请设置新密码，再重新登录进入工作台。'
          : '修改后，当前账号在其他设备上的登录也会失效。'
      }}
    </p>
    <el-form label-position="top" :disabled="busy" @submit.prevent="changePassword">
      <el-form-item :label="forced ? '临时密码' : '原密码'">
        <el-input
          v-model="passwordForm.currentPassword"
          type="password"
          autocomplete="current-password"
          name="current-password"
          show-password
          @input="formError = ''"
        />
      </el-form-item>
      <el-form-item label="新密码">
        <el-input
          v-model="passwordForm.newPassword"
          type="password"
          autocomplete="new-password"
          name="new-password"
          placeholder="至少 10 个字符"
          show-password
          @input="formError = ''"
        />
      </el-form-item>
      <el-form-item label="确认新密码">
        <el-input
          v-model="passwordForm.confirmPassword"
          type="password"
          autocomplete="new-password"
          name="confirm-password"
          show-password
          @input="formError = ''"
        />
      </el-form-item>
      <p v-if="formError" class="password-error" role="alert">{{ formError }}</p>
      <div class="password-actions">
        <el-button v-if="forced" :disabled="busy" @click="emit('cancel-session')"
          >退出登录</el-button
        >
        <el-button v-else :disabled="busy" @click="visible = false">取消</el-button>
        <el-button type="primary" native-type="submit" :loading="busy">保存并重新登录</el-button>
      </div>
    </el-form>
  </el-dialog>
</template>

<style scoped>
.password-help {
  margin: 0 0 18px;
  color: var(--el-text-color-secondary);
}
.password-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 20px;
}
.password-error {
  margin: 0;
  color: var(--el-color-danger);
}
</style>
