<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { Download, CircleCheck } from 'lucide-vue-next';
import { ElMessageBox } from 'element-plus';
import FileDropZone from './FileDropZone.vue';
import { downloadFile, request, runAction, saveDownload } from '../api';
import { appState, selectedTerm, termClasses, termPeriods } from '../store';
import { dateString, randomUuid } from '../utils';
import { importColumns, importNames, type ImportKind } from '../importColumns';

const props = defineProps<{ modelValue: boolean; kind: ImportKind; classId?: string }>();
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; imported: [] }>();
const rows = ref<Record<string, string>[]>([]);
const pasted = ref('');
const busy = ref(false);
const effectiveFrom = ref(dateString());
const idempotencyKey = ref('');
const stage = ref<'prepare' | 'review' | 'complete'>('prepare');
const source = ref('file');
const filename = ref('');
const failure = ref('');
const savedCount = ref(0);
type ImportRow = Record<string, string>;
type ImportIssue = { index: number; column: string; message: string };
type RepairLine = { row: number; values: ImportRow; issues: Omit<ImportIssue, 'index'>[] };
const saveIssues = ref<ImportIssue[]>([]);
const remainingLines = ref<RepairLine[]>([]);
const repairInput = ref<HTMLInputElement>();
const downloadingRepair = ref(false);
const importMode = ref('append'),
  allowSameName = ref(false),
  reviewBusy = ref(false);
type StudentReview = {
  digest: string;
  summary: Record<string, number>;
  changes: {
    index: number;
    action: string;
    column?: string;
    message: string;
    oldName: string | null;
    oldClassNumber: string | null;
  }[];
};
const studentReview = ref<StudentReview>(),
  completedSummary = ref<Record<string, number>>();
let reviewTimer: ReturnType<typeof setTimeout> | undefined,
  reviewSequence = 0;
