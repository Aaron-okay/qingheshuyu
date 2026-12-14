<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, onUnmounted, ref, watch } from 'vue';
import { Activity, Archive, BarChart3, Database, HardDrive, RefreshCw } from 'lucide-vue-next';
import { request } from '../api';
import PageHeading from '../components/PageHeading.vue';
import { appState } from '../store';
import {
  answerIssueChart,
  answerTrafficChart,
  operationDailyChart,
  type AnswerWindow,
  type DailyOperationCount,
  type TrafficPoint,
  type TrafficWindow,
} from '../maintenance/maintenanceCharts';

const MaintenanceChart = defineAsyncComponent(() => import('../components/AssessmentBarChart.vue'));
type Storage = { kind: 'backup' | 'media'; totalBytes: number | null; usableBytes: number | null };
type RuntimeStatus = {
  asOf: string;
  answers: {
    startedAt: string;
    recent: AnswerWindow;
    daily: AnswerWindow;
    slowThresholdMs: number;
    timeline?: Record<TrafficWindow, TrafficPoint[]>;
  };
  redis: { state: 'healthy' | 'fallback' | 'disabled' | 'unknown'; checkedAt: string | null };
  backup: {
    reachable: boolean;
    enabled: boolean;
    lastSuccessAt: string;
    issue: string;
    replicaState: string;
    replicaLastSuccessAt: string;
  };
  storage: Storage[];
};
type Operation = {
  id: string;
  actor: string | null;
  category: string;
  action: string;
  target: string;
  previousClasses: string[];
  affectedClasses: string[];
  affectedCount: number | null;
  occurredAt: string;
  result: 'success';
};
type OperationsPage = {
  rows: Operation[];
  nextBeforeId: string | null;
  dailyCounts?: DailyOperationCount[] | null;
};

const isAdministrator = computed(() => appState.user?.role === 'admin');
const tab = ref('runtime');
const runtime = ref<RuntimeStatus>();
const runtimeLoading = ref(false);
const runtimeError = ref(false);
const trafficWindow = ref<TrafficWindow>('recent');
const operations = ref<OperationsPage>();
const operationDays = ref<DailyOperationCount[]>();
const operationsLoading = ref(false);
const operationsError = ref(false);
const category = ref('all');
const days = ref(30);
const cursors = ref<(string | null)[]>([null]);
let operationsSequence = 0;
let timer: number | undefined;

const categories = [
  { key: 'all', label: '全部类型' },
  { key: 'account', label: '账号与权限' },
  { key: 'term', label: '学期、学科与课表' },
  { key: 'exam', label: '练习与考试' },
  { key: 'system', label: '系统备份' },
];
const timeFormat = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  dateStyle: 'short',
  timeStyle: 'medium',
  hourCycle: 'h23',
});
const redisLabels = {
  healthy: '可用',
  fallback: '已回退到数据库',
  disabled: '未启用',
  unknown: '待检测',
};
const replicaLabels: Record<string, string> = {
  ready: '已生成',
  error: '需要检查',
  waiting: '等待首次备份',
  disabled: '未配置',
};
const backupDetails = computed(() => {
  const value = runtime.value;
  if (!value) return { label: '待检测', warn: false };
  const backup = value.backup;
  if (!backup.reachable || backup.issue) return { label: '需要检查', warn: true };
  if (!backup.enabled) return { label: '自动备份未开启', warn: false };
  if (!backup.lastSuccessAt) return { label: '暂无成功备份', warn: true };
  const overdue = Date.parse(value.asOf) - Date.parse(backup.lastSuccessAt) > 36 * 60 * 60 * 1000;
  return overdue ? { label: '超过 36 小时未备份', warn: true } : { label: '备份按时', warn: false };
});
const answerRows = computed(() => {
  if (!runtime.value) return [];
  const { recent, daily } = runtime.value.answers;
  return [
    { label: '保存答案', period: '近 15 分钟', ...recent.save },
    { label: '交卷', period: '近 15 分钟', ...recent.submit },
    { label: '保存答案', period: '近 24 小时', ...daily.save },
    { label: '交卷', period: '近 24 小时', ...daily.submit },
  ];
});
const windowLabel = computed(() =>
  trafficWindow.value === 'recent' ? '近 15 分钟' : '近 24 小时',
);
const windowAnswers = computed(() => runtime.value?.answers[trafficWindow.value]);
const trafficPoints = computed(() => runtime.value?.answers.timeline?.[trafficWindow.value] ?? []);
const trafficOptions = computed(() =>
  trafficPoints.value.length ? answerTrafficChart(trafficPoints.value) : undefined,
);
const issueOptions = computed(() =>
  windowAnswers.value ? answerIssueChart(windowAnswers.value) : undefined,
);
const hasTraffic = computed(
  () =>
    !!(windowAnswers.value && windowAnswers.value.save.total + windowAnswers.value.submit.total),
);
const operationTotal = computed(
  () => operationDays.value?.reduce((sum, point) => sum + point.count, 0) ?? 0,
);
const operationOptions = computed(() =>
  operationDays.value?.length ? operationDailyChart(operationDays.value) : undefined,
);

