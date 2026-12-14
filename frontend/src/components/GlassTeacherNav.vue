<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue';
import {
  Armchair,
  BookOpen,
  CalendarDays,
  ChevronDown,
  ClipboardList,
  House,
  PanelLeftClose,
  PanelLeftOpen,
  Settings,
  UsersRound,
} from 'lucide-vue-next';
import { useRoute, useRouter } from 'vue-router';
import { APP_BRAND_ICON, APP_BRAND_NAME, APP_BRAND_WORDMARK } from '../brand';
import { assessmentTab, menuHref, type TeacherMenuItem } from '../navigation';
import { appState, selectedTerm } from '../store';
import type { CurrentUser } from '../types';
import ThemeSwitcher from './ThemeSwitcher.vue';
import WorkFinder from './WorkFinder.vue';
import GlassDockIcon from './GlassDockIcon.vue';
import LiquidNavSelection from './LiquidNavSelection.vue';

const props = defineProps<{
  menuGroups: { label: string; items: TeacherMenuItem[] }[];
  user: CurrentUser;
}>();
const emit = defineEmits<{ accountCommand: [command: 'password' | 'logout'] }>();
const collapsed = defineModel<boolean>('collapsed', { required: true });
const route = useRoute();
const router = useRouter();
const groupedEntries = [
  { id: 'classes', label: '班级与机房', groupLabel: '班级与机房', icon: UsersRound },
  { id: 'records', label: '课堂管理', groupLabel: '课堂管理', icon: ClipboardList },
  { id: 'assessment', label: '题库与测评', groupLabel: '题库与测评', icon: BookOpen },
  { id: 'settings', label: '教学设置', groupLabel: '系统设置', icon: Settings },
] as const;
type GroupId = (typeof groupedEntries)[number]['id'];
const expandedGroups = ref<Record<GroupId, boolean>>({
  classes: false,
  records: false,
  assessment: false,
  settings: false,
});
const highlightedGroupId = ref<GroupId | null>(null);
const animateMarker = ref(false);
const termSelect = ref<{ focus: () => void } | null>(null);
const activeGroup = computed(() => groupedEntries.find((entry) => groupActive(entry.groupLabel)));
const routeKey = computed(() => {
  if (homeActive()) return 'home';
  if (route.path === '/timetable') return 'timetable';
  if (route.path === '/seating') return 'seating';
  return activeGroup.value?.id ?? null;
});
const markerSelection = computed(() => highlightedGroupId.value ?? routeKey.value);
let pendingMenuLink: { path: string; pointer: boolean; revision: number } | undefined;
let interactionRevision = 0;

function groupItems(groupLabel: string) {
  return (props.menuGroups.find((group) => group.label === groupLabel)?.items ?? []).filter(
    (item) => !['/timetable', '/seating'].includes(item.path),
  );
}

function isActive(item: TeacherMenuItem) {
  if (route.path !== item.path) return false;
  return !item.tab || assessmentTab(route.query.tab) === item.tab;
}

function groupActive(groupLabel: string) {
  return groupItems(groupLabel).some(isActive);
}

function homeActive() {
  return route.path === '/' || route.path.startsWith('/classroom/');
}

function groupOpen(groupId: GroupId) {
  return !collapsed.value && expandedGroups.value[groupId];
}

function followMenuLink(event: MouseEvent, to: string) {
  if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey)
    return;
  const path = router.resolve(to).fullPath;
  const revision = ++interactionRevision;
  const pointer = event.detail > 0;
  if (path === route.fullPath) {
    animateMarker.value = pointer;
    highlightedGroupId.value = null;
    pendingMenuLink = undefined;
  } else {
    // Leave the current marker in place until the destination has actually loaded.
    pendingMenuLink = { path, pointer, revision };
  }
}

function closeGroup(groupId: GroupId) {
  expandedGroups.value[groupId] = false;
  if (highlightedGroupId.value === groupId) highlightedGroupId.value = null;
}

