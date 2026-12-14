<script setup lang="ts">
import { ref, computed, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { termClasses } from '../store';
import { request } from '../api';
import type { BankQuestion } from '../assessment/managementTypes';
const props = defineProps<{ selected: BankQuestion[] }>();
type Grant = {
  question_id: string;
  chapter: string;
  knowledge: string;
  prompt: string;
  opens_at: string;
  closes_at: string;
  state: string;
};
type Row = {
  id: string;
  name: string;
  sessions: number;
  total: number;
  correct: number;
  weak: string;
};
const open = ref(false),
  classes = ref<string[]>([]),
  room = ref(''),
  start = ref<Date>(),
  end = ref<Date>(),
  busy = ref(false),
  loading = ref(false),
  error = ref('');
const overview = ref<{ grants: Grant[]; students: Row[] }>();
const summary = computed(() => overview.value?.students.filter((s) => +s.sessions > 0).length ?? 0);
const grades = computed(() =>
  Array.from(new Set(termClasses.value.map((c) => c.grade).filter(Boolean))),
);
const endpoint = '/assessment/independent-study';
let sequence = 0;
async function refresh() {
  const id = room.value,
    seq = ++sequence;
  overview.value = undefined;
  error.value = '';
  if (!id || !open.value) return;
  loading.value = true;
  try {
    const data = await request<NonNullable<typeof overview.value>>(endpoint + '/' + id);
    if (seq === sequence) overview.value = data;
  } catch (e) {
    if (seq === sequence) error.value = e instanceof Error ? e.message : '无法加载';
  } finally {
    if (seq === sequence) loading.value = false;
  }
}
watch(room, refresh);
function show() {
  classes.value = [];
  start.value = undefined;
  end.value = new Date(Date.now() + 30 * 86400000);
  open.value = true;
  if (room.value === termClasses.value[0]?.id) void refresh();
  else room.value = termClasses.value[0]?.id || '';
}
async function grant() {
  const items = props.selected.map(({ id, revision }) => ({ id, revision })),
    ids = [...classes.value];
  if (!items.length || !ids.length || !end.value) return;
  const body = {
    classes: ids,
    questions: items,
    opensAt: start.value || null,
    closesAt: end.value,
  };
  try {
    await ElMessageBox.confirm(
      '向 ' +
        ids.length +
        ' 个班开放 ' +
        items.length +
        ' 道题，截止 ' +
        end.value.toLocaleString() +
        '。已有授权将更新时间，交卷后可看答案和解析。',
      '确认开放自主练习',
      { confirmButtonText: '确认开放', cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  busy.value = true;
  try {
    await request(endpoint, 'POST', body);
    ElMessage.success('授权已保存');
    if (room.value !== ids[0]) room.value = ids[0];
    else await refresh();
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '授权未确认');
  } finally {
    busy.value = false;
  }
}
async function revoke(item: Grant) {
  const id = room.value;
  try {
    await ElMessageBox.confirm(
      '只撤销此班的新抽题授权，已开始的练习和原有历史题源不受影响。',
      '撤销授权',
      { confirmButtonText: '撤销', cancelButtonText: '返回' },
    );
  } catch {
    return;
  }
  busy.value = true;
  try {
    await request(endpoint + '/' + id + '/' + item.question_id, 'DELETE');
    await refresh();
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '请刷新核对');
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <el-button type="primary" plain @click="show">自主学习 · 授权与分析</el-button>
  <el-drawer
    v-model="open"
    title="自主学习 · 题源与班级"
    size="min(820px,96vw)"
    append-to-body
    destroy-on-close
  >
    <section class="access">
      <div class="grant">
        <h3>开放已选题目 · {{ selected.length }} 题</h3>
        <p>
          请在「我的题库」按科目、章节或知识点筛选后勾选。仅支持单选、判断和排序。考试卷和考试草稿关联的题目会被隔离，修改题目后需重新授权。
        </p>
        <el-select
          v-model="classes"
          multiple
          filterable
          collapse-tags
          placeholder="选择可练习的班级"
          aria-label="开放班级"
        >
          <el-option v-for="c in termClasses" :key="c.id" :label="c.name" :value="c.id" />
        </el-select>
        <div class="row">
          <el-button
            v-for="g in grades"
            :key="String(g)"
            size="small"
            @click="classes = termClasses.filter((c) => c.grade === g).map((c) => c.id)"
            >选中{{ g }}</el-button
          >
        </div>
        <div class="row">
          <el-date-picker
            type="datetime"
            v-model="start"
            placeholder="开始：立即开放"
          /><el-date-picker type="datetime" v-model="end" placeholder="结束时间" /><el-button
            type="primary"
            :disabled="!classes.length || !selected.length || !end"
            :loading="busy"
            @click="grant"
            >开放练习</el-button
          >
        </div>
      </div>
      <div class="row">
        <strong>查看班级</strong
        ><el-select style="width: 220px" v-model="room" aria-label="查看班级"
          ><el-option
            v-for="c in termClasses"
            :key="c.id"
            :label="c.name"
            :value="c.id" /></el-select
        ><el-button @click="refresh" :loading="loading">刷新</el-button>
      </div>
      <p v-if="error" role="alert">{{ error }}</p>
      <template v-if="overview">
        <h3>近 7 天自主学习 · {{ summary }} / {{ overview.students.length }} 人参与</h3>
        <p>仅统计入班后提交的自主练习，未答计入总题数，不计入正式成绩。</p>
        <el-table :data="overview.students" max-height="270" empty-text="暂无学生">
          <el-table-column prop="name" label="学生" /><el-table-column
            prop="sessions"
            label="练习次数"
          /><el-table-column prop="total" label="题数" />
          <el-table-column label="易错知识点（次数）" min-width="150"
            ><template #default="{ row }">{{ row.weak || '—' }}</template></el-table-column
          >
          <el-table-column label="正确率"
            ><template #default="{ row }">{{
              +row.total ? Math.round((row.correct * 100) / row.total) + '%' : '—'
            }}</template></el-table-column
          ></el-table
        >
        <h3>我的授权 · {{ overview.grants.length }} 题</h3>
        <el-table :data="overview.grants" max-height="300" empty-text="本班暂无授权">
          <el-table-column prop="prompt" label="题目" min-width="140" show-overflow-tooltip />
          <el-table-column prop="state" label="状态" width="105" />
          <el-table-column label="开放时段" width="190"
            ><template #default="{ row }"
              >{{ new Date(row.opens_at).toLocaleString() }} 至
              {{ new Date(row.closes_at).toLocaleString() }}</template
            ></el-table-column
          >
          <el-table-column width="72"
            ><template #default="{ row }"
              ><el-button link type="danger" :disabled="busy" @click="revoke(row)"
                >撤销</el-button
              ></template
            ></el-table-column
          >
        </el-table>
      </template>
    </section>
  </el-drawer>
</template>
<style scoped>
.access {
  color: #23464d;
  font-size: 14px;
  line-height: 1.65;
}
.grant {
  background: #eff7f5;
  border-radius: 18px;
  padding: 18px;
}
.access p {
  color: #526a70;
  margin: 6px 0 12px;
}
.row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin: 12px 0;
}
.access h3 {
  margin: 18px 0 6px;
}
.grant h3 {
  margin: 0;
}
</style>
