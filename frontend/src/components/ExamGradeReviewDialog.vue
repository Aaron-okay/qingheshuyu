<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { ElMessageBox } from 'element-plus';
import { request, runAction } from '../api';
import type { Publication } from '../assessment/managementTypes';

type AdjustmentPolicy = 'award' | 'exclude';
type Candidate = {
  attempt_id: string;
  title: string;
  purpose: string;
  total_score: number;
  maximum_score: number;
};
type OfficialRow = {
  student_id: string;
  student_name: string;
  student_no: string;
  official_attempt_id: string | null;
  reason: string | null;
  candidates: Candidate[];
};
type AdjustmentPreview = {
  token: string;
  beforeMaximum: number;
  afterMaximum: number;
  affected: number;
  submitted: number;
  changes: { attemptId: string; studentName: string; before: number; after: number }[];
};
type ReviewData = {
  title: string;
  className: string;
  maximumScore: number;
  pendingMakeup: number;
  ready: boolean;
  scoresOpen: boolean;
  requiresCheck: boolean;
  verifiedAt: string | null;
  canAdjust: boolean;
  counts: {
    roster: number;
    absent: number;
    active: number;
    submitted: number;
    timed_out: number;
    teacher_closed: number;
  };
  questions: {
    id: string;
    prompt: string;
    points: number;
    adjustment: { policy: AdjustmentPolicy; reason: string } | null;
  }[];
  officialRows: OfficialRow[];
};

const props = defineProps<{ publication: Publication }>();
const visible = defineModel<boolean>({ required: true });
const emit = defineEmits<{ changed: [] }>();
const review = ref<ReviewData>();
const loading = ref(false);
const writing = ref(false);
const tab = ref('review');
const questionId = ref('');
const policy = ref<AdjustmentPolicy>('award');
const reason = ref('');
const preview = ref<AdjustmentPreview>();
const failed = ref(false);
const officialSelections = ref<Record<string, string>>({});
const policyLabels = { award: '本题送分', exclude: '本题不计分' } as const;
const base = computed(() => `/assessment/publications/${props.publication.id}/grade-review`);

async function load() {
  loading.value = true;
  failed.value = !(await runAction(async () => {
    review.value = await request<ReviewData>(base.value);
    officialSelections.value = Object.fromEntries(
      review.value.officialRows.map((row) => [row.student_id, row.official_attempt_id ?? '']),
    );
  }));
  loading.value = false;
}
onMounted(load);
watch([questionId, policy], () => {
  preview.value = undefined;
});

async function previewAdjustment() {
  const selectedQuestion = questionId.value;
  const selectedPolicy = policy.value;
  preview.value = undefined;
  writing.value = true;
  await runAction(async () => {
    const result = await request<AdjustmentPreview>(`${base.value}/preview`, 'POST', {
      questionId: selectedQuestion,
      policy: selectedPolicy,
    });
    if (selectedQuestion === questionId.value && selectedPolicy === policy.value)
      preview.value = result;
  });
  writing.value = false;
}
async function applyAdjustment() {
  if (!preview.value || !reason.value.trim() || writing.value) return;
  writing.value = true;
  const success = await runAction(
    () =>
      request(`${base.value}/adjust`, 'POST', {
        questionId: questionId.value,
        policy: policy.value,
        reason: reason.value.trim(),
        token: preview.value?.token,
      }),
    '计分调整已保存',
  );
  writing.value = false;
  if (success) {
    preview.value = undefined;
    reason.value = '';
    await load();
    emit('changed');
  }
}
async function confirmGrades() {
  if (!review.value?.ready || writing.value) return;
  const pending = review.value.pendingMakeup;
  try {
    await ElMessageBox.confirm(
      pending
        ? `仍有 ${pending} 人的补测待完成，确定先核对本场成绩吗？若设置为本班结束后公布，确认后学生即可查看分数。`
        : '已核对本场成绩？若设置为本班结束后公布，确认后学生即可查看分数。',
      '确认成绩核对',
      { type: 'warning', confirmButtonText: '确认核对', cancelButtonText: '返回检查' },
    );
  } catch {
    return;
  }
  writing.value = true;
  const success = await runAction(() => request(`${base.value}/confirm`, 'POST'), '成绩核对已确认');
  writing.value = false;
  if (success) {
    await load();
    emit('changed');
  }
}
function candidateLabel(candidate: Candidate) {
  return `${candidate.purpose === 'makeup' ? '补测' : '原考'} · ${candidate.title} · ${candidate.total_score}/${candidate.maximum_score} 分`;
}
async function chooseOfficial(row: OfficialRow) {
  const attemptId = officialSelections.value[row.student_id];
  if (!attemptId || writing.value) return;
  let reasonText: string;
  try {
    const result = await ElMessageBox.prompt(
      `将所选答卷作为「${row.student_name}」的正式成绩，原考和补测答卷都保留。`,
      '选择正式成绩',
      {
        inputPlaceholder: '填写选择原因',
        inputValidator: (value) =>
          (!!value?.trim() && value.trim().length <= 500) || '请输入 1～500 个字符',
        confirmButtonText: '保存选择',
        cancelButtonText: '取消',
      },
    );
    reasonText = result.value.trim();
  } catch {
    return;
  }
  writing.value = true;
  const success = await runAction(
    () =>
      request(`${base.value}/official`, 'PUT', {
        studentId: row.student_id,
        attemptId,
        reason: reasonText,
      }),
    '正式成绩已设置',
  );
  writing.value = false;
  if (success) await load();
}
</script>