const changeLabels: Record<string, string> = {
  created: '新增',
  updated: '修改',
  unchanged: '保持不变',
  duplicate: '重复跳过',
  errors: '需要修正',
};
function reviewBody() {
  return {
    rows: rows.value,
    classId: props.classId,
    termId: appState.termId,
    importMode: importMode.value,
    allowSameName: allowSameName.value,
  };
}
async function reviewStudents() {
  if (props.kind === 'timetable' || stage.value !== 'review' || !props.modelValue) return;
  const sequence = ++reviewSequence;
  reviewBusy.value = true;
  try {
    const result = await request<StudentReview>(
      `/imports/${props.kind}/review`,
      'POST',
      reviewBody(),
    );
    if (sequence === reviewSequence) {
      studentReview.value = result;
    }
  } catch (error) {
    if (sequence === reviewSequence)
      failure.value = error instanceof Error ? error.message : '变更检查失败';
  } finally {
    if (sequence === reviewSequence) reviewBusy.value = false;
  }
}
watch(
  [rows, importMode, allowSameName, stage],
  () => {
    if (props.kind === 'timetable' || stage.value !== 'review') return;
    studentReview.value = undefined;
    reviewBusy.value = true;
    ++reviewSequence;
    clearTimeout(reviewTimer);
    reviewTimer = setTimeout(() => void reviewStudents(), 500);
  },
  { deep: true },
);
onBeforeUnmount(() => {
  clearTimeout(reviewTimer);
  ++reviewSequence;
});
const columns = computed(() => importColumns[props.kind]);
const namedTimetableKeys = ['classCode', 'courseCode', 'roomCode'];
const timetableColumns = computed(() => [
  ...namedTimetableKeys.flatMap((key) => columns.value.filter((column) => column.key === key)),
  ...columns.value.filter((column) => !namedTimetableKeys.includes(column.key)),
]);
const destination = computed(() =>
  props.kind === 'students'
    ? appState.catalogs.classes.find((schoolClass) => schoolClass.id === props.classId)?.name ||
      '当前班级'
    : selectedTerm.value?.name || '当前学期',
);
const weekdays = ['星期一', '星期二', '星期三', '星期四', '星期五','星期六','星期日'];
const weekPatterns = [
  { label: '每周', value: 'all' },
  { label: '单周', value: 'odd' },
  { label: '双周', value: 'even' },
];
function optionsFor(key: string) {
  if (key === 'classCode') return termClasses.value;
  if (key === 'courseCode') return appState.catalogs.courses;
  if (key === 'roomCode') return appState.catalogs.rooms;
  return [];
}
const rowIssues = computed(() =>
  rows.value.flatMap((row, index) => {
    if (props.kind !== 'timetable') return [];
    const issues: ImportIssue[] = [];
    const add = (column: string, message: string) =>
      issues.push({ index: index + 1, column, message });
    for (const column of columns.value) {
      const value = row[column.key]?.trim() || '';
      if (column.required && !value) add(column.label, '未填写必填项');
      else if (
        props.kind === 'timetable' &&
        ['classCode', 'courseCode', 'roomCode'].includes(column.key) &&
        value
      ) {
        const options = optionsFor(column.key);
        const matchingCodes = options.filter((option) => option.code === value);
        const matches = matchingCodes.length
          ? matchingCodes
          : options.filter((option) => option.name === value);
        if (matches.length !== 1) add(column.label, '请从已有选项重新选择');
      }
    }
    if (row.weekday && !/^[1-7]$/.test(row.weekday)) add('星期', '请选择周一至周日');
    if (
      row.periodNo &&
      !termPeriods.value.some((period) => String(period.period_no) === row.periodNo)
    )
      add('节次', '请选择当前学期已有的节次');
    for (const key of ['startWeek', 'endWeek'] as const) {
      const value = row[key];
      if (value && (!/^\d+$/.test(value) || Number(value) < 1 || Number(value) > 54))
        add(key === 'startWeek' ? '开始周' : '结束周', '请输入 1～54 的整数');
    }
    if (row.startWeek && row.endWeek && Number(row.endWeek) < Number(row.startWeek))
      add('结束周', '不能早于开始周');
    if (row.weekPattern && !['all', 'odd', 'even'].includes(row.weekPattern))
      add('单双周', '请选择每周、单周或双周');
    if (
      props.kind === 'timetable' &&
      row.teacherUsername &&
      row.teacherUsername !== appState.user?.username
    )
      add('教师账号', '不能为其他教师排课，请清空该列');
    return issues;
  }),
);
const allIssues = computed<ImportIssue[]>(() => [
  ...rowIssues.value,
  ...(studentReview.value?.changes
    .filter((change) => change.action === 'errors')
    .map((change) => ({
      index: change.index,
      column: change.column || '整行',
      message: change.message,
    })) ?? []),
  ...saveIssues.value,
]);
function displayedRow(row: ImportRow | undefined, index: number) {
  const value = Number(row?._originalRow || row?._sourceRow);
  return Number.isSafeInteger(value) && value > 0 ? value : index + 1;
}
const repairLines = computed<RepairLine[]>(() => {
  const lines = new Map<number, RepairLine>();
  for (const issue of allIssues.value) {
    const values = rows.value[issue.index - 1];
    if (!values) continue;
    const row = displayedRow(values, issue.index);
    const line = lines.get(row) ?? { row, values: { ...values }, issues: [] };
    line.issues.push({ column: issue.column, message: issue.message });
    lines.set(row, line);
  }
  return [...lines.values()];
});
const canSavePart = computed(() => {
  const summary = studentReview.value?.summary;
  return (
    props.kind !== 'timetable' &&
    !!repairLines.value.length &&
    !reviewBusy.value &&
    (summary?.created ?? 0) + (summary?.updated ?? 0) > 0 &&
    !saveIssues.value.length
  );
});
watch(
  rows,
  () => {
    saveIssues.value = [];
  },
  { deep: true },
);
watch(
  () => props.modelValue,
  (open) => {
    clearTimeout(reviewTimer);
    ++reviewSequence;
    reviewBusy.value = false;
    if (!open) return;
    rows.value = [];
    importMode.value = 'append';
    allowSameName.value = false;
    studentReview.value = undefined;
    completedSummary.value = undefined;
    remainingLines.value = [];
    saveIssues.value = [];
    pasted.value = '';
    filename.value = '';
    failure.value = '';
    savedCount.value = 0;
    stage.value = 'prepare';
    source.value = 'file';
    idempotencyKey.value = randomUuid();
    effectiveFrom.value =
      selectedTerm.value && selectedTerm.value.starts_on > dateString()
        ? selectedTerm.value.starts_on
        : dateString();
  },
);
async function preview(action: () => Promise<Record<string, string>[]>) {
  busy.value = true;
  failure.value = '';
  try {
    const items = await action();
    if (props.kind === 'timetable' && items.some((row) => row._originalRow))
      throw new Error('失败行修正表不能作为完整课表导入。请重新上传原课表，再选择「回填修正表」。');
    normalizeRows(items);
    rows.value = items;
    stage.value = 'review';
  } catch (error) {
    failure.value = error instanceof Error ? error.message : '内容读取失败，请检查文件';
  } finally {
    busy.value = false;
  }
}
function normalizeRows(items: ImportRow[]) {
  for (const row of items) {
    for (const column of columns.value) {
      const matchingCodes = optionsFor(column.key).filter(
        (option) => option.code === row[column.key],
      );
      const matches = matchingCodes.length
        ? matchingCodes
        : optionsFor(column.key).filter((option) => option.name === row[column.key]);
      if (matches.length === 1) row[column.key] = matches[0]!.code;
    }
    if (props.kind === 'timetable' && !row.weekPattern) row.weekPattern = 'all';
  }
}
function readFile(file: File) {
  const form = new FormData();
  form.append('file', file);
  form.append('kind', props.kind);
  form.append('trackRows', 'true');
  return request<ImportRow[]>('/imports/preview', 'POST', form);
}
async function upload(file: File) {
  filename.value = file.name;
  await preview(() => readFile(file));
}
async function previewPaste() {
  filename.value = '粘贴内容';
  await preview(() =>
    request<Record<string, string>[]>('/imports/preview/paste', 'POST', {
      kind: props.kind,
      text: pasted.value,
      trackRows: true,
    }),
  );
}
async function template(format: 'xlsx' | 'csv') {
  await runAction(async () => {
    const name = `${importNames[props.kind]}中文模板.${format}`;
    if (format === 'xlsx')
      await downloadFile(
        `/imports/template/${props.kind}${props.kind === 'timetable' ? '?termId=' + appState.termId : ''}`,
        name,
      );
    else
      saveDownload(
        new Blob(
          [
            '\uFEFF' +
              columns.value
                .map((column) => column.label + (column.required ? '（必填）' : '（选填）'))
                .join(',') +
              '\r\n',
          ],
          {
            type: 'text/csv;charset=utf-8',
          },
        ),
        name,
      );
  });
}
async function downloadRepair() {
  const lines = stage.value === 'complete' ? remainingLines.value : repairLines.value;
  if (!lines.length || downloadingRepair.value) return;
  downloadingRepair.value = true;
  try {
    await runAction(() =>
      downloadFile('/imports/retry-file', `${importNames[props.kind]}-失败行.xlsx`, {
        kind: props.kind,
        classId: props.classId,
        lines,
      }),
    );
  } finally {
    downloadingRepair.value = false;
  }
}
async function fillRepair(event: Event) {
  const input = event.currentTarget as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file || busy.value) return;
  if (!file.name.toLowerCase().endsWith('.xlsx') || file.size > 5 * 1024 * 1024) {
    failure.value = '请上传本功能下载的 Excel 修正表（不超过 5 MB）';
    return;
  }
  busy.value = true;
  failure.value = '';
  const isMerge = stage.value === 'review';
  const expected = new Set(
    (isMerge ? repairLines.value : remainingLines.value).map((line) => line.row),
  );
  try {
    const corrected = await readFile(file);
    const byRow = new Map<number, ImportRow>();
    for (const row of corrected) {
      const original = Number(row._originalRow);
      if (!expected.has(original) || byRow.has(original))
        throw new Error('修正表行号与本次失败行不匹配，请勿修改「原始行号」或混入其他批次');
      byRow.set(original, row);
    }
    if (byRow.size !== expected.size) throw new Error('修正表缺少失败行，请保留本次下载的所有行');
    normalizeRows(corrected);
    rows.value = isMerge
      ? rows.value.map((row, index) => {
          const replacement = byRow.get(displayedRow(row, index + 1));
          return replacement && props.kind === 'timetable'
            ? { ...replacement, _sourceRow: row._sourceRow || String(index + 2), _originalRow: '' }
            : (replacement ?? row);
        })
      : corrected;
    if (!isMerge) {
      filename.value = file.name;
      remainingLines.value = [];
      idempotencyKey.value = randomUuid();
    }
    stage.value = 'review';
  } catch (error) {
    failure.value = error instanceof Error ? error.message : '无法回填修正表';
  } finally {
    busy.value = false;
  }
}
async function save(onlyValid = false) {
  if (
    busy.value ||
    !rows.value.length ||
    (onlyValid ? !canSavePart.value : allIssues.value.length > 0)
  )
    return;
  busy.value = true;
  failure.value = '';
  try {
    if (onlyValid) {
      try {
        await ElMessageBox.confirm(
          `先处理通过检查的行；${repairLines.value.length} 条失败行不会保存，可下载后单独重传。`,
          '仅导入通过的行',
          { type: 'warning', confirmButtonText: '仅保存通过行', cancelButtonText: '返回检查' },
        );
      } catch {
        return;
      }
    } else if (props.kind === 'timetable') {
      try {
        await ElMessageBox.confirm(
          `请确认文件包含 ${effectiveFrom.value} 起的完整个人课表。未包含的原有课次会取消；其他教师、过去课次及已单独调整的课次不受影响。`,
          '确认更新我的课表',
          { type: 'warning', confirmButtonText: '确认导入', cancelButtonText: '返回检查' },
        );
      } catch {
        return;
      }
    }
    if (props.kind !== 'timetable' && (!studentReview.value || reviewBusy.value)) return;
    const rejected = onlyValid ? repairLines.value : [];
    const result = await request<{
      created?: number;
      updated?: number;
      summary?: Record<string, number>;
    }>(`/imports/${props.kind}`, 'POST', {
      rows: rows.value,
      classId: props.classId,
      termId: appState.termId,
      idempotencyKey: idempotencyKey.value,
      effectiveFrom: effectiveFrom.value,
      ...(props.kind !== 'timetable'
        ? {
            importMode: importMode.value,
            allowSameName: allowSameName.value,
            allowPartial: onlyValid,
            reviewDigest: studentReview.value!.digest,
          }
        : {}),
    });
    completedSummary.value = result.summary || (result as Record<string, number>);
    remainingLines.value = rejected;
    savedCount.value = rows.value.length - rejected.length;
    stage.value = 'complete';
    emit('imported');
  } catch (error) {
    failure.value = error instanceof Error ? error.message : '导入失败，请稍后重试';
    const rowError = failure.value.match(/第\s*(\d+)\s*行[：:]\s*(.+?)(?:；本次导入未保存|$)/);
    if (rowError && rows.value[Number(rowError[1]) - 2]) {
      const reason = rowError[2]!;
      const column =
        columns.value.find(({ label }) => reason.startsWith(label))?.label ??
        (props.kind === 'timetable' && /冲突|已有课次|节次或地点/.test(reason)
          ? '班级 / 节次 / 上课地点'
          : '整行');
      saveIssues.value = [{ index: Number(rowError[1]) - 1, column, message: reason }];
    }
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <el-dialog
    :model-value="modelValue"
    :title="`导入${importNames[kind]}`"
    width="1040"
    class="import-dialog"
    :close-on-click-modal="false"
    :close-on-press-escape="!busy"
    :show-close="!busy"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="import-steps" aria-label="导入进度">
      <span :class="{ active: stage === 'prepare' }">01 准备数据</span>
      <span :class="{ active: stage === 'review' }">02 检查并确认</span>
      <span :class="{ active: stage === 'complete' }">03 导入完成</span>
    </div>
    <div v-if="stage === 'complete'" class="import-complete" role="status">
      <CircleCheck :size="48" />
      <h3>已处理{{ savedCount }}条数据</h3>
      <p v-if="remainingLines.length">
        通过的行已保存到{{ destination }}，{{ remainingLines.length }} 条失败行未保存。
      </p>
      <p v-else>已保存到{{ destination }}，现在可以继续安排课堂。</p>
      <p v-if="completedSummary && kind === 'timetable'">
        新增 {{ completedSummary.created || 0 }} 节 · 保留 {{ completedSummary.preserved || 0 }} 节
        · 替换原课次 {{ completedSummary.replaced || 0 }} 节 · 跳过停课日
        {{ completedSummary.skippedDaysOff || 0 }} 节
      </p>
      <p v-else-if="completedSummary && kind === 'students'">
        新增 {{ completedSummary.created || 0 }} 人 · 修改 {{ completedSummary.updated || 0 }} 人 ·
        保持不变 {{ completedSummary.unchanged || 0 }} 人 · 重复跳过
        {{ completedSummary.duplicate || 0 }} 人
      </p>
      <div v-if="remainingLines.length" class="import-repair-actions">
        <el-button :icon="Download" :loading="downloadingRepair" @click="downloadRepair"
          >下载失败行</el-button
        >
        <el-button type="primary" :loading="busy" @click="repairInput?.click()"
          >上传修正表</el-button
        >
      </div>
      <p v-if="remainingLines.length" class="muted">
        不要重传原文件。修正表只含失败行，保留「原始行号」后再上传。
      </p>
      <p v-if="failure" role="alert" class="danger-text">{{ failure }}</p>
    </div>
    <template v-else>
      <p class="import-destination">
        导入到：<strong>{{ destination }}</strong>
      </p>
      <el-alert
        v-if="failure"
        :title="failure"
        type="error"
        :closable="false"
        show-icon
        class="import-failure"
      />
      <section v-if="kind === 'timetable'" class="import-period-guide">
        <strong>使用管理员设置的作息，录入自己的课表</strong>
        <p>时间来自当前学期的每日节次。模板只填节次序号，例如填 1，无需再填写几点上课。</p>
        <p>只填写 Excel 的“填写数据”页；“填写说明”和“节次时间参考”页都不用填写。空白行会跳过。</p>
        <p>
          Excel
          模板可下拉选择本人负责的班级、课程、地点和节次；“已有数据参考”页不用填写。设置改变后请重新下载，CSV
          不支持下拉选择。
        </p>
        <p>修改节次时间不会改动已生成课次；未开始的课次需要使用新时间时，请重新导入课表。</p>
        <div class="import-period-list">
          <span v-for="period in termPeriods" :key="period.id"
            >{{ period.period_no }} · {{ period.label }} · {{ period.starts_at.slice(0, 5) }}–{{
              period.ends_at.slice(0, 5)
            }}</span
          >
          <span v-if="!termPeriods.length" class="danger-text"
            >当前学期还没有节次，请联系管理员。</span
          >
        </div>
        <router-link v-if="appState.user?.role === 'admin'" to="/school-times"
          ><el-button link type="primary">去设置节次时间</el-button></router-link
        >
      </section>
      <template v-if="stage === 'prepare'">
        <section class="import-template-card">
          <div>
            <strong>先下载中文模板，填写后再上传</strong>
            <p>模板附带填写说明。中文和原有英文表头都能识别，含表头时列顺序可以调整。</p>
          </div>
          <el-button :icon="Download" type="primary" plain @click="template('xlsx')"
            >下载中文 Excel 模板</el-button
          >
          <el-button link type="primary" @click="template('csv')">CSV 模板</el-button>
        </section>
        <p class="import-required">
          必填：{{
            columns
              .filter((column) => column.required)
              .map((column) => column.label)
              .join('、')
          }}。
          <template v-if="kind === 'students'"
            >学号留空时自动生成六位答题编号（如 100001），班内序号也可留空。</template
          >
          <template v-if="kind === 'classes'">班级编码可留空，系统会自动生成。</template>
          <template v-if="kind === 'timetable'"
            >班级、课程和地点可填写已有名称，无需记住编码。</template
          >
        </p>
        <p v-if="kind === 'timetable'" class="muted">
          选填：单双周（留空表示每周）。授课教师固定为当前登录教师，无需填写账号。
        </p>
        <el-tabs v-model="source">
          <el-tab-pane label="上传文件" name="file">
            <FileDropZone
              accept=".xlsx,.xls,.csv"
              :busy="busy"
              :filename="filename"
              @file="upload"
              @invalid="failure = $event"
              >支持 .xlsx、.xls、UTF-8 CSV，最大 5 MB。</FileDropZone
            >
          </el-tab-pane>
          <el-tab-pane label="直接粘贴" name="paste">
            <p class="muted">
              {{
                kind === 'students'
                  ? '可以每行粘贴一个姓名；也可以连同中文表头复制 Excel 中的名单。'
                  : '从 Excel 中连同中文表头一起复制，再粘贴到下方。'
              }}
            </p>
            <el-input
              v-model="pasted"
              type="textarea"
              :rows="5"
              aria-label="待导入内容"
              :placeholder="
                kind === 'students'
                  ? '张三\n李四\n王五'
                  : `表头示例：${columns.map((column) => column.label).join('、')}`
              "
            />
            <el-button
              class="paste-button"
              :disabled="!pasted.trim()"
              :loading="busy"
              @click="previewPaste"
              >预览粘贴内容</el-button
            >
          </el-tab-pane>
        </el-tabs>
        <p class="muted">此步骤只读取内容，尚未保存任何数据。</p>
      </template>
      <template v-else>
        <section v-if="kind === 'students'" class="import-change-review">
          <el-radio-group v-model="importMode" :disabled="busy"
            ><el-radio-button value="append">追加名单</el-radio-button
            ><el-radio-button value="update">更新已有学生</el-radio-button></el-radio-group
          >
          <p class="muted">
            按答题编号匹配已有学生；未填编号时，仅在姓名唯一时匹配。不会移除未出现在文件中的学生。
          </p>
          <el-checkbox v-model="allowSameName" :disabled="busy"
            >未填编号的行作为新学生导入（允许同名）</el-checkbox
          >
          <p v-if="allowSameName" class="warning-text">
            请确认这些行确实是新学生；系统会生成新的答题编号。
          </p>
          <p v-if="reviewBusy" role="status">正在检查名单变更…</p>
          <div v-if="studentReview" class="import-change-counts">
            <span v-for="(label, key) in changeLabels" :key="key"
              >{{ label }}：{{ studentReview.summary[key] || 0 }}</span
            >
          </div>
        </section>
        <div class="preview-status">
          <strong>{{ filename }} · 共{{ rows.length }}条数据</strong
          ><span v-if="repairLines.length" class="danger-text"
            >，{{ repairLines.length }}条需要修正</span
          ><span v-else-if="reviewBusy" class="muted">，正在检查</span
          ><span v-else class="success-text">，未发现行内问题</span>
        </div>
        <div
          v-if="repairLines.length"
          class="import-issues"
          role="region"
          aria-label="导入失败明细"
        >
          <div class="import-repair-actions">
            <el-button :icon="Download" :loading="downloadingRepair" @click="downloadRepair"
              >下载失败行</el-button
            >
            <el-button :disabled="busy" @click="repairInput?.click()">回填修正表</el-button>
          </div>
          <p class="muted">
            仅下载出错的行。保留原始行号后回填，
            {{
              kind === 'timetable'
                ? '系统会合并到完整课表，再整批保存；不会用修正表替换课表。'
                : '其他行会原样留在当前预览。'
            }}
          </p>
          <el-table :data="allIssues" max-height="200">
            <el-table-column label="原始行号" width="100">
              <template #default="{ row }">{{
                displayedRow(rows[row.index - 1], row.index)
              }}</template>
            </el-table-column>
            <el-table-column prop="column" label="问题列" width="150" />
            <el-table-column prop="message" label="失败原因" min-width="250" />
          </el-table>
        </div>
        <div v-if="kind === 'timetable'" class="import-timetable-rows">
          <section
            v-for="(row, rowIndex) in rows"
            :key="rowIndex"
            class="import-timetable-row"
            :aria-label="`第${rowIndex + 1}条课表`"
          >
            <strong class="import-row-number">原始第{{ displayedRow(row, rowIndex + 1) }}行</strong>
            <div class="import-timetable-fields">
              <div
                v-for="column in timetableColumns"
                :key="column.key"
                class="import-timetable-field"
                :class="{ wide: namedTimetableKeys.includes(column.key) }"
              >
                <label :for="`import-${rowIndex}-${column.key}`">
                  {{ column.label }}<span v-if="column.required" class="danger-text"> *</span
                  ><small v-else class="muted">（选填）</small>
                </label>
                <el-select
                  v-if="namedTimetableKeys.includes(column.key)"
                  :id="`import-${rowIndex}-${column.key}`"
                  v-model="row[column.key]"
                  :disabled="busy"
                  filterable
                  :aria-label="`${column.label}，第${rowIndex + 1}条`"
                >
                  <el-option
                    v-for="option in optionsFor(column.key)"
                    :key="option.id"
                    :label="option.name"
                    :value="option.code"
                  >
                    <span>{{ option.name }}</span>
                    <small class="import-option-code">{{ option.code }}</small>
                  </el-option>
                </el-select>
                <el-select
                  v-else-if="column.key === 'weekday'"
                  :id="`import-${rowIndex}-${column.key}`"
                  v-model="row[column.key]"
                  :disabled="busy"
                  :aria-label="`星期，第${rowIndex + 1}条`"
                >
                  <el-option
                    v-for="(day, index) in weekdays"
                    :key="day"
                    :label="day"
                    :value="String(index + 1)"
                  />
                </el-select>
                <el-select
                  v-else-if="column.key === 'periodNo'"
                  :id="`import-${rowIndex}-${column.key}`"
                  v-model="row[column.key]"
                  :disabled="busy"
                  :aria-label="`节次，第${rowIndex + 1}条`"
                >
                  <el-option
                    v-for="period in termPeriods"
                    :key="period.id"
                    :value="String(period.period_no)"
                    :label="`${period.period_no} · ${period.label} · ${period.starts_at.slice(0, 5)}–${period.ends_at.slice(0, 5)}`"
                  />
                </el-select>
                <el-select
                  v-else-if="column.key === 'weekPattern'"
                  :id="`import-${rowIndex}-${column.key}`"
                  v-model="row[column.key]"
                  :disabled="busy"
                  :aria-label="`单双周，第${rowIndex + 1}条`"
                >
                  <el-option
                    v-for="pattern in weekPatterns"
                    :key="pattern.value"
                    :label="pattern.label"
                    :value="pattern.value"
                  />
                </el-select>
                <el-input
                  v-else
                  :id="`import-${rowIndex}-${column.key}`"
                  v-model="row[column.key]"
                  :disabled="busy"
                  :aria-label="`${column.label}，第${rowIndex + 1}条`"
                />
              </div>
            </div>
          </section>
        </div>
        <el-table v-else :data="rows" height="300">
          <el-table-column label="原始行号" width="90">
            <template #default="scope">{{ displayedRow(scope.row, scope.$index + 1) }}</template>
          </el-table-column>
          <el-table-column label="变更" width="130"
            ><template #default="scope"
              ><span
                :class="
                  studentReview?.changes[scope.$index]?.action === 'errors' ? 'danger-text' : ''
                "
                >{{
                  changeLabels[studentReview?.changes[scope.$index]?.action || ''] || '检查中'
                }}</span
              ></template
            ></el-table-column
          >
          <el-table-column v-for="column in columns" :key="column.key" :min-width="180">
            <template #header
              >{{ column.label }}<span v-if="column.required" class="danger-text"> *</span
              ><small v-else class="muted">（选填）</small></template
            >
            <template #default="scope">
              <el-input
                v-model="scope.row[column.key]"
                :disabled="busy"
                size="small"
                :aria-label="`${column.label}，第${scope.$index + 1}条`"
              />
            </template>
          </el-table-column>
        </el-table>
        <el-table
          v-if="kind === 'students' && studentReview?.summary.updated"
          :data="studentReview.changes.filter((change) => change.action === 'updated')"
          max-height="180"
          ><el-table-column prop="index" label="条目" width="70" /><el-table-column
            prop="oldName"
            label="原姓名"
          /><el-table-column label="新姓名"
            ><template #default="scope">{{
              rows[scope.row.index - 1]?.name
            }}</template></el-table-column
          ><el-table-column prop="oldClassNumber" label="原班内序号" /><el-table-column
            label="新班内序号"
            ><template #default="scope">{{
              rows[scope.row.index - 1]?.classNumber
            }}</template></el-table-column
          ></el-table
        >
        <div v-if="kind === 'timetable'" class="notice import-schedule-notice">
          <div class="inline-field">
            <label for="import-effective-date">从哪一天开始安排</label
            ><el-date-picker
              id="import-effective-date"
              v-model="effectiveFrom"
              :disabled="busy"
              type="date"
              value-format="YYYY-MM-DD"
            />
          </div>
          <small
            >仅替换生效日起本人创建且尚未开始的常规课次。管理员安排、已调课及已上课的记录保留。</small
          >
        </div>
        <p class="muted">
          可直接修改预览内容。{{
            kind === 'timetable'
              ? '确认时还会检查课表冲突；有冲突时不会替换原课表。'
              : '默认整批保存；如有失败行，需要明确选择「仅导入通过的行」才会部分保存。'
          }}
        </p>
      </template>
    </template>
    <input
      ref="repairInput"
      type="file"
      accept=".xlsx"
      hidden
      :disabled="busy"
      @change="fillRepair"
    />
    <template #footer>
      <el-button
        v-if="stage !== 'complete'"
        :disabled="busy"
        @click="emit('update:modelValue', false)"
        >取消</el-button
      >
      <el-button
        v-if="stage === 'review'"
        :disabled="busy"
        @click="
          stage = 'prepare';
          failure = '';
        "
        >重新选择数据</el-button
      >
      <el-button
        v-if="stage === 'review' && canSavePart"
        type="primary"
        :loading="busy"
        @click="save(true)"
        >仅导入通过的行</el-button
      >
      <el-button
        v-if="stage === 'review'"
        type="primary"
        :disabled="
          !!allIssues.length ||
          (!effectiveFrom && kind === 'timetable') ||
          (kind !== 'timetable' && (reviewBusy || !studentReview))
        "
        :loading="busy"
        @click="save()"
        >确认导入{{ rows.length }}条</el-button
      >
      <el-button
        v-if="stage === 'complete'"
        type="primary"
        @click="emit('update:modelValue', false)"
        >完成</el-button
      >
    </template>
  </el-dialog>
</template>

<style scoped>
.import-repair-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-block: 9px;
}
.import-complete .import-repair-actions {
  justify-content: center;
}
.import-repair-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
</style>
