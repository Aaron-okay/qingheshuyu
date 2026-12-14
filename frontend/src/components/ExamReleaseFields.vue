<script setup lang="ts">
import { computed } from 'vue';
import {
  examScoreReleaseLabels,
  examReviewReleaseLabels,
  type ExamScoreRelease,
  type ExamReviewRelease,
} from '../assessment/answerModel';

const score = defineModel<ExamScoreRelease>('score', { required: true });
const review = defineModel<ExamReviewRelease>('review', { required: true });
const gradeCheck = defineModel<boolean>('gradeCheck', { required: true });
const feedback = computed({
  get: () => (review.value === 'never' ? 'score_only' : 'full'),
  set: (value: string) => {
    if (value === 'score_only') review.value = 'never';
    else if (review.value === 'never') review.value = 'manual';
  },
});
</script>

<template>
  <div class="exam-release-fields">
    <el-form-item label="公布成绩">
      <el-select v-model="score" aria-label="公布成绩">
        <el-option
          v-for="(label, value) in examScoreReleaseLabels"
          :key="value"
          :label="label"
          :value="value"
        />
      </el-select>
    </el-form-item>
    <el-form-item label="交卷反馈">
      <el-radio-group v-model="feedback" aria-label="考试交卷反馈">
        <el-radio value="full">查看答案、解析和分数</el-radio>
        <el-radio value="score_only">只看分数</el-radio>
      </el-radio-group>
    </el-form-item>
    <el-form-item v-if="feedback === 'full'" label="何时开放答案与解析">
      <el-select v-model="review" aria-label="开放答案与解析">
        <el-option
          v-for="value in ['after_batch', 'manual'] as const"
          :key="value"
          :label="examReviewReleaseLabels[value]"
          :value="value"
        />
      </el-select>
    </el-form-item>
  </div>
  <el-checkbox v-if="score !== 'on_submit'" v-model="gradeCheck">成绩公布前由教师核对</el-checkbox>
  <p class="muted exam-release-help">
    各班独立公布，答案与解析不早于本班成绩。若多个班错峰使用同一套题，建议分班组卷，避免先结束的班级透露答案。
  </p>
</template>

<style scoped>
.exam-release-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.exam-release-fields :deep(.el-form-item) {
  margin-bottom: 6px;
}
.exam-release-fields :deep(.el-select) {
  width: 100%;
}
.exam-release-help {
  margin: 0 0 16px;
  font-size: 13px;
}
</style>
