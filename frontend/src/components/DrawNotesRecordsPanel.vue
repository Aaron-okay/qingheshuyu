<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { Flag, History, RefreshCw } from 'lucide-vue-next';
import { request } from '../api';
import { appState } from '../store';
import { dateString, dateTime } from '../utils';
import type { DrawNoteEvent, DrawNoteEventType, DrawNotePage, DrawNoteSummary } from '../types';
import EmptyState from './EmptyState.vue';

const router = useRouter();
const mode = ref<'events' | 'marked'>('events');
const today = dateString();
const range = ref<[string, string]>([today, today]);
const classId = ref('');
const keyword = ref('');
const page = ref(1);
const pageSize = 20;
const total = ref(0);
const rows = ref<DrawNoteSummary[]>([]);
const loading = ref(false);
const loadError = ref('');
const historyOpen = ref(false);
const historyStudent = ref<DrawNoteSummary | null>(null);
const history = ref<DrawNoteEvent[]>([]);
const historyLoading = ref(false);
const historyError = ref('');
let queryRevision = 0;
let historyQueryRevision = 0;
let keywordTimer: ReturnType<typeof setTimeout> | undefined;

const classes = computed(() => appState.catalogs.classes);
const heading = computed(() =>
  mode.value === 'marked'
    ? '当前仍有标记'
    : range.value[0] === today && range.value[1] === today
      ? '今日标注'
      : '日期内的标注',
);
const hasFilter = computed(() => !!classId.value || !!keyword.value.trim());

function eventLabel(eventType: DrawNoteEventType) {
  return {
    marked: '添加标记',
    unmarked: '取消标记',
    updated: '更新备注',
    imported: '已有标注',
    current: '当前标注',
  }[eventType];
}

async function load() {
  const requestRevision = ++queryRevision;
  loading.value = true;
  loadError.value = '';
  const query = new URLSearchParams({
    mode: mode.value,
    page: String(page.value),
    pageSize: String(pageSize),
  });
  if (mode.value === 'events') {
    query.set('start', range.value[0]);
    query.set('end', range.value[1]);
  }
  if (classId.value) query.set('classId', classId.value);
  if (keyword.value.trim()) query.set('keyword', keyword.value.trim());
  try {
    const response = await request<DrawNotePage>(`/draw-notes?${query}`);
    if (requestRevision !== queryRevision) return;
    rows.value = response.items;
    total.value = response.total;
    const lastPage = Math.max(1, Math.ceil(response.total / pageSize));
    if (page.value > lastPage) {
      page.value = lastPage;
      await load();
    }
  } catch (error) {
    if (requestRevision !== queryRevision) return;
    rows.value = [];
    total.value = 0;
    loadError.value = error instanceof Error ? error.message : '标注记录加载失败，请稍后重试';
  } finally {
    if (requestRevision === queryRevision) loading.value = false;
  }
}

function search() {
  clearTimeout(keywordTimer);
  page.value = 1;
  void load();
}

function changePage(nextPage: number) {
  page.value = nextPage;
  void load();
}

function viewSeat(row: DrawNoteSummary) {
  void router.push({
    path: `/classroom/${row.lesson_id}`,
    query: {
      studentId: row.lesson_student_id,
      ...(row.draw_result_id ? { drawResultId: row.draw_result_id } : {}),
    },
  });
}

async function loadHistory() {
  const student = historyStudent.value;
  if (!student?.draw_result_id) return;
  const requestRevision = ++historyQueryRevision;
  historyLoading.value = true;
  historyError.value = '';
  try {
    const response = await request<DrawNoteEvent[]>(
      `/lessons/${student.lesson_id}/draw-results/${student.draw_result_id}/note-history`,
    );
    if (requestRevision !== historyQueryRevision) return;
    history.value = response;
  } catch (error) {
    if (requestRevision !== historyQueryRevision) return;
    historyError.value = error instanceof Error ? error.message : '标注历史加载失败';
  } finally {
    if (requestRevision === historyQueryRevision) historyLoading.value = false;
  }
}

function openHistory(row: DrawNoteSummary) {
  historyStudent.value = row;
  history.value = [];
  historyOpen.value = true;
  void loadHistory();
}

watch([mode, classId, range], search);
watch(keyword, () => {
  if (!keyword.value.trim()) {
    search();
    return;
  }
  clearTimeout(keywordTimer);
  // 筛选改变后立即让旧查询失效，避免旧结果在等待搜索时回填。
  queryRevision += 1;
  loading.value = true;
  loadError.value = '';
  keywordTimer = setTimeout(search, 300);
});
watch(historyOpen, (open) => {
  if (!open) {
    historyQueryRevision += 1;
    historyLoading.value = false;
  }
});
onMounted(load);
onBeforeUnmount(() => {
  clearTimeout(keywordTimer);
  queryRevision += 1;
  historyQueryRevision += 1;
});
</script>

