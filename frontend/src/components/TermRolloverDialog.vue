<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessageBox } from 'element-plus';
import { ApiError, request, runAction } from '../api';
import { appState, loadCatalogs } from '../store';

interface StudentPreview {
  id: string;
  name: string;
  studentNo: string;
  classNumber: string | null;
  status: 'ready' | 'enrolled' | 'inactive';
  targetClass: string | null;
}
interface ClassPreview {
  id: string;
  name: string;
  grade: string | null;
  existingClass: string | null;
  students: StudentPreview[];
}
interface TermPreview {
  sourceName: string;
  targetName: string;
  classes: ClassPreview[];
  sharedRooms: { id: string; name: string; layoutVersion: string | null }[];
  signature: string;
}

const open = defineModel<boolean>({ required: true });
const sourceTermId = ref('');
const targetTermId = ref('');
const selected = ref<string[]>([]);
const copyStudents = ref(true);
const busy = ref(false);
const plan = ref<TermPreview>();
const terms = computed(() => appState.catalogs.terms);
const targets = computed(() => {
  const source = terms.value.find((term) => term.id === sourceTermId.value);
  return source
    ? terms.value.filter(
        (term) =>
          term.id !== source.id && term.starts_on > source.ends_on && term.status === 'active',
      )
    : [];
});
const selectedClasses = computed(() =>
  (plan.value?.classes ?? []).filter((row) => selected.value.includes(row.id)),
);
const eligibleCount = computed(
  () =>
    selectedClasses.value
      .flatMap((row) => row.students)
      .filter((student) => student.status === 'ready').length,
);
const skips = computed(
  () => selectedClasses.value.flatMap((row) => row.students).length - eligibleCount.value,
);
watch(open, (shown) => {
  if (!shown) return;
  sourceTermId.value = appState.termId;
  targetTermId.value = '';
  copyStudents.value = true;
  resetPreview();
});
watch([sourceTermId, targetTermId], () => {
  if (!targets.value.some((term) => term.id === targetTermId.value)) targetTermId.value = '';
  resetPreview();
});
function resetPreview() {
  plan.value = undefined;
  selected.value = [];
}
function setSelection(classId: string, enabled: boolean) {
  selected.value = enabled
    ? [...new Set([...selected.value, classId])]
    : selected.value.filter((id) => id !== classId);
}
async function preview() {
  if (!sourceTermId.value || !targetTermId.value || busy.value) return;
  busy.value = true;
  try {
    await runAction(async () => {
      plan.value = await request<TermPreview>('/terms/rollover/preview', 'POST', {
        sourceTermId: sourceTermId.value,
        targetTermId: targetTermId.value,
      });
      selected.value = plan.value.classes.filter((row) => !row.existingClass).map((row) => row.id);
    });
  } finally {
    busy.value = false;
  }
}
async function apply() {
  if (!plan.value || !selected.value.length || busy.value) return;
  try {
    await ElMessageBox.confirm(
      `将在「${plan.value.targetName}」新建 ${selected.value.length} 个班级${copyStudents.value ? `，带入 ${eligibleCount.value} 位学生` : '，不带入名单'}。原学期不变，不覆盖已有班级。`,
      '确认学期结转',
      { confirmButtonText: '确认结转', cancelButtonText: '返回预览', type: 'warning' },
    );
  } catch {
    return;
  }
  busy.value = true;
  try {
    await runAction(async () => {
      try {
        await request('/terms/rollover/apply', 'POST', {
          sourceTermId: sourceTermId.value,
          targetTermId: targetTermId.value,
          classIds: selected.value,
          copyStudents: copyStudents.value,
          signature: plan.value?.signature,
        });
      } catch (error) {
        if (error instanceof ApiError && error.status === 409) resetPreview();
        throw error;
      }
      open.value = false;
      await loadCatalogs();
    }, '学期结转已完成');
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <el-dialog
    v-model="open"
    title="学期结转预览"
    width="980"
    top="5vh"
    :close-on-click-modal="false"
    :show-close="!busy"
    :close-on-press-escape="!busy"
  >
    <p class="rollover-hint">先预览，再确认。只在目标学期新建班级，不覆盖现有数据。</p>
    <div class="rollover-picker">
      <label
        >源学期
        <el-select v-model="sourceTermId" :disabled="busy" aria-label="源学期">
          <el-option v-for="term in terms" :key="term.id" :label="term.name" :value="term.id" />
        </el-select>
      </label>
      <label
        >目标学期
        <el-select
          v-model="targetTermId"
          :disabled="busy || !targets.length"
          placeholder="选择后续已创建的学期"
          aria-label="目标学期"
        >
          <el-option v-for="term in targets" :key="term.id" :label="term.name" :value="term.id" />
        </el-select>
      </label>
      <el-button type="primary" :loading="busy" :disabled="!targetTermId" @click="preview"
        >生成预览</el-button
      >
    </div>
    <p v-if="sourceTermId && !targets.length" class="rollover-hint">
      请先新建一个在源学期结束后开始的目标学期。
    </p>
    <template v-if="plan">
      <div class="rollover-summary">
        <strong>{{ plan.sourceName }} → {{ plan.targetName }}</strong>
        <span
          >已选 {{ selected.length }} 个班级 · {{ copyStudents ? eligibleCount : 0 }} 位学生</span
        >
      </div>
      <el-checkbox v-model="copyStudents" :disabled="busy">复制可结转的名单与班内序号</el-checkbox>
      <p v-if="copyStudents && skips" class="rollover-hint">
        将跳过 {{ skips }} 位已停用或已在目标学期分班的学生。展开班级查看原因。
      </p>
      <el-table
        :data="plan.classes"
        row-key="id"
        max-height="350"
        empty-text="源学期没有可结转的班级"
      >
        <el-table-column type="expand">
          <template #default="{ row }">
            <el-table :data="row.students" max-height="200" empty-text="该班没有当前学生">
              <el-table-column prop="name" label="姓名" />
              <el-table-column prop="studentNo" label="答题编号" />
              <el-table-column label="班内序号"
                ><template #default="{ row: student }">{{
                  student.classNumber || '—'
                }}</template></el-table-column
              >
              <el-table-column label="预览结果" min-width="185">
                <template #default="{ row: student }">
                  {{
                    row.existingClass
                      ? '班级已存在，不复制'
                      : student.status === 'ready'
                        ? '可结转'
                        : student.status === 'inactive'
                          ? '学生已停用，跳过'
                          : `已在 ${student.targetClass}，跳过`
                  }}
                </template>
              </el-table-column>
            </el-table>
          </template>
        </el-table-column>
        <el-table-column width="53">
          <template #default="{ row }"
            ><el-checkbox
              :disabled="!!row.existingClass || busy"
              :model-value="selected.includes(row.id)"
              :aria-label="`结转${row.name}`"
              @change="setSelection(row.id, $event === true)"
          /></template>
        </el-table-column>
        <el-table-column prop="name" label="班级" />
        <el-table-column prop="grade" label="年级" width="105" />
        <el-table-column label="当前名单" width="100"
          ><template #default="{ row }">{{ row.students.length }} 人</template></el-table-column
        >
        <el-table-column label="处理方式" min-width="165">
          <template #default="{ row }"
            ><el-tag :type="row.existingClass ? 'warning' : 'success'">
              {{ row.existingClass ? '目标已存在，不覆盖' : '可新建班级' }}
            </el-tag></template
          >
        </el-table-column>
      </el-table>
      <section class="rollover-footnote">
        <strong>哪些会保留？</strong>
        <p>机房布局全校共用，不用复制；新班需要重新排座，并由管理员分配教师。</p>
        <p v-if="plan.sharedRooms.length">
          已有发布布局：{{ plan.sharedRooms.filter((room) => room.layoutVersion).length }} /
          {{ plan.sharedRooms.length }} 间机房。
        </p>
        <p>旧课表、答卷、课堂记录保持原样，不会复制排座结果或教师权限。</p>
      </section>
    </template>
    <template #footer>
      <el-button :disabled="busy" @click="open = false">关闭</el-button>
      <el-button
        v-if="plan"
        type="primary"
        :loading="busy"
        :disabled="!selected.length"
        @click="apply"
        >结转所选班级</el-button
      >
    </template>
  </el-dialog>
</template>

<style scoped>
.rollover-hint {
  color: var(--muted);
  margin: 0 0 12px;
}
.rollover-picker {
  display: grid;
  grid-template-columns: 1fr 1fr auto;
  gap: 14px;
  align-items: end;
  margin-bottom: 14px;
}
.rollover-picker label {
  display: grid;
  gap: 6px;
}
.rollover-summary {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  margin: 20px 0 7px;
  padding: 10px 12px;
  background: var(--brand-soft);
  border-radius: 8px;
}
.rollover-footnote {
  margin-top: 16px;
  padding: 13px 15px;
  border: 1px solid var(--border);
  border-radius: 8px;
}
.rollover-footnote p {
  margin: 5px 0 0;
  color: var(--muted);
}
</style>