function toggleGroup(event: MouseEvent, groupId: GroupId) {
  interactionRevision++;
  animateMarker.value = event.detail > 0;
  if (groupOpen(groupId) && markerSelection.value === groupId) {
    closeGroup(groupId);
    return;
  }
  collapsed.value = false;
  expandedGroups.value[groupId] = true;
  highlightedGroupId.value = groupId;
}

function closeByKeyboard(event: KeyboardEvent, groupId: GroupId) {
  if (!groupOpen(groupId)) return;
  event.stopPropagation();
  interactionRevision++;
  animateMarker.value = false;
  closeGroup(groupId);
  const group = event.currentTarget as HTMLElement;
  group.querySelector<HTMLButtonElement>('.glass-group-toggle')?.focus();
}

async function expandForTerm() {
  collapsed.value = false;
  await nextTick();
  termSelect.value?.focus();
}

watch(
  () => route.path,
  () => {
    if (activeGroup.value) expandedGroups.value[activeGroup.value.id] = true;
  },
  { immediate: true },
);
watch(
  () => route.fullPath,
  (path) => {
    const request = pendingMenuLink?.path === path ? pendingMenuLink : undefined;
    pendingMenuLink = undefined;
    if (request && request.revision !== interactionRevision) return;
    animateMarker.value = request?.pointer ?? false;
    highlightedGroupId.value = null;
  },
);
watch(collapsed, (isCollapsed) => {
  if (isCollapsed) {
    interactionRevision++;
    animateMarker.value = false;
    highlightedGroupId.value = null;
  }
});
</script>

