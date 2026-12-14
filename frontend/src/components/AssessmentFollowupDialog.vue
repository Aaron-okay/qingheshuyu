<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { request, runAction } from '../api';
import type { Publication } from '../assessment/managementTypes';
import {
  defaultPracticeFeedback,
  type ExamReviewRelease,
  type ExamScoreRelease,
  type PracticeFeedback,
} from '../assessment/answerModel';
import PracticeFeedbackSelect from './PracticeFeedbackSelect.vue';
import ExamReleaseFields from './ExamReleaseFields.vue';

const props = defineProps<{
  source: Pick<
    Publication,
    | 'id'
    | 'title'
    | 'class_name'
    | 'duration_minutes'
    | 'exam_score_release'
    | 'exam_review_release'
    | 'practice_feedback'
  >;
  kind: 'correction' | 'makeup';
  questions?: { id: string; label: string }[];
  recommendedQuestionIds?: string[];
  preselectedStudentIds?: string[];
  lectureDraftRevision?: number;
}>();
const visible = defineModel<boolean>({ required: true });
const emit = defineEmits<{ created: [id: string] }>();
const isMakeup = computed(() => props.kind === 'makeup');
const suffix = computed(() => (isMakeup.value ? '补测' : '订正练习'));
const now = Date.now();
const form = reactive({
  title: `${props.source.title.slice(0, 110)} · ${suffix.value}`,
  opensAt: new Date(now - 60_000),
  closesAt: new Date(now + (isMakeup.value ? 1 : 7) * 86_400_000),
  durationMinutes: props.source.duration_minutes,
  examScoreRelease: (props.source.exam_score_release ?? 'after_class') as ExamScoreRelease,
  examReviewRelease: (props.source.exam_review_release === 'never'
    ? 'never'
    : 'manual') as ExamReviewRelease,
  requireGradeReview: true,
  practiceFeedback: (props.source.practice_feedback ?? defaultPracticeFeedback) as PracticeFeedback,
});
const selected = ref<string[]>([
  ...(isMakeup.value ? (props.preselectedStudentIds ?? []) : (props.recommendedQuestionIds ?? [])),
]);
const participants = ref<{ id: string; name: string; student_no: string }[]>([]);
const loading = ref(false);
const submitting = ref(false);

async function loadParticipants() {
  loading.value = true;
  await runAction(async () => {
    participants.value = await request(`/assessment/publications/${props.source.id}/participants`);
    const availableIds = new Set(participants.value.map((student) => student.id));
    selected.value = selected.value.filter((id) => availableIds.has(id));
  });
  loading.value = false;
}
onMounted(() => {
  if (isMakeup.value) void loadParticipants();
});
async function createTask() {
  submitting.value = true;
  let createdId = '';
  const ok = await runAction(async () => {
    const result = await request<{ id: string }>(
      `/assessment/publications/${props.source.id}/${props.lectureDraftRevision === undefined ? props.kind : 'lecture-draft/publish'}`,
      'POST',
      {
        ...form,
        practiceFeedback: isMakeup.value ? undefined : form.practiceFeedback,
        opensAt: new Date(form.opensAt).toISOString(),
        closesAt: new Date(form.closesAt).toISOString(),
        draftRevision: props.lectureDraftRevision,
        [isMakeup.value ? 'studentIds' : 'questionKeys']: selected.value,
      },
    );
    createdId = result.id;
  }, `已发布${suffix.value}`);
  submitting.value = false;
  if (ok) {
    visible.value = false;
    emit('created', createdId);
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="isMakeup ? '安排补测' : '生成订正练习'"
    width="680"
    :close-on-click-modal="false"
  >
    <p class="followup-origin">原任务 · {{ source.title }}（{{ source.class_name }}）</p>
    <el-form label-position="top">
      <el-form-item label="任务名称"
        ><el-input v-model="form.title" maxlength="120"
      /></el-form-item>
      <el-form-item v-if="isMakeup" label="补测学生">
        <el-select
          v-model="selected"
          multiple
          filterable
          collapse-tags
          :loading="loading"
          :disabled="loading"
          placeholder="从原考试名单选择学生"
        >
          <el-option
            v-for="student in participants"
            :key="student.id"
            :value="student.id"
            :label="`${student.name} · ${student.student_no}`"
          />
        </el-select>
      </el-form-item>
      <el-form-item v-else label="订正题目">
        <el-select
          v-model="selected"
          multiple
          filterable
          collapse-tags
          :disabled="lectureDraftRevision !== undefined"
          placeholder="从原任务选择要订正的题目"
        >
          <el-option
            v-for="question in questions"
            :key="question.id"
            :value="question.id"
            :label="question.label"
          />
        </el-select>
      </el-form-item>
      <div class="followup-time">
        <el-form-item label="开放开始"
          ><el-date-picker v-model="form.opensAt" type="datetime"
        /></el-form-item>
        <el-form-item label="开放结束"
          ><el-date-picker v-model="form.closesAt" type="datetime"
        /></el-form-item>
      </div>
      <div class="followup-time">
        <el-form-item label="限时（分钟）"
          ><el-input-number v-model="form.durationMinutes" :min="1" :max="180" :precision="0"
        /></el-form-item>
      </div>
      <ExamReleaseFields
        v-if="isMakeup"
        v-model:score="form.examScoreRelease"
        v-model:review="form.examReviewRelease"
        v-model:grade-check="form.requireGradeReview"
      />
      <PracticeFeedbackSelect v-else v-model="form.practiceFeedback" />
    </el-form>
    <p class="followup-origin">
      {{
        isMakeup
          ? '补测会生成独立任务，只发布给选中的学生。'
          : '会按原题与原分值发布给本班当前在册学生，可在学情分析中对照两次答题结果。'
      }}
    </p>
    <template #footer>
      <el-button :disabled="submitting" @click="visible = false">取消</el-button>
      <el-button
        type="primary"
        :loading="submitting"
        :disabled="
          loading ||
          (isMakeup && !participants.length) ||
          !form.title.trim() ||
          !selected.length ||
          !form.opensAt ||
          !form.closesAt
        "
        @click="createTask"
        >发布{{ suffix }}</el-button
      >
    </template>
  </el-dialog>
</template>

<style scoped>
.followup-origin {
  margin: 0 0 13px;
  color: var(--muted);
  font-size: 13px;
}
.followup-time {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.el-select {
  width: 100%;
}
</style>
