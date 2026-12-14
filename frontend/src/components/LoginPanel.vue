<script setup lang="ts">
import { ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { request, refreshCsrf, SessionExpiredError, PasswordChangeRequiredError } from '../api';
import { appState, loadCatalogs } from '../store';
import { loadTheme } from '../themes';
import type { CurrentUser } from '../types';
import CampusLoginFields from './CampusLoginFields.vue';
import CampusLoginFrame from './CampusLoginFrame.vue';
import { feedback } from '../uiFeedback';
import { loginIssue, loginTraceCode } from '../loginDiagnostics';

const username = ref('');
const password = ref('');
const busy = ref(false);
const loginError = ref('');
const loginTrace = ref('');
const router = useRouter();
const route = useRoute();
const emit = defineEmits<{ 'student-signed-in': [account: CurrentUser] }>();

async function login() {
  if (busy.value || !username.value.trim() || !password.value) return;
  busy.value = true;
  loginError.value = '';
  const trace = loginTraceCode();
  loginTrace.value = trace;
  let authenticatedUser: CurrentUser | undefined;
  try {
    await refreshCsrf();
    authenticatedUser = await request<CurrentUser>(
      '/auth/session',
      'POST',
      {
        username: username.value.trim(),
        password: password.value,
      },
      { loginTrace: trace },
    );
    password.value = '';
    await refreshCsrf();
    if (authenticatedUser.role === 'student') {
      if (route.path === '/student') emit('student-signed-in', authenticatedUser);
      else await router.replace('/student');
      feedback.success('登录成功，已进入学生工作台', 'login');
      return;
    }
    if (route.path === '/student') {
      await router.replace('/');
      if (!authenticatedUser.mustChangePassword)
        feedback.success('登录成功，已进入教师工作台', 'login');
      return;
    }
    if (authenticatedUser.mustChangePassword) {
      appState.user = authenticatedUser;
      await router.replace('/');
      return;
    }
    await Promise.all([loadCatalogs(), loadTheme()]);
    appState.user = authenticatedUser;
    if (authenticatedUser.role === 'admin' && !appState.catalogs.terms.length)
      await router.replace('/setup');
    feedback.success('登录成功，已进入教师工作台', 'login');
  } catch (error) {
    if (error instanceof SessionExpiredError) return;
    if (error instanceof PasswordChangeRequiredError && authenticatedUser?.role === 'teacher') {
      appState.user = { ...authenticatedUser, mustChangePassword: true };
      await router.replace('/');
      return;
    }
    loginError.value = authenticatedUser
      ? '已登录，但工作台暂时无法加载。请刷新页面重试。'
      : loginIssue(error);
    feedback.error(loginError.value, 'login');
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <CampusLoginFrame>
    <CampusLoginFields
      v-model:identifier="username"
      v-model:secret="password"
      :busy="busy"
      :error="loginError"
      :trace-code="loginTrace"
      @edit="loginError = ''"
      @submit="login"
    />
  </CampusLoginFrame>
</template>
