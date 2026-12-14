<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ElMessageBox } from 'element-plus';
import { KeyRound, Plus } from 'lucide-vue-next';
import { request, runAction } from '../api';
import { appState } from '../store';
import type { Account } from '../types';
import PageHeading from '../components/PageHeading.vue';
import TeacherAccountFormDialog from '../components/TeacherAccountFormDialog.vue';
import { feedback } from '../uiFeedback';

const isAdministrator = computed(() => appState.user?.role === 'admin');
const teachers = ref<Account[]>([]);
const search = ref('');
const accountStatus = ref('all');
const loading = ref(false);
const loadError = ref(false);
const resetBusy = ref<string>();
const editorOpen = ref(false);
const editingAccount = ref<Account>();
const temporary = ref<{ name: string; username: string; password: string }>();
const temporaryOpen = ref(false);
const temporaryInput = ref<HTMLInputElement>();
const classNames = computed(
  () => new Map(appState.catalogs.classes.map((item) => [item.id, item.name])),
);
const subjectNames = computed(
  () => new Map(appState.catalogs.courses.map((item) => [item.id, item.name])),
);
const filteredTeachers = computed(() => {
  const keyword = search.value.trim().toLowerCase();
  return teachers.value.filter(
    (teacher) =>
      (accountStatus.value === 'all' || teacher.status === accountStatus.value) &&
      (!keyword ||
        [
          teacher.username,
          teacher.display_name,
          ...teacher.classIds.map((id) => classNames.value.get(id) ?? ''),
          ...(teacher.courseIds ?? []).map((id) => subjectNames.value.get(id) ?? ''),
        ].some((text) => text.toLowerCase().includes(keyword))),
  );
});

async function load() {
  if (!isAdministrator.value) return;
  loading.value = true;
  try {
    loadError.value = !(await runAction(async () => {
      teachers.value = (await request<Account[]>('/accounts')).filter(
        (account) => account.role === 'teacher',
      );
    }));
  } finally {
    loading.value = false;
  }
}
onMounted(load);

function openEditor(teacher?: Account) {
  editingAccount.value = teacher;
  editorOpen.value = true;
}

async function resetPassword(teacher: Account) {
  if (resetBusy.value) return;
  resetBusy.value = teacher.id;
  try {
    try {
      await ElMessageBox.confirm(
        `重置「${teacher.display_name}」的密码？旧密码和已有登录会立即失效。新临时密码只显示一次。`,
        '重置教师密码',
        { confirmButtonText: '重置并生成临时密码', cancelButtonText: '取消', type: 'warning' },
      );
    } catch {
      return;
    }
    if (
      await runAction(async () => {
        const result = await request<{ temporaryPassword: string }>(
          `/accounts/${teacher.id}/reset-password`,
          'POST',
        );
        temporary.value = {
          name: teacher.display_name,
          username: teacher.username,
          password: result.temporaryPassword,
        };
        temporaryOpen.value = true;
      }, '已生成临时密码')
    )
      await load();
  } finally {
    resetBusy.value = undefined;
  }
}

async function copyTemporary() {
  if (!temporary.value || !temporaryInput.value) return;
  if (navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(temporary.value.password);
      feedback.success('已复制临时密码');
      return;
    } catch {
      // The HTTP deployment can still select the value for manual copying.
    }
  }
  temporaryInput.value.focus();
  temporaryInput.value.select();
  if (document.execCommand('copy')) feedback.success('已复制临时密码');
  else feedback.info('已选中临时密码，请按 Ctrl + C 复制');
}
</script>

