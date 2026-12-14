<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ElMessageBox } from 'element-plus';
import { Plus, Search } from 'lucide-vue-next';
import { request, runAction } from '../api';
import { appState, loadCatalogs } from '../store';
import type { Course } from '../types';
import PageHeading from '../components/PageHeading.vue';

type Subject = Course & {
  status: 'active' | 'inactive' | 'archived';
  teacher_count: number;
  question_count: number;
};
const isAdmin = computed(() => appState.user?.role === 'admin');
const subjects = ref<Subject[]>([]);
const search = ref('');
const scope = ref<'active' | 'archived' | 'all'>('active');
const loading = ref(false);
const loadError = ref(false);
const saving = ref(false);
const changing = ref('');
const editor = ref(false);
const edited = ref<Subject>();
const name = ref('');
const activeCount = computed(
  () => subjects.value.filter((subject) => subject.status === 'active').length,
);
const filtered = computed(() => {
  const query = search.value.trim().toLocaleLowerCase();
  return subjects.value.filter(
    (subject) =>
      (scope.value === 'all' || (subject.status === 'active') === (scope.value === 'active')) &&
      (!query ||
        [subject.name, subject.code].some((value) => value.toLocaleLowerCase().includes(query))),
  );
});

async function load() {
  if (!isAdmin.value) return;
  loading.value = true;
  try {
    loadError.value = !(await runAction(async () => {
      subjects.value = await request<Subject[]>('/courses');
    }));
  } finally {
    loading.value = false;
  }
}

async function refresh() {
  await Promise.all([load(), runAction(loadCatalogs)]);
}

function edit(subject?: Subject) {
  edited.value = subject;
  name.value = subject?.name ?? '';
  editor.value = true;
}

async function save() {
  if (!name.value.trim() || saving.value) return;
  saving.value = true;
  try {
    const target = edited.value;
    const saved = await runAction(
      () =>
        request(target ? `/courses/${target.id}` : '/courses', target ? 'PUT' : 'POST', {
          name: name.value.trim(),
        }),
      target ? '学科名称已更新' : '学科已添加',
    );
    if (!saved) return;
    editor.value = false;
    if (!target) {
      scope.value = 'active';
      search.value = '';
    }
    await refresh();
  } finally {
    saving.value = false;
  }
}

async function changeStatus(subject: Subject) {
  if (changing.value) return;
  const restore = subject.status !== 'active';
  try {
    await ElMessageBox.confirm(
      restore
        ? `恢复「${subject.name}」后，教师可再次选用该学科，原有的学科授权也会恢复。`
        : `归档「${subject.name}」后，新排课、新授权和新导题不再可选。现有课表、试卷、成绩和教师授权均保留，可随时恢复。`,
      restore ? '恢复学科' : '从在用列表移除',
      {
        confirmButtonText: restore ? '恢复学科' : '归档学科',
        cancelButtonText: '取消',
        type: restore ? 'info' : 'warning',
      },
    );
  } catch {
    return;
  }
  if (changing.value) return;
  changing.value = subject.id;
  try {
    const updated = await runAction(
      () =>
        request(
          restore ? `/courses/${subject.id}/restore` : `/courses/${subject.id}`,
          restore ? 'POST' : 'DELETE',
        ),
      restore ? '学科已恢复' : '学科已归档',
    );
    if (updated) await refresh();
  } finally {
    changing.value = '';
  }
}
onMounted(load);
</script>

<template>
  <PageHeading title="学科管理" subtitle="管理排课与题库共用的学科，并在教师管理中分配任教学科。">
    <el-button v-if="isAdmin" @click="$router.push('/teachers')">分配教师学科</el-button>
    <el-button v-if="isAdmin" type="primary" :icon="Plus" @click="edit()">添加学科</el-button>
  </PageHeading>
  <section v-if="isAdmin" class="panel subjects-panel">
    <header class="subjects-toolbar">
      <div>
        <h2>学科目录</h2>
        <p class="muted">
          在用 {{ activeCount }} 个 · 已归档 {{ subjects.length - activeCount }} 个
        </p>
      </div>
      <div class="subjects-filters">
        <el-input
          v-model="search"
          :prefix-icon="Search"
          clearable
          placeholder="搜索学科名称或编码"
          aria-label="搜索学科"
        />
        <el-select v-model="scope" aria-label="学科状态">
          <el-option label="在用学科" value="active" />
          <el-option label="已归档学科" value="archived" />
          <el-option label="全部学科" value="all" />
        </el-select>
      </div>
    </header>
    <el-alert v-if="loadError" type="warning" :closable="false" title="暂时无法读取学科。">
      <el-button link @click="load">重新加载</el-button>
    </el-alert>
    <el-table
      v-else
      v-loading="loading"
      :data="filtered"
      row-key="id"
      :empty-text="
        search
          ? '没有找到匹配的学科'
          : scope === 'archived'
            ? '暂无已归档学科'
            : '暂无学科，请先添加'
      "
    >
      <el-table-column prop="name" label="学科名称" min-width="185" show-overflow-tooltip />
      <el-table-column prop="teacher_count" label="已授权教师" width="120" align="right" />
      <el-table-column prop="question_count" label="现有题目" width="105" align="right" />
      <el-table-column label="状态" width="115" align="center">
        <template #default="{ row }">
          <el-tag :type="row.status === 'active' ? 'success' : 'info'" effect="plain">
            {{ row.status === 'active' ? '在用' : '已归档' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" min-width="150">
        <template #default="{ row }">
          <el-button link type="primary" @click="edit(row)">编辑</el-button>
          <el-button
            link
            :type="row.status === 'active' ? 'warning' : 'primary'"
            :loading="changing === row.id"
            :disabled="!!changing"
            @click="changeStatus(row)"
          >
            {{ row.status === 'active' ? '归档' : '恢复' }}
          </el-button>
        </template>
      </el-table-column>
    </el-table>
    <p class="subjects-footnote muted">归档会从新操作的下拉列表中移除学科，不会删除历史数据。</p>
  </section>
  <el-result v-else icon="warning" title="仅管理员可管理学科" />

  <el-dialog
    v-if="isAdmin"
    v-model="editor"
    :title="edited ? '编辑学科' : '添加学科'"
    width="460"
    :close-on-click-modal="false"
  >
    <el-form label-position="top" @submit.prevent="save">
      <el-form-item label="学科名称" required>
        <el-input v-model="name" maxlength="80" placeholder="例如：信息科技" :disabled="saving" />
      </el-form-item>
      <p v-if="edited" class="muted">改名后，已关联的课表和题库会显示新名称，原有数据不变。</p>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="editor = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!name.trim()" @click="save"
        >保存</el-button
      >
    </template>
  </el-dialog>
</template>

<style scoped>
.subjects-panel {
  padding: 22px 24px;
}
.subjects-toolbar,
.subjects-filters {
  display: flex;
  align-items: center;
  gap: 12px;
}
.subjects-toolbar {
  justify-content: space-between;
  margin-bottom: 18px;
}
.subjects-toolbar h2 {
  margin: 0 0 5px;
  font-size: 20px;
}
.subjects-toolbar p {
  margin: 0;
  font-size: 13px;
}
.subjects-filters .el-input {
  width: 226px;
}
.subjects-filters .el-select {
  width: 142px;
}
.subjects-footnote {
  margin: 14px 0 0;
  font-size: 12px;
}
</style>
