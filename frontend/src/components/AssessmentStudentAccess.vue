<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { downloadFile, request, runAction, saveDownload } from '../api';
import { appState } from '../store';
import { dateTime } from '../utils';
const classes = computed(() =>
  appState.catalogs.classes.filter((row) => row.term_id === appState.termId),
);
const classId = ref(classes.value[0]?.id ?? ''),
  loading = ref(false),
  issuing = ref(false);
interface StudentAccess {
  id: string;
  student_no: string;
  name: string;
  class_number: string | null;
  account_status: string | null;
  account_created_at: string | null;
  user_id: string | null;
  credential_batch_id: string | null;
  credential_expires_at: string | null;
}
interface Credential {
  studentNo: string;
  name: string;
  password: string;
}
interface ArchiveReceipt {
  id: string;
  expiresAt: string;
}
interface RevealedCredential {
  password: string;
  expiresAt: string;
}
interface CredentialArchive {
  id: string;
  created_at: string;
  expires_at: string;
  student_count: number;
  available_count: number;
}
const students = ref<StudentAccess[]>([]),
  issued = ref<Credential[]>([]),
  credentialsOpen = ref(false),
  workbook = ref('');
const selectedStudents = ref<StudentAccess[]>([]);
const accountsCreated = computed(() => students.value.filter((student) => student.user_id).length);
const accountsToCreate = computed(() => students.value.length - accountsCreated.value);
const retentionDays = ref<number | undefined>(7);
const receipt = ref<ArchiveReceipt | null>(null);
const historyOpen = ref(false);
const historyLoading = ref(false);
const historyLoadFailed = ref(false);
const history = ref<CredentialArchive[]>([]);
const downloadingArchive = ref('');
const retentionValid = computed(() => Number.isInteger(retentionDays.value));
const revealed = ref<Record<string, RevealedCredential>>({});
const revealing = ref('');
const revealDuration = 30_000;
const revealTimers = new Map<string, ReturnType<typeof setTimeout>>();
let revealGeneration = 0;

const credentialsPath = (selectedClassId: string) =>
  `/assessment/classes/${selectedClassId}/student-access`;