<template>
  <PageHeading title="教师管理" subtitle="开通教师账号，并在同一处设置负责班级和任教学科。">
    <el-button v-if="isAdministrator" @click="$router.push('/subjects')">管理学科</el-button>
    <el-button v-if="isAdministrator" type="primary" @click="openEditor()"
      ><Plus :size="16" />添加教师</el-button
    >
  </PageHeading>
  <section v-if="isAdministrator" class="panel teacher-accounts">
    <div class="teacher-account-toolbar">
      <div>
        <h2>教师账号</h2>
        <p class="muted">共 {{ teachers.length }} 位教师</p>
      </div>
      <div class="teacher-account-filters">
        <el-input
          v-model="search"
          clearable
          placeholder="搜索姓名、账号、班级或学科"
          aria-label="搜索教师"
        />
        <el-select v-model="accountStatus" aria-label="教师账号状态">
          <el-option label="全部状态" value="all" />
          <el-option label="启用" value="active" />
          <el-option label="停用" value="disabled" />
        </el-select>
      </div>
    </div>
    <div v-if="loadError" class="teacher-account-notice" role="alert">
      暂时无法读取教师名单。 <el-button link @click="load">重新加载</el-button>
    </div>
    <el-table
      v-else
      v-loading="loading"
      :data="filteredTeachers"
      :empty-text="search || accountStatus !== 'all' ? '没有符合条件的教师' : '还没有教师账号'"
    >
      <el-table-column prop="display_name" label="姓名" min-width="110" />
      <el-table-column prop="username" label="登录账号" min-width="125" />
      <el-table-column label="负责班级" min-width="200">
        <template #default="{ row }">{{
          row.classIds.map((id: string) => classNames.get(id) || '未显示的班级').join('、') ||
          '未分配'
        }}</template>
      </el-table-column>
      <el-table-column label="任教学科" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          {{
            (row.courseIds ?? [])
              .map((id: string) => subjectNames.get(id))
              .filter(Boolean)
              .join('、') || '未分配'
          }}
        </template>
      </el-table-column>
      <el-table-column label="账号状态" min-width="130">
        <template #default="{ row }">
          <el-tag
            :type="
              row.status === 'active' ? (row.must_change_password ? 'warning' : 'success') : 'info'
            "
            effect="plain"
          >
            {{
              row.status !== 'active'
                ? '已停用'
                : row.must_change_password
                  ? '待修改密码'
                  : '已启用'
            }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="190">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEditor(row)">编辑</el-button>
          <el-button
            link
            type="warning"
            :disabled="row.status !== 'active' || !!resetBusy"
            @click="resetPassword(row)"
            >重置密码</el-button
          >
        </template>
      </el-table-column>
    </el-table>
  </section>
  <section v-else class="panel teacher-account-notice">
    仅管理员可以管理教师账号。<router-link to="/">返回今日课堂</router-link>
  </section>
  <TeacherAccountFormDialog
    v-if="isAdministrator"
    v-model="editorOpen"
    :editing-account="editingAccount"
    @saved="load"
  />
  <el-dialog
    v-if="isAdministrator"
    v-model="temporaryOpen"
    title="临时密码已生成"
    width="460"
    :close-on-click-modal="false"
    @closed="temporary = undefined"
  >
    <template v-if="temporary">
      <p>
        <strong>{{ temporary.name }}</strong> · {{ temporary.username }}
      </p>
      <p class="muted">请单独交给这位教师。关闭后不能再次查看，教师下次登录需修改密码。</p>
      <input
        ref="temporaryInput"
        class="teacher-temporary-password"
        :value="temporary.password"
        readonly
        aria-label="临时密码"
        autocomplete="off"
      />
    </template>
    <template #footer>
      <el-button @click="temporaryOpen = false">关闭</el-button>
      <el-button type="primary" @click="copyTemporary"
        ><KeyRound :size="15" />复制临时密码</el-button
      >
    </template>
  </el-dialog>
</template>

<style scoped>
.teacher-account-toolbar,
.teacher-account-filters,
.teacher-account-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}
.teacher-account-toolbar {
  justify-content: space-between;
  padding: 4px 0 14px;
}
.teacher-account-toolbar h2 {
  margin: 0 0 4px;
}
.teacher-account-toolbar p {
  margin: 0;
}
.teacher-account-filters .el-input {
  width: 232px;
}
.teacher-account-filters .el-select {
  width: 128px;
}
.teacher-account-actions {
  justify-content: flex-end;
}
.teacher-account-notice {
  padding: 18px;
}
.teacher-temporary-password {
  box-sizing: border-box;
  width: 100%;
  padding: 12px;
  border: 1px solid var(--el-border-color);
  border-radius: 8px;
  color: var(--el-text-color-primary);
  background: var(--el-fill-color-light);
  font:
    600 18px ui-monospace,
    monospace;
}
.el-button :deep(svg) {
  margin-right: 6px;
}
</style>