function dateTime(value?: string | null) {
  return value && Number.isFinite(Date.parse(value)) ? timeFormat.format(new Date(value)) : '—';
}

function storageLabel(value: Storage) {
  if (value.usableBytes === null || !value.totalBytes) return '暂不可读';
  const gigabytes = value.usableBytes / 1024 ** 3;
  const percentage = Math.round((value.usableBytes / value.totalBytes) * 100);
  return `${gigabytes.toFixed(1)} GiB 可用 · ${percentage}%`;
}

function storageWarn(value: Storage) {
  return (
    value.usableBytes !== null &&
    !!value.totalBytes &&
    (value.usableBytes < 1024 ** 3 || value.usableBytes / value.totalBytes < 0.1)
  );
}

function storagePercentage(disk: Storage) {
  if (disk.usableBytes === null || !disk.totalBytes) return 0;
  return Math.min(100, Math.max(0, (disk.usableBytes / disk.totalBytes) * 100));
}

async function loadRuntime() {
  if (!isAdministrator.value || runtimeLoading.value) return;
  runtimeLoading.value = true;
  try {
    runtime.value = await request<RuntimeStatus>('/maintenance/runtime');
    runtimeError.value = false;
  } catch {
    runtimeError.value = true;
  } finally {
    runtimeLoading.value = false;
  }
}

async function loadOperations() {
  if (!isAdministrator.value) return;
  const sequence = ++operationsSequence;
  operationsLoading.value = true;
  operationsError.value = false;
  const query = new URLSearchParams({ category: category.value, days: String(days.value) });
  const beforeId = cursors.value.at(-1);
  if (beforeId) query.set('beforeId', beforeId);
  try {
    const page = await request<OperationsPage>(`/maintenance/operations?${query}`);
    if (sequence === operationsSequence) {
      operations.value = page;
      if (!beforeId) operationDays.value = page.dailyCounts ?? undefined;
    }
  } catch {
    if (sequence === operationsSequence) {
      operations.value = undefined;
      operationsError.value = true;
    }
  } finally {
    if (sequence === operationsSequence) operationsLoading.value = false;
  }
}

function refreshOperations() {
  cursors.value = [null];
  operationDays.value = undefined;
  void loadOperations();
}

function nextPage() {
  const cursor = operations.value?.nextBeforeId;
  if (!cursor || operationsLoading.value) return;
  cursors.value.push(cursor);
  void loadOperations();
}

function previousPage() {
  if (cursors.value.length <= 1 || operationsLoading.value) return;
  cursors.value.pop();
  void loadOperations();
}

function updateVisibleRuntime() {
  if (tab.value === 'runtime' && document.visibilityState === 'visible') void loadRuntime();
}

watch(
  [tab, isAdministrator],
  ([selected, allowed]) => {
    if (!allowed) {
      ++operationsSequence;
      operationsLoading.value = false;
      operations.value = undefined;
      operationDays.value = undefined;
      runtime.value = undefined;
      return;
    }
    if (selected === 'runtime') void loadRuntime();
    else void loadOperations();
  },
  { immediate: true },
);
watch([category, days], () => {
  cursors.value = [null];
  operations.value = undefined;
  operationDays.value = undefined;
  if (tab.value === 'operations') void loadOperations();
});
onMounted(() => {
  timer = window.setInterval(updateVisibleRuntime, 30_000);
  document.addEventListener('visibilitychange', updateVisibleRuntime);
});
onUnmounted(() => {
  window.clearInterval(timer);
  document.removeEventListener('visibilitychange', updateVisibleRuntime);
});
</script>