<template>
  <el-dialog
    v-model="visible"
    title="考试成绩核对"
    width="990"
    top="4vh"
    append-to-body
    :close-on-click-modal="false"
  >
    <section v-loading="loading" class="grade-body">
      <el-alert
        v-if="failed"
        title="暂时无法读取成绩核对数据，请刷新重试。"
        type="warning"
        :closable="false"
      />
      <template v-if="review">
        <header class="grade-header">
          <div>
            <h3>{{ review.title }}</h3>
            <p class="muted">{{ review.className }} · 满分 {{ review.maximumScore }} 分</p>
          </div>
          <el-tag :type="review.scoresOpen ? 'success' : 'info'">
            {{
              review.scoresOpen ? '成绩已公布' : review.verifiedAt ? '已核对，待公布' : '成绩未公布'
            }}
          </el-tag>
        </header>
        <el-tabs v-model="tab">
          <el-tab-pane label="核对与错题处理" name="review">
            <dl class="grade-metrics">
              <div>
                <dt>已交卷</dt>
                <dd>{{ review.counts.submitted }} / {{ review.counts.roster }}</dd>
              </div>
              <div>
                <dt>{{ review.ready ? '未参加' : '尚未进入' }}</dt>
                <dd>{{ review.counts.absent }}</dd>
              </div>
              <div>
                <dt>到时自动交卷</dt>
                <dd>{{ review.counts.timed_out }}</dd>
              </div>
              <div>
                <dt>补测待完成</dt>
                <dd>{{ review.pendingMakeup }}</dd>
              </div>
            </dl>
            <p v-if="!review.ready" class="muted">
              本班考试、个人延时和自动交卷全部结算后，才能核对和调整。
            </p>
            <p v-else-if="review.scoresOpen" class="muted">
              分数已向学生公布，不能直接改分。原考和补测成绩仍可在正式成绩页核对。
            </p>
            <p v-else-if="!review.canAdjust" class="muted">本次没有已交卷答卷可以调整。</p>
            <section v-if="review.canAdjust" class="grade-adjustment">
              <h4>错题计分调整</h4>
              <p class="muted">
                送分给所有已交卷考生（含未作答）；不计分则同时扣除该题的满分。原始作答保留。
              </p>
              <el-form label-position="top">
                <div class="grade-controls">
                  <el-form-item label="选择题目">
                    <el-select v-model="questionId" filterable placeholder="选择需要调整的题目">
                      <el-option
                        v-for="(question, index) in review.questions"
                        :key="question.id"
                        :value="question.id"
                        :label="`第 ${index + 1} 题 · ${question.prompt || '图片题'} · ${question.points} 分${question.adjustment ? ' · ' + policyLabels[question.adjustment.policy] : ''}`"
                      />
                    </el-select>
                  </el-form-item>
                  <el-form-item label="处理方式">
                    <el-select v-model="policy">
                      <el-option
                        v-for="(label, value) in policyLabels"
                        :key="value"
                        :label="label"
                        :value="value"
                      />
                    </el-select>
                  </el-form-item>
                  <el-button :disabled="!questionId || writing" @click="previewAdjustment"
                    >预览影响</el-button
                  >
                </div>
                <template v-if="preview">
                  <p class="grade-preview-summary">
                    影响 {{ preview.affected }} / {{ preview.submitted }} 份答卷 · 满分
                    {{ preview.beforeMaximum }} → {{ preview.afterMaximum }} 分
                  </p>
                  <el-table :data="preview.changes" max-height="245" row-key="attemptId">
                    <el-table-column prop="studentName" label="学生" />
                    <el-table-column prop="before" label="调整前" width="125" />
                    <el-table-column prop="after" label="调整后" width="125" />
                  </el-table>
                  <el-form-item label="调整原因" class="grade-reason">
                    <el-input
                      v-model="reason"
                      maxlength="500"
                      placeholder="例如：题干存在歧义，给所有考生送分"
                    />
                  </el-form-item>
                  <el-button
                    type="warning"
                    :disabled="!reason.trim()"
                    :loading="writing"
                    @click="applyAdjustment"
                    >应用这次调整</el-button
                  >
                </template>
              </el-form>
            </section>
          </el-tab-pane>
          <el-tab-pane v-if="publication.purpose !== 'makeup'" label="正式成绩" name="official">
            <p class="muted">
              默认采用原考。可改选同一学生已交卷的补测；不会覆盖原考、补测的分数和答卷。
            </p>
            <el-table
              :data="review.officialRows"
              row-key="student_id"
              max-height="460"
              empty-text="暂无考生"
            >
              <el-table-column label="学生" min-width="135">
                <template #default="{ row }"
                  ><strong>{{ row.student_name }}</strong>
                  <p class="muted">{{ row.student_no }}</p></template
                >
              </el-table-column>
              <el-table-column label="选择计入的答卷" min-width="300">
                <template #default="{ row }">
                  <el-select
                    v-if="row.candidates.length"
                    v-model="officialSelections[row.student_id]"
                    placeholder="未设置正式成绩"
                  >
                    <el-option
                      v-for="candidate in row.candidates"
                      :key="candidate.attempt_id"
                      :value="candidate.attempt_id"
                      :label="candidateLabel(candidate)"
                    />
                  </el-select>
                  <span v-else class="muted">暂无已交卷答卷</span>
                </template>
              </el-table-column>
              <el-table-column
                label="已保存原因"
                prop="reason"
                min-width="150"
                show-overflow-tooltip
              />
              <el-table-column label="操作" width="95">
                <template #default="{ row }">
                  <el-button
                    link
                    type="primary"
                    :disabled="
                      !officialSelections[row.student_id] ||
                      row.official_attempt_id === officialSelections[row.student_id] ||
                      writing
                    "
                    @click="chooseOfficial(row)"
                    >保存</el-button
                  >
                </template>
              </el-table-column>
            </el-table>
          </el-tab-pane>
        </el-tabs>
      </template>
    </section>
    <template #footer>
      <el-button :loading="loading" @click="load">刷新</el-button>
      <el-button @click="visible = false">关闭</el-button>
      <el-button
        v-if="review?.requiresCheck && !review.verifiedAt"
        type="primary"
        :disabled="!review.ready || !!preview"
        :loading="writing"
        @click="confirmGrades"
        >确认成绩核对</el-button
      >
    </template>
  </el-dialog>
</template>

<style scoped>
.grade-body {
  min-height: 150px;
}
.grade-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.grade-header h3 {
  margin: 0 0 3px;
  font-size: 19px;
}
.grade-header p,
.el-table p {
  margin: 0;
}
.grade-metrics {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 10px;
  margin: 0 0 15px;
}
.grade-metrics div {
  padding: 12px 15px;
  background: var(--surface-subtle);
  border: 1px solid var(--border);
  border-radius: 8px;
}
.grade-metrics dd {
  margin: 4px 0 0;
  font-size: 21px;
  font-weight: 700;
}
.grade-adjustment {
  border-top: 1px solid var(--border);
  padding-top: 16px;
}
.grade-adjustment h4 {
  margin: 0;
}
.grade-adjustment p {
  margin: 8px 0;
}
.grade-controls {
  display: grid;
  grid-template-columns: minmax(260px, 1fr) minmax(130px, 200px) auto;
  gap: 12px;
  align-items: center;
}
.grade-controls > .el-button {
  margin-top: 10px;
}
.grade-reason {
  margin-top: 12px;
}
.grade-preview-summary {
  color: var(--brand);
  font-weight: 600;
}
</style>