<template>
  <section class="draw-notes-records">
    <div class="panel notes-filter-panel">
      <div class="notes-mode-bar">
        <div class="notes-mode-switch" role="group" aria-label="标注筛选方式">
          <button
            :class="{ active: mode === 'events' }"
            :aria-pressed="mode === 'events'"
            @click="mode = 'events'"
          >
            日期内的标注
          </button>
          <button
            :class="{ active: mode === 'marked' }"
            :aria-pressed="mode === 'marked'"
            @click="mode = 'marked'"
          >
            当前仍有标记
          </button>
        </div>
        <span class="notes-private-hint"><Flag :size="15" />教师端提醒 · 学生投屏隐藏</span>
      </div>
      <div class="notes-filters">
        <el-date-picker
          v-if="mode === 'events'"
          v-model="range"
          type="daterange"
          value-format="YYYY-MM-DD"
          start-placeholder="开始日期"
          end-placeholder="结束日期"
          :clearable="false"
          :show-confirm="false"
          aria-label="标注日期范围"
        />
        <el-select
          v-model="classId"
          clearable
          filterable
          placeholder="全部班级"
          aria-label="标注班级"
        >
          <el-option
            v-for="schoolClass in classes"
            :key="schoolClass.id"
            :value="schoolClass.id"
            :label="schoolClass.name"
          />
        </el-select>
        <el-input
          v-model="keyword"
          clearable
          maxlength="100"
          placeholder="学生姓名 / 答题编号"
          aria-label="搜索标注学生"
          @keyup.enter="search"
        />
      </div>
      <p class="notes-query-hint">
        {{
          mode === 'marked'
            ? '显示所有日期尚未解除的标记，可按班级和学生查找。'
            : '按实际标注时间查询，取消标记后，发生过的事情仍保留在这里。'
        }}
      </p>
    </div>

    <section class="panel notes-results" :aria-busy="loading">
      <div class="panel-heading">
        <div>
          <h2>{{ heading }}</h2>
          <p>{{ total }} {{ mode === 'marked' ? '条当前标记' : '条标注记录' }}</p>
        </div>
        <el-button :disabled="loading" @click="load"><RefreshCw :size="15" />刷新</el-button>
      </div>
      <div v-if="loadError" class="notes-error" role="alert">
        <p>{{ loadError }}</p>
        <el-button @click="load">重试</el-button>
      </div>
      <div v-else v-loading="loading" class="notes-table-area">
        <el-table v-if="rows.length || loading" :data="rows" empty-text="正在加载标注记录">
          <el-table-column label="标注时间" width="156"
            ><template #default="{ row }"
              ><span class="notes-timestamp">{{ dateTime(row.occurred_at) }}</span
              ><small class="notes-secondary">{{ row.actor_name }}</small></template
            ></el-table-column
          >
          <el-table-column label="学生 / 班级" min-width="180"
            ><template #default="{ row }"
              ><strong>{{ row.name }}</strong
              ><small class="notes-secondary"
                >{{ row.class_name }} · {{ row.seat_label || '未安排座位' }}</small
              ><small class="notes-secondary">答题编号 {{ row.student_no }}</small></template
            ></el-table-column
          >
          <el-table-column label="对应课堂" min-width="142"
            ><template #default="{ row }"
              >{{ row.course_name
              }}<small class="notes-secondary">{{ row.lesson_date }}</small></template
            ></el-table-column
          >
          <el-table-column label="标注事项" min-width="210"
            ><template #default="{ row }"
              ><span class="notes-event-label">{{ eventLabel(row.event_type) }}</span>
              <p class="notes-content">{{ row.note || '未填写备注' }}</p></template
            ></el-table-column
          >
          <el-table-column label="当前状态" width="105"
            ><template #default="{ row }"
              ><span class="notes-status" :class="{ marked: row.current_marked }">{{
                row.current_marked ? '需要关注' : '已解除'
              }}</span></template
            ></el-table-column
          >
          <el-table-column label="操作" width="162"
            ><template #default="{ row }"
              ><el-button link type="primary" @click="viewSeat(row)">查看座位 / 修改</el-button
              ><el-button link :disabled="!row.draw_result_id" @click="openHistory(row)"
                ><History :size="14" />标注历史</el-button
              ></template
            ></el-table-column
          >
        </el-table>
        <EmptyState
          v-else
          :title="mode === 'marked' ? '当前没有待关注的标记' : '这个日期范围还没有标注'"
          :description="
            hasFilter
              ? '试试其他班级，或清空学生搜索。'
              : mode === 'marked'
                ? '取消后的记录仍可在“日期内的标注”中查看。'
                : '在课堂抽答中为学生添加标记或备注后，会汇总到这里。'
          "
        />
      </div>
      <div v-if="!loadError && total > 0" class="notes-pagination">
        <el-pagination
          :current-page="page"
          :page-size="pageSize"
          :total="total"
          :disabled="loading"
          layout="total, prev, pager, next"
          @current-change="changePage"
        />
      </div>
    </section>

    <el-dialog v-model="historyOpen" title="标注历史" width="700">
      <template v-if="historyStudent">
        <div class="notes-history-heading">
          <strong>{{ historyStudent.name }}</strong
          ><span
            >{{ historyStudent.class_name }} · {{ historyStudent.course_name }} ·
            {{ historyStudent.lesson_date }}</span
          >
        </div>
        <div v-if="historyError" class="notes-error" role="alert">
          <p>{{ historyError }}</p>
          <el-button @click="loadHistory">重试</el-button>
        </div>
        <div v-else v-loading="historyLoading" class="notes-history-list">
          <article v-for="event in history" :key="event.id" class="notes-history-entry">
            <div class="notes-history-meta">
              <span class="notes-event-label">{{ eventLabel(event.event_type) }}</span
              ><span class="notes-status" :class="{ marked: event.marked }">{{
                event.marked ? '当时有标记' : '当时无标记'
              }}</span>
            </div>
            <small class="notes-secondary"
              >{{ dateTime(event.occurred_at) }} · {{ event.actor_name }} · 第
              {{ event.revision }} 次修订</small
            >
            <p class="notes-content">{{ event.note || '当次未填写备注' }}</p>
          </article>
          <EmptyState v-if="!historyLoading && !history.length" title="暂无标注历史" />
        </div>
      </template>
      <template #footer><el-button @click="historyOpen = false">关闭</el-button></template>
    </el-dialog>
  </section>