<template>
  <PageHeading title="运行与操作记录" subtitle="查看答题服务是否正常，追溯关键操作的影响范围。" />
  <el-result v-if="!isAdministrator" icon="warning" title="仅管理员可访问" />
  <el-tabs v-else v-model="tab" class="maintenance-tabs">
    <el-tab-pane label="运行状态" name="runtime">
      <div class="maintenance-toolbar">
        <span>最近更新：{{ dateTime(runtime?.asOf) }}（北京时间）</span>
        <el-button :loading="runtimeLoading" :icon="RefreshCw" @click="loadRuntime"
          >刷新状态</el-button
        >
      </div>
      <el-alert
        v-if="runtimeError"
        class="maintenance-alert"
        type="warning"
        :closable="false"
        title="暂时无法读取运行状态。若仍显示数据，请以最近更新时间为准。"
        show-icon
      />
      <el-skeleton v-if="runtimeLoading && !runtime" :rows="5" animated />
      <template v-if="runtime">
        <div class="maintenance-grid">
          <section class="maintenance-card">
            <h2><Database :size="18" /> 排名缓存</h2>
            <p
              class="maintenance-status"
              :class="{ 'is-attention': runtime.redis.state === 'fallback' }"
            >
              {{ redisLabels[runtime.redis.state] }}
            </p>
            <p>最近检测：{{ dateTime(runtime.redis.checkedAt) }}</p>
          </section>
          <section class="maintenance-card">
            <h2><Archive :size="18" /> 数据备份</h2>
            <p class="maintenance-status" :class="{ 'is-attention': backupDetails.warn }">
              {{ backupDetails.label }}
            </p>
            <p>最近备份：{{ dateTime(runtime.backup.lastSuccessAt) }}</p>
            <p :class="{ 'is-attention': runtime.backup.replicaState === 'error' }">
              加密副本：{{ replicaLabels[runtime.backup.replicaState] ?? '未知' }}
              <template v-if="runtime.backup.replicaLastSuccessAt">
                · {{ dateTime(runtime.backup.replicaLastSuccessAt) }}
              </template>
            </p>
          </section>
          <section class="maintenance-card">
            <h2><HardDrive :size="18" /> 存储空间</h2>
            <div v-for="disk in runtime.storage" :key="disk.kind">
              <div class="maintenance-storage-line">
                <span>{{ disk.kind === 'backup' ? '备份' : '题目图片' }}</span>
                <span :class="{ 'is-attention': storageWarn(disk) }">
                  {{ storageLabel(disk) }}<template v-if="storageWarn(disk)"> · 空间偏低</template>
                </span>
              </div>
              <div
                v-if="disk.totalBytes && disk.usableBytes !== null"
                aria-hidden="true"
                class="maintenance-capacity"
                :class="{ 'is-low': storageWarn(disk) }"
              >
                <span :style="{ width: storagePercentage(disk) + '%' }" />
              </div>
            </div>
          </section>
        </div>
        <section class="maintenance-card">
          <header class="maintenance-chart-header">
            <h2><Activity :size="18" /> 答案保存与交卷</h2>
            <div class="maintenance-segments" role="group" aria-label="请求图表时间范围">
              <button
                type="button"
                :aria-pressed="trafficWindow === 'recent'"
                @click="trafficWindow = 'recent'"
              >
                近 15 分钟
              </button>
              <button
                type="button"
                :aria-pressed="trafficWindow === 'daily'"
                @click="trafficWindow = 'daily'"
              >
                近 24 小时
              </button>
            </div>
          </header>
          <p class="maintenance-note">
            按请求统计，不是人数；耗时
            {{ runtime.answers.slowThresholdMs }} 毫秒及以上计为慢请求。服务器从
            {{ dateTime(runtime.answers.startedAt) }} 开始计数，重启后重新统计。
          </p>
          <div
            v-if="tab === 'runtime' && hasTraffic && windowAnswers"
            class="maintenance-chart-grid"
          >
            <section class="maintenance-plot">
              <h3>请求走势</h3>
              <p class="maintenance-note">
                {{ trafficWindow === 'recent' ? '每分钟' : '每小时' }}汇总；未采集时段不绘制。
              </p>
              <MaintenanceChart
                v-if="trafficOptions"
                :option="trafficOptions"
                :description="`${windowLabel}保存答案 ${windowAnswers.save.total} 次、交卷 ${windowAnswers.submit.total} 次的走势`"
              />
            </section>
            <section class="maintenance-plot">
              <h3>请求异常</h3>
              <p class="maintenance-note">慢请求按耗时统计，可与其他异常重叠。</p>
              <MaintenanceChart
                v-if="issueOptions"
                :option="issueOptions"
                :description="`${windowLabel}的服务端错误、状态冲突、拒绝和慢请求对比，准确数值见下方表格`"
              />
            </section>
            <div class="maintenance-plot-key">
              <span><i class="is-save" />保存答案</span>
              <span><i class="is-submit" />交卷</span>
            </div>
          </div>
          <p v-else-if="!hasTraffic" class="maintenance-chart-empty">
            {{ windowLabel }}暂无保存或交卷请求。
          </p>
          <el-table :data="answerRows" aria-label="保存和交卷请求统计">
            <el-table-column prop="period" label="时间范围" min-width="112" />
            <el-table-column prop="label" label="操作" min-width="104" />
            <el-table-column prop="total" label="请求数" min-width="86" align="right" />
            <el-table-column prop="errors" label="服务端错误" min-width="104" align="right" />
            <el-table-column prop="conflicts" label="状态冲突" min-width="98" align="right" />
            <el-table-column prop="rejected" label="其他拒绝" min-width="98" align="right" />
            <el-table-column prop="slow" label="慢请求" min-width="86" align="right" />
          </el-table>
        </section>
      </template>
    </el-tab-pane>
    <el-tab-pane label="操作记录" name="operations" lazy>
      <div class="maintenance-toolbar">
        <div class="maintenance-filters">
          <el-select v-model="category" aria-label="操作类型" style="width: 150px">
            <el-option
              v-for="item in categories"
              :key="item.key"
              :label="item.label"
              :value="item.key"
            />
          </el-select>
          <el-select v-model="days" aria-label="时间范围" style="width: 126px">
            <el-option
              v-for="option in [7, 30, 90]"
              :key="option"
              :label="`近 ${option} 天`"
              :value="option"
            />
          </el-select>
        </div>
        <el-button :loading="operationsLoading" :icon="RefreshCw" @click="refreshOperations"
          >刷新记录</el-button
        >
      </div>
      <el-alert
        v-if="operationsError"
        class="maintenance-alert"
        type="warning"
        :closable="false"
        title="暂时无法读取操作记录，请刷新重试。"
        show-icon
      />
      <section v-if="operationDays" class="maintenance-card">
        <div class="maintenance-chart-header">
          <h2><BarChart3 :size="18" /> 操作频次</h2>
          <strong class="maintenance-count">{{ operationTotal }} 次</strong>
        </div>
        <p class="maintenance-note">
          按北京时间自然日汇总，包含今天；统计当前筛选范围内的全部记录，不限于当前页。
        </p>
        <MaintenanceChart
          v-if="tab === 'operations' && operationTotal && operationOptions"
          class="maintenance-operation-chart"
          :option="operationOptions"
          :description="`近 ${days} 天符合筛选条件的已完成操作，共 ${operationTotal} 次`"
        />
        <p v-else-if="!operationTotal" class="maintenance-chart-empty">
          所选范围内暂无可统计的操作。
        </p>
      </section>
      <section class="maintenance-card">
        <p class="maintenance-note">
          只记录已完成的关键操作。历史记录可能没有完整的影响范围；不展示口令、学生身份或关怀档案。
        </p>
        <el-table
          v-loading="operationsLoading"
          :data="operations?.rows ?? []"
          row-key="id"
          :empty-text="
            operationsLoading
              ? '正在读取记录…'
              : operationsError
                ? '读取失败'
                : '所选范围内没有操作记录'
          "
        >
          <el-table-column label="时间（北京）" min-width="152">
            <template #default="{ row }">{{ dateTime(row.occurredAt) }}</template>
          </el-table-column>
          <el-table-column label="操作人" min-width="106" show-overflow-tooltip>
            <template #default="{ row }">{{ row.actor || '系统' }}</template>
          </el-table-column>
          <el-table-column prop="action" label="操作" min-width="166" />
          <el-table-column prop="target" label="对象" min-width="128" show-overflow-tooltip />
          <el-table-column label="影响范围" min-width="200">
            <template #default="{ row }">
              <div v-if="row.previousClasses.length">
                原班级：{{ row.previousClasses.join('、') }}<br />
                当前班级：{{ row.affectedClasses.join('、') || '无' }}
              </div>
              <span v-else>{{ row.affectedClasses.join('、') || '—' }}</span>
              <span v-if="row.affectedCount !== null"> · {{ row.affectedCount }} 名学生</span>
            </template>
          </el-table-column>
          <el-table-column label="结果" width="76">
            <template #default><span class="maintenance-done">成功</span></template>
          </el-table-column>
        </el-table>
        <div class="maintenance-pagination">
          <span>第 {{ cursors.length }} 页</span>
          <el-button :disabled="cursors.length === 1 || operationsLoading" @click="previousPage"
            >上一页</el-button
          >
          <el-button :disabled="!operations?.nextBeforeId || operationsLoading" @click="nextPage"
            >下一页</el-button
          >
        </div>
      </section>
    </el-tab-pane>
  </el-tabs>
