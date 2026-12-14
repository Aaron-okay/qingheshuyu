<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { appState, clearWorkspaceAccount, loadCatalogs } from './store';
import {
  request,
  refreshCsrf,
  runAction,
  ApiError,
  PasswordChangeRequiredError,
  hasActiveSession,
  SESSION_EXPIRED_EVENT,
} from './api';
import { feedback } from './uiFeedback';
import { loadTheme } from './themes';
import type { CurrentUser } from './types';
import LoginPanel from './components/LoginPanel.vue';
import PasswordChangeDialog from './components/PasswordChangeDialog.vue';
import GlassTeacherNav from './components/GlassTeacherNav.vue';
import { vSwitchMotion } from './switchMotion';
import { teacherMenu, type TeacherMenuItem } from './navigation';
import { provideAssessmentGuide } from './assessment/useAssessmentGuide';
provideAssessmentGuide();
const route = useRoute(),
  router = useRouter(),
  ready = ref(false),
  bootError = ref('');
const teacherArea = computed(
  () =>
    !route.path.startsWith('/projection/') &&
    route.path !== '/student' &&
    !route.path.startsWith('/student/'),
);
let bootstrapVersion = 0;
const passwordDialog = ref(false);
const returningToLogin = ref(false);
const sidebarPreferenceKey = 'lab-teacher-sidebar-collapsed';
function readSidebarPreference() {
  try {
    return localStorage.getItem(sidebarPreferenceKey) === 'true';
  } catch {
    return false;
  }
}
const sidebarCollapsed = ref(readSidebarPreference());
watch(sidebarCollapsed, (collapsed) => {
  try {
    localStorage.setItem(sidebarPreferenceKey, String(collapsed));
  } catch {
    // The sidebar still works for this session when browser storage is unavailable.
  }
});
function canSeeItem(item: TeacherMenuItem) {
  if (item.permission === 'admin') return appState.user?.role === 'admin';
  if (item.permission === 'support') return appState.user?.canManageSupport === true;
  return true;
}
const menuGroups = computed(() =>
  teacherMenu.map((group) => ({ ...group, items: group.items.filter(canSeeItem) })),
);
const workspacePageKey = computed(
  () => `${route.path === '/assessment' ? route.path : route.fullPath}:${appState.termId}`,
);
async function bootstrap() {
  const version = ++bootstrapVersion;
  const current = () => teacherArea.value && version === bootstrapVersion;
  ready.value = false;
  bootError.value = '';
  try {
    await refreshCsrf();
    if (!current()) return;
    const account = await request<CurrentUser>('/auth/me');
    if (!current()) return;
    if (account.role === 'student') {
      appState.user = null;
      await router.replace('/student');
      return;
    }
    appState.user = account;
    if (account.mustChangePassword) {
      if (route.path !== '/') await router.replace('/');
      return;
    }
    await Promise.all([loadCatalogs(), loadTheme()]);
    if (
      current() &&
      account.role === 'admin' &&
      !appState.catalogs.terms.length &&
      route.path === '/'
    )
      await router.replace('/setup');
  } catch (error) {
    if (!current()) return;
    if (error instanceof PasswordChangeRequiredError && appState.user?.role === 'teacher') {
      appState.user = { ...appState.user, mustChangePassword: true };
      if (route.path !== '/') await router.replace('/');
    } else if (error instanceof ApiError && error.status === 401) appState.user = null;
    else bootError.value = error instanceof Error ? error.message : '服务尚未启动';
  } finally {
    if (current()) ready.value = true;
  }
}
async function logout() {
  await runAction(async () => {
    await request('/auth/logout', 'POST');
    clearWorkspaceAccount();
    await refreshCsrf();
    await router.push('/');
  }, '已退出登录');
}
async function returnToLogin() {
  if (returningToLogin.value || route.path.startsWith('/projection/')) return;
  const cameFromTeacherWorkspace = teacherArea.value;
  returningToLogin.value = true;
  bootstrapVersion++;
  passwordDialog.value = false;
  bootError.value = '';
  clearWorkspaceAccount();
  feedback.warning('登录已失效，请重新登录');
  try {
    // Remove the private page first so its unsaved-change dialog cannot block logout.
    await nextTick();
    await router.replace('/');
  } finally {
    if (cameFromTeacherWorkspace) ready.value = true;
    returningToLogin.value = false;
  }
}
let checkingSession = false;
function checkSessionOnReturn() {
  if (
    !hasActiveSession() ||
    checkingSession ||
    document.visibilityState !== 'visible' ||
    route.path.startsWith('/projection/')
  )
    return;
  checkingSession = true;
  void request('/auth/me')
    .catch(() => {
      /* Only an authentication failure triggers the shared login handler. */
    })
    .finally(() => {
      checkingSession = false;
    });
}
onMounted(() => {
  window.addEventListener(SESSION_EXPIRED_EVENT, returnToLogin);
  window.addEventListener('focus', checkSessionOnReturn);
  document.addEventListener('visibilitychange', checkSessionOnReturn);
});
onUnmounted(() => {
  window.removeEventListener(SESSION_EXPIRED_EVENT, returnToLogin);
  window.removeEventListener('focus', checkSessionOnReturn);
  document.removeEventListener('visibilitychange', checkSessionOnReturn);
});
function handleAccountMenu(command: 'password' | 'logout') {
  if (command === 'password') passwordDialog.value = true;
  else void logout();
}
watch(
  teacherArea,
  (active) => {
    if (active) void bootstrap();
    else bootstrapVersion++;
  },
  { immediate: true },
);
watch(
  () => appState.termId,
  (value) => localStorage.setItem('lab-term-id', value),
);
</script>
<template>
  <div v-if="returningToLogin" class="loading-page" role="status">正在返回登录页…</div>
  <router-view
    v-else-if="!teacherArea"
    :key="route.path === '/student' ? route.path : route.fullPath"
  />
  <div v-else-if="!ready" class="loading-page">正在连接教师工作台…</div>
  <div v-else-if="bootError" class="loading-page">
    <h2>暂时无法连接后端服务</h2>
    <p>{{ bootError }}</p>
    <el-button @click="bootstrap">重新连接</el-button>
  </div>
  <LoginPanel v-else-if="!appState.user" />
  <main v-else-if="appState.user.mustChangePassword" class="loading-page">
    <PasswordChangeDialog :model-value="true" forced @cancel-session="logout" />
  </main>
  <router-view v-else-if="route.path === '/answer-preview'" :key="route.fullPath" />
  <div
    v-else
    class="app-shell liquid-glass-shell"
    :class="{ 'glass-shell-collapsed': sidebarCollapsed }"
  >
    <GlassTeacherNav
      v-model:collapsed="sidebarCollapsed"
      :menu-groups="menuGroups"
      :user="appState.user"
      @account-command="handleAccountMenu"
    />
    <div class="workspace" :class="{ 'glass-subpage': route.path !== '/' }">
      <main v-switch-motion="route.path"><router-view :key="workspacePageKey" /></main>
    </div>
    <PasswordChangeDialog v-model="passwordDialog" />
  </div>
</template>