</template>

<style scoped>
.draw-notes-records {
  display: grid;
  gap: 18px;
}
.notes-filter-panel {
  padding-bottom: 16px;
}
.notes-mode-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 18px;
}
.notes-mode-switch {
  display: flex;
  gap: 5px;
  padding: 5px;
  border-radius: 12px;
  background: var(--surface-subtle);
}
.notes-mode-switch button {
  padding: 9px 16px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: var(--muted);
  font-weight: 700;
  cursor: pointer;
}
.notes-mode-switch button.active {
  background: var(--brand);
  color: #fff;
}
.notes-private-hint {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  color: var(--muted);
}
.notes-filters {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.notes-filters :deep(.el-date-editor) {
  flex: 0 0 285px;
}
.notes-filters :deep(.el-select) {
  width: 200px;
}
.notes-filters :deep(.el-input) {
  max-width: 245px;
}
.notes-filters :deep(.el-select .el-input) {
  max-width: none;
}
.notes-query-hint {
  margin: 13px 0 0;
  color: var(--muted);
  font-size: 12px;
  line-height: 1.7;
}
.notes-results .panel-heading h2 {
  margin: 0;
  font-size: 23px;
}
.notes-results .panel-heading p {
  color: var(--muted);
}
.notes-results .panel-heading .el-button {
  gap: 7px;
}
.notes-table-area {
  min-height: 220px;
}
.notes-secondary {
  display: block;
  margin-top: 5px;
  color: var(--muted);
  font-size: 12px;
  line-height: 1.6;
}
.notes-timestamp {
  font-size: 12px;
}
.notes-content {
  margin: 6px 0 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.7;
}
.notes-event-label {
  font-size: 12px;
  font-weight: 700;
  color: var(--ink);
}
.notes-status {
  display: inline-block;
  padding: 4px 9px;
  border-radius: 7px;
  background: var(--surface-subtle);
  color: var(--muted);
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}
.notes-status.marked {
  background: #eee5fa;
  color: #694396;
}
.notes-results :deep(.el-table .el-button) {
  margin-left: 0;
  gap: 5px;
}
.notes-results :deep(.el-table .cell) {
  padding-top: 5px;
  padding-bottom: 5px;
}
.notes-pagination {
  display: flex;
  justify-content: flex-end;
  margin-top: 18px;
}
.notes-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  min-height: 150px;
  padding: 18px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--surface-subtle);
}
.notes-history-heading {
  display: grid;
  gap: 6px;
  padding-bottom: 18px;
}
.notes-history-heading strong {
  font-size: 20px;
  color: var(--ink);
}
.notes-history-heading span {
  color: var(--muted);
  font-size: 13px;
}
.notes-history-list {
  min-height: 180px;
}
.notes-history-entry {
  border-left: 3px solid #c5ade5;
  padding: 1px 15px 16px;
  margin: 0 0 18px;
}
.notes-history-entry + .notes-history-entry {
  border-top: 1px solid var(--border-light);
  padding-top: 16px;
}
.notes-history-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
}
</style>