</template>

<style scoped>
.maintenance-toolbar,
.maintenance-storage-line,
.maintenance-pagination,
.maintenance-filters {
  display: flex;
  align-items: center;
  gap: 10px;
}
.maintenance-toolbar,
.maintenance-storage-line {
  justify-content: space-between;
}
.maintenance-capacity {
  height: 6px;
  margin-top: 7px;
  border-radius: 5px;
  background: #e3ece4;
  overflow: hidden;
}
.maintenance-capacity > span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: #56806e;
}
.maintenance-capacity.is-low > span {
  background: #a06344;
}
.maintenance-chart-header {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  align-items: center;
  margin-bottom: 10px;
}
.maintenance-chart-header h2 {
  margin: 0;
}
.maintenance-segments {
  display: inline-flex;
  gap: 2px;
  border: 1px solid #dae5da;
  border-radius: 9px;
  background: #f1f6f2;
  padding: 3px;
}
.maintenance-segments button {
  border: 0;
  background: transparent;
  color: #50645a;
  font: inherit;
  font-size: 13px;
  padding: 6px 10px;
  border-radius: 6px;
  cursor: pointer;
}
.maintenance-segments button[aria-pressed='true'] {
  background: #fff;
  color: #244d40;
  box-shadow: 0 1px 4px #244d4020;
  font-weight: 650;
}
.maintenance-chart-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 14px;
  margin: 0 0 18px;
}
.maintenance-plot {
  border: 1px solid #e1eae1;
  background: #fbfdfb;
  border-radius: 12px;
  padding: 14px 12px 8px;
  min-width: 0;
  --assessment-chart-height: 182px;
}
.maintenance-plot h3 {
  margin: 0 0 3px;
  font-size: 15px;
  color: #24362e;
}
.maintenance-plot-key {
  grid-column: 1 / -1;
  justify-self: center;
  display: flex;
  gap: 16px;
  color: #50645a;
  font-size: 12px;
}
.maintenance-plot-key i {
  display: inline-block;
  margin-right: 5px;
  width: 9px;
  height: 9px;
  background: #2c6555;
  border-radius: 50%;
}
.maintenance-plot-key i.is-submit {
  background: #587889;
  border-radius: 2px;
  transform: rotate(45deg);
}
.maintenance-card .maintenance-chart-empty {
  padding: 13px 15px;
  background: #f3f7f3;
  border-radius: 9px;
  color: #53695e;
  font-size: 13px;
  margin: 0 0 14px;
}
.maintenance-operation-chart {
  --assessment-chart-height: 180px;
}
.maintenance-count {
  color: #784c39;
  white-space: nowrap;
}
@media (max-width: 1080px) {
  .maintenance-chart-grid {
    grid-template-columns: 1fr;
  }
}
.maintenance-toolbar {
  margin: 2px 0 16px;
}
.maintenance-toolbar > span,
.maintenance-note {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.maintenance-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}
.maintenance-card {
  padding: 18px 20px;
  margin-bottom: 14px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 16px;
  background: var(--el-bg-color);
  min-width: 0;
}
.maintenance-card h2 {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 17px;
  margin: 0 0 12px;
}
.maintenance-card p {
  margin: 6px 0;
  line-height: 1.65;
}
.maintenance-card .maintenance-note {
  margin: 0 0 12px;
}
.maintenance-storage-line {
  margin-top: 10px;
  font-size: 13px;
}
.maintenance-status {
  font-weight: 650;
  color: var(--el-color-primary);
}
.is-attention {
  color: #85511f;
  font-weight: 650;
}
.maintenance-alert {
  margin-bottom: 12px;
}
.maintenance-pagination {
  justify-content: flex-end;
  margin-top: 12px;
  font-size: 13px;
}
.maintenance-pagination .el-button {
  margin-left: 0;
}
.maintenance-done {
  font-weight: 600;
  color: var(--el-color-primary);
}
</style>
