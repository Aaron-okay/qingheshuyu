<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { request, runAction, downloadFile } from '../api';
import { appState } from '../store';
import type { CatalogFormKind } from '../types';
import PageHeading from '../components/PageHeading.vue';
import CatalogFormDialog from '../components/CatalogFormDialog.vue';
import PasswordChangeDialog from '../components/PasswordChangeDialog.vue';
import LoginDiagnosticsPanel from '../components/LoginDiagnosticsPanel.vue';
import TermRolloverDialog from '../components/TermRolloverDialog.vue';
const router = useRouter();
const route = useRoute();
const catalogDialog = ref(false);
const rolloverOpen = ref(false);
const catalogKind = ref<CatalogFormKind>('term');
const showCodes = ref(false);
const nextClassroom = ref<boolean | null>(null);
const policyBusy = ref(false);
const backupBusy = ref(false),
  backupState = ref<{
    enabled: boolean;
    scheduledAt: string;
    lastError: string;
    replica?: {
      state: 'disabled' | 'waiting' | 'ready' | 'error';
      lastSuccessAt: string;
      message: string;
    };
    backups: { filename: string; createdAt: string; bytes: number }[];
  }>();
async function loadBackups() {
  if (appState.user?.role === 'admin')
    await runAction(async () => {
      backupState.value = await request('/maintenance/backups');
    });
}
async function createBackup() {
  backupBusy.value = true;
  try {
    await runAction(async () => {
      await request('/maintenance/backups', 'POST');
      await loadBackups();
    }, '备份已生成');
  } finally {
    backupBusy.value = false;
  }
}
async function downloadBackup(filename: string) {
  await runAction(() => downloadFile(`/maintenance/backups/${filename}`, filename));
}
function backupTime(value: string) {
  return new Date(value).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' });
}
const passwordDialog = ref(false);
onMounted(() => {
  void loadBackups();
  if (appState.user?.role === 'admin')
    void runAction(async () => {
      nextClassroom.value = (
        await request<{ moveToClassroom: boolean }>('/lessons/discipline-policy')
      ).moveToClassroom;
    });
  if (route.query.periods === '1' && appState.user?.role === 'admin' && appState.termId)
    void router.replace('/school-times');
});
async function savePolicy() {
  if (policyBusy.value || nextClassroom.value === null) return;
  policyBusy.value = true;
  try {
    await runAction(
      () => request('/lessons/discipline-policy', 'PUT', { moveToClassroom: nextClassroom.value }),
      '纪律规则已保存',
    );
  } finally {
    policyBusy.value = false;
  }
}
function openCatalog(kind: CatalogFormKind) {
  catalogKind.value = kind;
  catalogDialog.value = true;
}
</script>
<template>
  <PageHeading title="教学设置" subtitle="集中管理学期、课程、地点、机房布局与教师账号。"
    ><el-checkbox v-if="appState.user?.role === 'admin'" v-model="showCodes">显示编码</el-checkbox
    ><el-button @click="passwordDialog = true">修改我的密码</el-button></PageHeading
  ><template v-if="appState.user?.role === 'admin'"
    ><div class="settings-grid">
      <section class="panel">
        <div class="panel-heading">
          <h2>学期</h2>
          <el-button type="primary" @click="openCatalog('term')">新建学期</el-button>
        </div>
        <el-table :data="appState.catalogs.terms"
          ><el-table-column prop="name" label="名称" show-overflow-tooltip /><el-table-column
            v-if="showCodes"
            prop="code"
            label="编码"
            width="130"
            show-overflow-tooltip /><el-table-column
            prop="starts_on"
            label="开始"
            width="115" /><el-table-column prop="ends_on" label="结束" width="115" /></el-table
        ><el-button
          class="paste-button"
          :disabled="!appState.termId"
          @click="router.push('/school-times')"
          >设置当前学期每日节次</el-button
        >
        <el-button class="paste-button" @click="rolloverOpen = true">学期结转预览</el-button>
      </section>
      <section class="panel">
        <div class="panel-heading">
          <h2>学科</h2>
          <el-button @click="router.push('/subjects')">管理学科</el-button>
        </div>
        <el-table :data="appState.catalogs.courses"
          ><el-table-column prop="name" label="名称" /><el-table-column
            v-if="showCodes"
            prop="code"
            label="编码"
            show-overflow-tooltip
        /></el-table>
      </section>
    </div>
    <section class="panel below-panel">
      <div class="panel-heading">
        <h2>机房与普通教室</h2>
        <el-button type="primary" @click="openCatalog('room')">添加地点</el-button>
      </div>
      <el-table :data="appState.catalogs.rooms"
        ><el-table-column prop="name" label="名称" /><el-table-column
          v-if="showCodes"
          prop="code"
          label="编码"
          show-overflow-tooltip
        /><el-table-column label="类型"
          ><template #default="scope">{{
            scope.row.kind === 'lab' ? '机房' : '普通教室'
          }}</template></el-table-column
        ><el-table-column prop="location" label="位置说明" /><el-table-column
          label="机房布局"
          width="140"
          ><template #default="scope"
            ><el-button
              v-if="scope.row.kind === 'lab'"
              link
              type="primary"
              @click="router.push('/layout?roomId=' + scope.row.id)"
              >编辑布局</el-button
            ><span v-else class="muted">无需配置</span></template
          ></el-table-column
        ></el-table
      >
      <div class="notice">至少配置一间普通教室，用于纪律未通过后的下节课地点调整。</div>
    </section>
    <section class="panel below-panel settings-extension">
      <div>
        <h2>教师管理</h2>
        <p class="muted">教师账号、负责班级和密码重置已移到独立页面。</p>
      </div>
      <el-button @click="router.push('/teachers')">打开教师管理</el-button>
    </section>
    <section class="panel below-panel settings-extension">
      <div>
        <h2>机房布局与功能扩展</h2>
        <p class="muted">常用布局模板支持自由微调，也可进入测评体验练习与限时答题。</p>
      </div>
      <div class="toolbar">
        <el-button
          :disabled="!appState.catalogs.rooms.some((room) => room.kind === 'lab')"
          @click="router.push('/layout')"
          >机房布局</el-button
        ><el-button @click="router.push('/assessment')">进入题库与测评</el-button>
      </div>
    </section>
  </template>
  <section v-else class="panel">
    <p>基础教学数据由管理员维护。你可以在此修改自己的登录密码。</p>
  </section>
  <CatalogFormDialog v-model="catalogDialog" :kind="catalogKind" />
  <PasswordChangeDialog v-model="passwordDialog" />
  <LoginDiagnosticsPanel v-if="appState.user?.role === 'admin'" />
  <section v-if="appState.user?.role === 'admin'" class="panel below-panel">
    <div class="panel-heading">
      <div>
        <h2>全校课堂纪律规则</h2>
        <p class="muted">只影响新确认的纪律记录，已生成的换教室安排不变。</p>
      </div>
      <el-button
        type="primary"
        :disabled="nextClassroom === null"
        :loading="policyBusy"
        @click="savePolicy"
        >保存规则</el-button
      >
    </div>
    <el-checkbox
      v-model="nextClassroom"
      :true-value="true"
      :false-value="false"
      :disabled="nextClassroom === null || policyBusy"
    >
      纪律未通过时，同班同课程的下一节课改在普通教室
    </el-checkbox>
  </section>
  <section v-if="appState.user?.role === 'admin'" class="panel below-panel">
    <div class="panel-heading">
      <h2>数据备份</h2>
      <el-button type="primary" :loading="backupBusy" @click="createBackup">立即备份</el-button>
    </div>
    <p class="muted">
      {{
        backupState?.enabled ? '自动备份：' + backupState.scheduledAt : '自动备份已关闭'
      }}，保留最近 14 份。原始 ZIP 包含数据库、题目图片和恢复关怀档案所需密钥，不要转发原始备份。
    </p>
    <p v-if="backupState" class="muted">
      最近一次本机备份：{{
        backupState.backups[0] ? backupTime(backupState.backups[0].createdAt) : '还没有成功备份'
      }}
    </p>
    <p v-if="backupState?.replica?.lastSuccessAt" class="muted">
      最近一次加密副本：{{ backupTime(backupState.replica.lastSuccessAt) }}
    </p>
    <el-alert
      v-if="backupState?.replica?.state === 'error'"
      :title="backupState.replica.message"
      type="warning"
      :closable="false"
    />
    <p v-else-if="backupState?.replica?.state === 'disabled'" class="muted">
      未配置加密副本目标。当前生成的备份只保存在本机。
    </p>
    <p v-else-if="backupState?.replica?.state === 'waiting'" class="muted">
      已配置加密副本目标，等待下一次成功备份。
    </p>
    <el-alert
      v-if="backupState?.lastError"
      :title="backupState.lastError"
      type="error"
      :closable="false"
    />
    <el-table :data="backupState?.backups || []" max-height="240"
      ><el-table-column prop="filename" label="备份文件" /><el-table-column
        label="生成时间"
        width="190"
        ><template #default="scope">{{
          backupTime(scope.row.createdAt)
        }}</template></el-table-column
      ><el-table-column label="大小" width="110"
        ><template #default="scope"
          >{{ (scope.row.bytes / 1024).toFixed(1) }} KB</template
        ></el-table-column
      ><el-table-column label="操作" width="90"
        ><template #default="scope"
          ><el-button link type="primary" @click="downloadBackup(scope.row.filename)"
            >下载</el-button
          ></template
        ></el-table-column
      ></el-table
    >
  </section>
  <TermRolloverDialog v-if="appState.user?.role === 'admin'" v-model="rolloverOpen" />
</template>
