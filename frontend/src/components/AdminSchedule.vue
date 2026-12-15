<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessageBox } from 'element-plus';
import { appState, termClasses, termPeriods, selectedTerm } from '../store';
import { request, runAction, downloadFile } from '../api';
import { feedback } from '../uiFeedback';
import AddTimetableEntryDialog from './AddTimetableEntryDialog.vue';
import type { Lesson } from '../types';
import type { Planning, PlanRow, Draft, Policy } from '../planning';
const props = defineProps<{
  plan: Planning;
  week: number;
  daysOff: Record<string, string>;
  lessons: Lesson[];
}>();
const emit = defineEmits<{ saved: []; draft: [value: Draft]; mode: [value: Policy] }>();
const open = ref(false),
  adding = ref(false),
  busy = ref(false),
  error = ref(''),
  upload = ref<HTMLInputElement>(),
  choice = ref<Policy>('mixed');
const modes = { mixed: '混合排课', central: '统一排课', teacher: '自主排课' };
const hints = {
  mixed: '管理员和教师均可排课，教师仅能安排本人课程。',
  central: '仅管理员可排课、导入和调课。教师仍可查看课表和上课。',
  teacher: '由教师自行新增和导入课表，管理员可协调已有课次。',
};
const seed = ref<{ weekday: number; periodNo: number; lesson?: Lesson }>();
const summary = ref<{
  confirmation: string;
  summary: { created: number; preserved: number; skippedDaysOff: number; skippedPastRows: number };
}>();
const path = computed(() => '/timetable/planning/' + appState.termId);
const rows = computed(() => props.plan.draft.rows);
const allowed = computed(
  () => props.plan.mode !== 'teacher' && selectedTerm.value?.status === 'active',
);
watch(
  () => props.plan.mode,
  (m) => (choice.value = m),
  { immediate: true },
);
watch(
  () => props.plan.draft.version,
  () => (summary.value = undefined),
);
function start(value?: typeof seed.value) {
  if (busy.value) return;
  open.value = true;
  seed.value = value;
  adding.value = true;
}
const exchange = ref<Lesson[]>(),
  reason = ref('');