function hideCredential(studentId: string) {
  clearTimeout(revealTimers.get(studentId));
  revealTimers.delete(studentId);
  delete revealed.value[studentId];
}
function hideAllCredentials() {
  revealGeneration++;
  revealing.value = '';
  revealTimers.forEach((timer) => clearTimeout(timer));
  revealTimers.clear();
  revealed.value = {};
}
function hideInInactiveTab() {
  if (document.hidden) hideAllCredentials();
}
onMounted(() => document.addEventListener('visibilitychange', hideInInactiveTab));
onUnmounted(() => {
  document.removeEventListener('visibilitychange', hideInInactiveTab);
  hideAllCredentials();
});
function displayCredential(studentId: string, credential: RevealedCredential) {
  if (document.hidden) return;
  const remaining = Math.min(revealDuration, Date.parse(credential.expiresAt) - Date.now());
  if (!Number.isFinite(remaining) || remaining <= 0) return;
  hideCredential(studentId);
  revealed.value[studentId] = credential;
  revealTimers.set(
    studentId,
    setTimeout(() => hideCredential(studentId), remaining),
  );
}
async function toggleCredential(student: StudentAccess) {
  if (revealed.value[student.id]) {
    hideCredential(student.id);
    return;
  }
  if (!classId.value || !student.credential_expires_at || issuing.value || revealing.value) return;
  const generation = revealGeneration;
  const path = credentialsPath(classId.value);
  revealing.value = student.id;
  try {
    await runAction(async () => {
      const credential = await request<RevealedCredential>(`${path}/${student.id}/reveal`, 'POST');
      if (generation === revealGeneration) displayCredential(student.id, credential);
    });
  } finally {
    if (generation === revealGeneration) revealing.value = '';
  }
}
async function load() {
  const selectedClassId = classId.value;
  hideAllCredentials();
  selectedStudents.value = [];
  students.value = [];
  if (!selectedClassId) {
    loading.value = false;
    return;
  }
  loading.value = true;
  await runAction(async () => {
    const roster = await request<StudentAccess[]>(credentialsPath(selectedClassId));
    if (selectedClassId === classId.value) students.value = roster;
  });
  if (selectedClassId === classId.value) loading.value = false;
}
watch(
  classId,
  () => {
    historyOpen.value = false;
    void load();
  },
  { immediate: true },
);
watch(classes, (value) => {
  if (!value.some((row) => row.id === classId.value)) classId.value = value[0]?.id ?? '';
});
async function provision(targets: StudentAccess[] = [], reset = false) {
  const selectedClassId = classId.value;
  if (!selectedClassId || !retentionValid.value || issuing.value || loading.value) return;
  if (!targets.length && (reset || !accountsToCreate.value)) return;
  const studentIds = targets.map((student) => student.id);
  issuing.value = true;
  if (reset) {
    const subject = targets.length === 1 ? targets[0].name : `选中的 ${targets.length} 名学生`;
    try {
      await ElMessageBox.confirm(
        `为 ${subject} 生成新口令后，旧口令和已登录会话将失效。请将新口令重新发给本人。`,
        '重置学生口令',
        { confirmButtonText: '生成新口令', cancelButtonText: '取消', type: 'warning' },
      );
    } catch {
      issuing.value = false;
      return;
    }
  }
  if (selectedClassId !== classId.value) {
    issuing.value = false;
    return;
  }
  const previouslyVisible = new Set(Object.keys(revealed.value));
  hideAllCredentials();
  const refreshed = { credentials: [] as Credential[], archive: null as ArchiveReceipt | null };
  const success = await runAction(async () => {
    const result = await request<{
      credentials: Credential[];
      workbook: string;
      archive: ArchiveReceipt | null;
    }>(credentialsPath(selectedClassId), 'POST', {
      retentionDays: retentionDays.value,
      ...(studentIds.length ? { studentIds, reset } : {}),
    });
    if (!result.credentials.length) {
      ElMessage.info('当前没有待开通学生。');
      return;
    }
    issued.value = result.credentials;
    refreshed.credentials = result.credentials;
    refreshed.archive = result.archive;
    workbook.value = result.workbook;
    receipt.value = result.archive;
    credentialsOpen.value = true;
  });
  issuing.value = false;
  if (success) {
    await load();
    const archive = refreshed.archive;
    if (selectedClassId === classId.value && archive && previouslyVisible.size) {
      const newestPasswords = new Map(
        refreshed.credentials.map((entry) => [entry.studentNo, entry.password]),
      );
      for (const student of students.value) {
        const password = newestPasswords.get(student.student_no);
        if (
          password &&
          previouslyVisible.has(student.id) &&
          student.credential_batch_id === archive.id
        )
          displayCredential(student.id, { password, expiresAt: archive.expiresAt });
      }
    }
  }
}
function archiveFilename(archiveId?: string) {
  return archiveId ? `学生答题口令-${archiveId}.xlsx` : '学生答题口令.xlsx';
}
function exportCredentials() {
  const bytes = Uint8Array.from(atob(workbook.value), (character) => character.charCodeAt(0));
  saveDownload(
    new Blob([bytes], {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    }),
    archiveFilename(receipt.value?.id),
  );
}
async function loadHistory() {
  const selectedClassId = classId.value;
  historyLoading.value = true;
  historyLoadFailed.value = false;
  const success = await runAction(async () => {
    const rows = await request<CredentialArchive[]>(`${credentialsPath(selectedClassId)}/archives`);
    if (classId.value === selectedClassId) history.value = rows;
  });
  if (classId.value === selectedClassId) {
    historyLoading.value = false;
    historyLoadFailed.value = !success;
  }
}
function openHistory() {
  history.value = [];
  historyOpen.value = true;
  void loadHistory();
}
async function downloadArchive(row: CredentialArchive) {
  downloadingArchive.value = row.id;
  const success = await runAction(() =>
    downloadFile(
      `${credentialsPath(classId.value)}/archives/${row.id}/download`,
      archiveFilename(row.id),
    ),
  );
  downloadingArchive.value = '';
  if (!success && historyOpen.value) await loadHistory();
}
</script>
<template>
  <section class="panel access-panel">
    <div class="access-toolbar">
      <div>
        <h2>学生答题账号</h2>
        <p class="muted">沿用名单中的答题编号，为每位学生单独生成口令。</p>
      </div>
      <div class="toolbar">
        <el-select
          v-model="classId"
          :disabled="issuing"
          placeholder="选择班级"
          aria-label="学生答题账号班级"
          ><el-option
            v-for="row in classes"
            :key="row.id"
            :label="row.name"
            :value="row.id" /></el-select
        ><el-button :disabled="issuing" @click="load">刷新</el-button
        ><el-button :disabled="!classId" @click="openHistory">口令发放记录</el-button
        ><el-button
          type="primary"
          :loading="issuing"
          :disabled="!classId || !accountsToCreate || !retentionValid || loading"
          @click="provision()"
          >为未开通学生生成口令</el-button
        >
      </div>
    </div>
    <div class="retention-setting">
      <strong>口令表下载保留</strong>
      <el-input-number
        v-model="retentionDays"
        :min="0"
        :max="30"
        :precision="0"
        :disabled="issuing"
        aria-label="口令表保留天数"
      />
      <span>天</span>
      <span class="muted"
        >只影响口令表能下载多久，不影响口令登录。练习和考试共用同一个口令；填 0 天仅本次导出。</span
      >
    </div>
    <div v-if="students.length" class="account-batch-toolbar">
      <span
        >已开通 <strong>{{ accountsCreated }}</strong> 人 · 待开通
        <strong>{{ accountsToCreate }}</strong> 人</span
      >
      <el-button
        :disabled="!selectedStudents.length || issuing || loading || !retentionValid"
        @click="provision(selectedStudents, true)"
        >批量重置口令<span v-if="selectedStudents.length"
          >（{{ selectedStudents.length }} 人）</span
        ></el-button
      >
    </div>
    <el-table
      v-loading="loading"
      :data="students"
      row-key="id"
      empty-text="请选择有学生的班级。"
      @selection-change="selectedStudents = $event"
      ><el-table-column
        type="selection"
        width="48"
        :selectable="(row: StudentAccess) => !!row.user_id"
      />
      <el-table-column prop="class_number" label="班内序号" width="100" /><el-table-column
        prop="student_no"
        label="答题编号"
        width="160"
      /><el-table-column prop="name" label="姓名" min-width="135" />
      <el-table-column label="当前口令" width="185">
        <template #default="{ row }">
          <div v-if="row.credential_expires_at" class="current-credential">
            <code v-if="revealed[row.id]" class="credential-value">{{
              revealed[row.id].password
            }}</code>
            <span v-else class="credential-mask" aria-label="口令已隐藏">••••••••</span>
            <el-button
              link
              type="primary"
              :loading="revealing === row.id"
              :disabled="issuing || (!!revealing && revealing !== row.id)"
              :aria-label="`${revealed[row.id] ? '隐藏' : '查看'}${row.name}的当前口令`"
              @click="toggleCredential(row)"
              >{{ revealed[row.id] ? '隐藏' : '查看' }}</el-button
            >
          </div>
          <span
            v-else-if="row.account_status === 'active'"
            class="muted"
            title="口令未保留、已过期，或当前账号无权查看"
            >不可查看</span
          >
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column label="账号状态" width="120"
        ><template #default="{ row }"
          ><el-tag :type="row.account_status === 'active' ? 'success' : 'info'">{{
            row.account_status === 'active' ? '已开通' : row.account_status ? '已停用' : '未开通'
          }}</el-tag></template
        ></el-table-column
      ><el-table-column label="首次开通时间" min-width="170">
        <template #default="{ row }">{{
          row.account_created_at ? dateTime(row.account_created_at) : '—'
        }}</template> </el-table-column
      ><el-table-column label="操作" width="150"
        ><template #default="{ row }"
          ><el-button
            link
            type="primary"
            :disabled="issuing || loading || !retentionValid"
            @click="provision([row], !!row.user_id)"
            >{{ row.user_id ? '重置个人口令' : '生成个人口令' }}</el-button
          ></template
        ></el-table-column
      ></el-table
    >
  </section>
  <el-dialog
    v-model="credentialsOpen"
    title="本次生成的个人口令"
    width="650"
    :close-on-click-modal="false"
    @closed="
      issued = [];
      workbook = '';
      receipt = null;
    "
    ><el-alert
      v-if="issued.length"
      :title="
        receipt
          ? `可在口令发放记录补下载，有效期至 ${dateTime(receipt.expiresAt)}。`
          : '这批口令表仅可在本弹窗导出，请先保存。'
      "
      :type="receipt ? 'info' : 'warning'"
      :closable="false"
    /><el-table :data="issued" max-height="380" empty-text="当前班级已全部开通，无需重复生成。"
      ><el-table-column prop="name" label="姓名" /><el-table-column
        prop="studentNo"
        label="答题编号" /><el-table-column prop="password" label="密码" /></el-table
    ><template #footer
      ><el-button type="primary" :disabled="!issued.length" @click="exportCredentials"
        >导出口令表</el-button
      ><el-button @click="credentialsOpen = false">已保存，关闭</el-button></template
    ></el-dialog
  >
  <el-dialog v-model="historyOpen" title="口令发放记录" width="790">
    <p class="muted archive-note">
      发放人和管理员可下载有效口令。口令被重置或学生离开本班后，对应条目会从旧表中移除。
    </p>
    <el-table v-loading="historyLoading" :data="history" max-height="380">
      <template #empty>
        <div v-if="historyLoadFailed" class="empty-archive">
          <strong>未能读取发放记录</strong>
          <p><el-button link type="primary" @click="loadHistory">重新读取</el-button></p>
        </div>
        <div v-else-if="!historyLoading" class="empty-archive">
          <strong>当前没有可补下载的口令表</strong>
          <p v-if="accountsCreated">
            本班已有
            {{ accountsCreated }}
            人开通，首次开通时间可在名单中查看。如原表遗失，可勾选需要补发的学生，重置口令后生成新表。
          </p>
          <p v-else>发放时设置保留天数，口令表会出现在这里。</p>
        </div>
      </template>
      <el-table-column label="发放时间" min-width="170">
        <template #default="{ row }">{{ dateTime(row.created_at) }}</template>
      </el-table-column>
      <el-table-column label="保留至" min-width="170">
        <template #default="{ row }">{{ dateTime(row.expires_at) }}</template>
      </el-table-column>
      <el-table-column label="可下载 / 发放" width="130">
        <template #default="{ row }"
          >{{ row.available_count }} / {{ row.student_count }} 份</template
        >
      </el-table-column>
      <el-table-column label="操作" width="145">
        <template #default="{ row }">
          <el-button
            v-if="row.available_count"
            link
            type="primary"
            :loading="downloadingArchive === row.id"
            :disabled="!!downloadingArchive"
            @click="downloadArchive(row)"
            >重新下载</el-button
          >
          <span v-else class="muted">{{
            Date.parse(row.expires_at) <= Date.now() ? '已过期' : '无有效口令'
          }}</span>
        </template>
      </el-table-column>
    </el-table>
    <template #footer><el-button @click="historyOpen = false">关闭</el-button></template>
  </el-dialog>
</template>
<style scoped>
.access-panel {
  padding: 24px;
}
.current-credential {
  display: flex;
  align-items: center;
  gap: 12px;
  white-space: nowrap;
}
.credential-value {
  user-select: all;
  font-size: 14px;
  letter-spacing: 1px;
  font-weight: 600;
}
.credential-mask {
  color: var(--muted);
  letter-spacing: 1px;
}
.access-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  margin-bottom: 24px;
}
.access-toolbar h2 {
  font-size: 21px;
  margin-bottom: 8px;
}
.access-toolbar p {
  font-size: 12px;
  line-height: 1.8;
}
.access-toolbar .el-select {
  width: 180px;
}
.account-batch-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 10px;
}
.retention-setting {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 16px;
}
.retention-setting .el-input-number {
  width: 106px;
}
.archive-note {
  margin: 0 0 14px;
}
.empty-archive {
  padding: 16px 24px;
  line-height: 1.65;
}
.empty-archive p {
  margin: 6px 0 0;
}
</style>