<template>
  <aside
    class="glass-rail"
    :aria-label="`${APP_BRAND_NAME}工具栏`"
    :class="{ 'is-collapsed': collapsed }"
  >
    <div class="glass-rail-header">
      <router-link
        to="/"
        class="glass-brand"
        :aria-label="`${APP_BRAND_NAME}首页`"
        :title="collapsed ? `${APP_BRAND_NAME}首页` : undefined"
        @click="followMenuLink($event, '/')"
      >
        <img :src="APP_BRAND_ICON" alt="" width="44" height="44" class="glass-brand-mark" />
        <img
          :src="APP_BRAND_WORDMARK"
          alt=""
          width="262"
          height="60"
          class="glass-rail-label glass-brand-name"
        />
      </router-link>
      <button
        type="button"
        class="glass-rail-toggle"
        :aria-label="collapsed ? '展开主菜单' : '收起主菜单'"
        :title="collapsed ? '展开主菜单' : '收起主菜单'"
        :aria-expanded="!collapsed"
        aria-controls="glass-teacher-navigation"
        @click="collapsed = !collapsed"
      >
        <PanelLeftOpen v-if="collapsed" :size="20" aria-hidden="true" />
        <PanelLeftClose v-else :size="20" aria-hidden="true" />
      </button>
    </div>
    <WorkFinder :groups="menuGroups" :account="user.id" :collapsed="collapsed" />
    <nav id="glass-teacher-navigation" class="glass-nav" aria-label="主要导航">
      <router-link
        to="/"
        class="glass-nav-item"
        data-glass-nav-key="home"
        aria-label="今日课堂"
        :title="collapsed ? '今日课堂' : undefined"
        :class="{ 'glass-selected': markerSelection === 'home' }"
        :aria-current="route.path === '/' ? 'page' : undefined"
        @click="followMenuLink($event, '/')"
      >
        <GlassDockIcon :icon="House" />
        <span class="glass-rail-label">今日课堂</span>
      </router-link>
      <router-link
        to="/timetable"
        class="glass-nav-item"
        data-glass-nav-key="timetable"
        :aria-label="user.role === 'admin' ? '全校课表' : '我的课表'"
        :title="collapsed ? (user.role === 'admin' ? '全校课表' : '我的课表') : undefined"
        :class="{ 'glass-selected': markerSelection === 'timetable' }"
        :aria-current="route.path === '/timetable' ? 'page' : undefined"
        @click="followMenuLink($event, '/timetable')"
      >
        <GlassDockIcon :icon="CalendarDays" /><span class="glass-rail-label">{{
          user.role === 'admin' ? '全校课表' : '我的课表'
        }}</span>
      </router-link>
      <template v-for="(entry, index) in groupedEntries" :key="entry.id">
        <div class="glass-nav-group" @keydown.esc="closeByKeyboard($event, entry.id)">
          <button
            type="button"
            class="glass-nav-item glass-group-toggle"
            :data-glass-nav-key="entry.id"
            :class="{ 'glass-selected': markerSelection === entry.id }"
            :aria-label="entry.label"
            :title="collapsed ? entry.label : undefined"
            :aria-expanded="groupOpen(entry.id)"
            :aria-controls="'glass-submenu-' + entry.id"
            @click="toggleGroup($event, entry.id)"
          >
            <GlassDockIcon :icon="entry.icon" />
            <span class="glass-rail-label">{{ entry.label }}</span>
            <ChevronDown class="glass-nav-chevron" aria-hidden="true" />
          </button>
          <Transition name="glass-tree">
            <div
              v-show="groupOpen(entry.id)"
              :id="'glass-submenu-' + entry.id"
              class="glass-subnav"
              :inert="!groupOpen(entry.id)"
            >
              <div class="glass-subnav-inner">
                <ul class="glass-subnav-list">
                  <li v-for="item in groupItems(entry.groupLabel)" :key="menuHref(item)">
                    <router-link
                      :to="menuHref(item)"
                      class="glass-subnav-link"
                      :class="{ 'glass-menu-current': isActive(item) }"
                      :aria-current="isActive(item) ? 'page' : undefined"
                      @click="followMenuLink($event, menuHref(item))"
                    >
                      <component :is="item.icon" :size="16" aria-hidden="true" />
                      <span>{{ item.label }}</span>
                    </router-link>
                  </li>
                </ul>
              </div>
            </div>
          </Transition>
        </div>
        <router-link
          v-if="index === 0"
          to="/seating"
          class="glass-nav-item"
          data-glass-nav-key="seating"
          aria-label="座位编排"
          :title="collapsed ? '座位编排' : undefined"
          :class="{ 'glass-selected': markerSelection === 'seating' }"
          :aria-current="route.path === '/seating' ? 'page' : undefined"
          @click="followMenuLink($event, '/seating')"
        >
          <GlassDockIcon :icon="Armchair" />
          <span class="glass-rail-label">座位编排</span>
        </router-link>
      </template>
      <LiquidNavSelection
        :selection="markerSelection"
        :animate-selection="animateMarker"
        :compact="collapsed"
      />
    </nav>
    <div class="glass-rail-footer">
      <ThemeSwitcher />
      <el-select
        v-show="!collapsed"
        ref="termSelect"
        v-model="appState.termId"
        placeholder="请选择学期"
        aria-label="当前学期"
      >
        <el-option
          v-for="term in appState.catalogs.terms"
          :key="term.id"
          :value="term.id"
          :label="term.name"
        />
      </el-select>
      <button
        v-if="collapsed"
        type="button"
        class="glass-rail-toggle glass-term-button"
        aria-label="展开主菜单并选择学期"
        :title="selectedTerm?.name || '选择学期'"
        @click="expandForTerm"
      >
        <CalendarDays :size="19" aria-hidden="true" />
      </button>
      <div class="glass-account-tools">
        <span class="glass-account-label glass-rail-label">
          <strong>{{ user.displayName }}</strong>
          <small>{{ user.role === 'admin' ? '管理员' : '教师' }}</small>
        </span>
        <el-dropdown trigger="click" placement="top" @command="emit('accountCommand', $event)">
          <button
            type="button"
            class="glass-account"
            aria-label="账号菜单"
            :title="user.displayName"
          >
            <span>{{ user.displayName[0] }}</span>
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="password">修改密码</el-dropdown-item>
              <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>
  </aside>
</template>