function swap(first: Lesson, second: Lesson) {
  reason.value = '';
  exchange.value = [first, second];
}
defineExpose({ start, swap });
async function submitSwap() {
  if (!exchange.value || !reason.value.trim() || busy.value) return;
  const [one, two] = exchange.value;
  busy.value = true;
  if (
    await runAction(
      () =>
        request(path.value + '/swap', 'POST', {
          first: one.id,
          second: two.id,
          firstVersion: one.version,
          secondVersion: two.version,
          reason: reason.value,
        }),
      '已交换时间与地点',
    )
  ) {
    exchange.value = undefined;
    emit('saved');
  }
  busy.value = false;
}
async function task(fn: () => Promise<void>) {
  if (busy.value) return false;
  error.value = '';
  busy.value = true;
  try {
    await fn();
    return true;
  } catch (e) {
    error.value = e instanceof Error ? e.message : '请求失败，请重试';
    feedback.error(error.value);
    return false;
  } finally {
    busy.value = false;
  }
}
async function confirm(text: string) {
  return ElMessageBox.confirm(text, '学期排课', {
    confirmButtonText: '确认',
    cancelButtonText: '返回',
    type: 'warning',
  }).then(
    () => true,
    () => false,
  );
}
async function applyMode() {
  const mode = choice.value;
  if (!(await confirm('将本学期切换为' + modes[mode] + '。' + hints[mode]))) return;
  await task(async () => {
    await request(path.value, 'POST', { action: 'mode', mode });
    emit('mode', mode);
    summary.value = undefined;
    feedback.success('本学期排课权限已更新');
  });
}
async function store(next: PlanRow[]) {
  const draft = await request<Draft>(path.value, 'POST', {
    action: 'save',
    version: props.plan.draft.version,
    rows: next,
  });
  summary.value = undefined;
  emit('draft', draft);
}
const append = (row: PlanRow) => task(() => store([...rows.value, row]));
function templateFile() {
  return runAction(() =>
    downloadFile('/imports/template/timetable?termId=' + appState.termId, '全校排课模板.xlsx'),
  );
}
async function importFile(event: Event) {
  const input = event.target as HTMLInputElement,
    file = input.files?.[0];
  input.value = '';
  if (!file) return;
  const url = path.value;
  await task(async () => {
    if (file.size > 5242880 || !file.name.toLowerCase().endsWith('.xlsx'))
      throw Error('请选择不超过 5 MB 的 xlsx 文件');
    const data = new FormData();
    data.append('file', file);
    data.append('kind', 'timetable');
    const list = await request<PlanRow[]>('/imports/preview', 'POST', data);
    if (!list.length || list.some((r) => !r.teacherUsername))
      throw Error('每行都需要教师账号，请使用管理员模板');
    if (path.value !== url) throw Error('学期已切换，请重新选择文件');
    await store([
      ...rows.value,
      ...list.map(
        ({
          teacherUsername,
          classCode,
          courseCode,
          roomCode,
          weekday,
          periodNo,
          startWeek,
          endWeek,
          weekPattern,
        }) => ({
          teacherUsername,
          classCode,
          courseCode,
          roomCode,
          weekday,
          periodNo,
          startWeek,
          endWeek,
          weekPattern,
        }),
      ),
    ]);
    feedback.success('已加入草稿，尚未发布');
  });
}
async function check() {
  summary.value = undefined;
  await task(async () => {
    summary.value = await request<NonNullable<typeof summary.value>>(path.value, 'POST', {
      action: 'preview',
      version: props.plan.draft.version,
    });
  });
}
async function publish() {
  const v = props.plan.draft.version,
    preview = summary.value;
  if (
    !preview ||
    !(await confirm(
      '向正式课表新增 ' + preview.summary.created + ' 节课，发布后教师可见。不会替换现有课表。',
    ))
  )
    return;
  await task(async () => {
    await request(path.value, 'POST', {
      action: 'publish',
      version: v,
      confirmation: preview.confirmation,
    });
    summary.value = undefined;
    open.value = false;
    emit('saved');
    feedback.success('学期课表已发布');
  });
}
function label(list: { code: string; name: string }[], code: string) {
  return list.find((i) => i.code === code)?.name || code;
}
</script>
<template>
  <el-button type="primary" @click="open = true"
    >学期排课{{ rows.length ? ' · ' + rows.length : '' }}</el-button
  >
  <el-drawer
    v-model="open"
    title="学期排课"
    size="min(1080px, 96vw)"
    :close-on-click-modal="!busy"
    :show-close="!busy"
    :close-on-press-escape="!busy"
    append-to-body
  >
    <section class="work" v-loading="busy">
      <strong>{{ selectedTerm?.name }} · 排课权限</strong>
      <div class="tools">
        <el-radio-group v-model="choice" :disabled="selectedTerm?.status !== 'active'"
          ><el-radio-button v-for="(name, key) in modes" :key="key" :value="key">{{
            name
          }}</el-radio-button></el-radio-group
        >
        <el-button v-if="choice !== plan.mode" @click="applyMode">应用权限</el-button>
      </div>
      <p>{{ hints[choice] }}</p>
      <div class="tools">
        <strong>我的云端草稿 · {{ rows.length }} 条</strong>
        <el-button type="primary" :disabled="!allowed || !termPeriods.length" @click="start()"
          >新增排课</el-button
        >
        <el-button :disabled="!allowed" @click="upload?.click()">导入全校课表</el-button>
        <input hidden ref="upload" type="file" accept=".xlsx" @change="importFile" />
        <el-button :disabled="!allowed" @click="templateFile">下载模板</el-button>
      </div>
      <p>
        草稿仅自己可见，不影响正式课表。仅可选择已分配该班级的在职教师。发布时跳过停课日与过去时间。
      </p>
      <el-alert v-if="error" type="error" :title="error" :closable="false" />
      <el-table :data="rows" max-height="400" empty-text="暂无草稿，可新增排课或导入 Excel">
        <el-table-column type="index" width="46" />
        <el-table-column label="班级 / 学科" min-width="130"
          ><template #default="{ row }"
            >{{ label(termClasses, row.classCode) }} ·
            {{ label(appState.catalogs.courses, row.courseCode) }}</template
          ></el-table-column
        >
        <el-table-column label="任课教师"
          ><template #default="{ row }">{{
            plan.teachers.find((t) => t.username === row.teacherUsername)?.display_name ||
            row.teacherUsername
          }}</template></el-table-column
        >
        <el-table-column label="时间" min-width="115"
          ><template #default="{ row }"
            >周{{ '一二三四五六日'[Number(row.weekday) - 1] }} · 第{{ row.periodNo }}节</template
          ></el-table-column
        >
        <el-table-column label="周次" min-width="154"
          ><template #default="{ row }">{{
            row.selectedWeeks?.join('、') ||
            row.startWeek +
              '–' +
              row.endWeek +
              ' 周 · ' +
              (row.weekPattern === 'odd'
                ? '单周'
                : row.weekPattern === 'even'
                  ? '双周'
                  : row.weekPattern || '每周')
          }}</template></el-table-column
        >
        <el-table-column label="地点"
          ><template #default="{ row }">{{
            label(appState.catalogs.rooms, row.roomCode)
          }}</template></el-table-column
        >
        <el-table-column label="操作" width="70"
          ><template #default="{ $index }"
            ><el-button
              link
              type="danger"
              :disabled="!allowed"
              @click="task(() => store(rows.filter((_, i) => i !== $index)))"
              >移除</el-button
            ></template
          ></el-table-column
        >
      </el-table>
      <p v-if="summary" role="status">
        检查通过：新增 {{ summary.summary.created }} 节，保留
        {{ summary.summary.preserved }} 节，跳过停课日 {{ summary.summary.skippedDaysOff }} 节。
      </p>
    </section>
    <template #footer
      ><el-button @click="open = false" :disabled="busy">关闭</el-button
      ><el-button :disabled="!allowed || busy || !rows.length" @click="check">检查冲突</el-button
      ><el-button type="primary" :disabled="!allowed || busy || !summary" @click="publish"
        >发布课表</el-button
      ></template
    >
  </el-drawer>
  <AddTimetableEntryDialog
    v-model="adding"
    :week="week"
    :days-off="daysOff"
    :seed="seed"
    :teachers="plan.teachers"
    :append="append"
  />
  <el-dialog
    :model-value="!!exchange"
    title="交换两节课的时间与地点"
    width="540"
    @close="exchange = undefined"
  >
    <p v-for="l in exchange" :key="l.id">
      {{ l.class_name }} · {{ l.teacher_name }} · {{ l.lesson_date }} {{ l.period_label }} ·
      {{ l.room_name }}
    </p>
    <p>班级、学科和教师不变。有冲突时两节课都不修改。</p>
    <el-input v-model="reason" placeholder="填写换课原因" maxlength="230" />
    <template #footer
      ><el-button @click="exchange = undefined">取消</el-button
      ><el-button type="primary" :disabled="!reason.trim()" :loading="busy" @click="submitSwap"
        >确认交换</el-button
      ></template
    >
  </el-dialog>
</template>
<style scoped>
.work {
  color: var(--ink);
  line-height: 1.6;
}
.tools {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 18px;
}
.tools strong {
  margin-right: auto;
}
.work p {
  color: #45645f;
  margin: 12px 0 24px;
}
.work strong {
  font-size: 18px;
}
</style>
