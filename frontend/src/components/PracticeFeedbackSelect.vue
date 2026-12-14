<script setup lang="ts">
import {
  practiceFeedbackLabels,
  practiceFeedbackNotes,
  type PracticeFeedback,
} from '../assessment/answerModel';

const feedback = defineModel<PracticeFeedback>({ required: true });
const options: PracticeFeedback[] = ['score_and_explanation', 'score_only'];
</script>

<template>
  <el-form-item label="交卷后学生可查看">
    <el-radio-group v-model="feedback" aria-label="交卷后学生可查看">
      <el-radio-button v-for="option in options" :key="option" :value="option">
        {{ practiceFeedbackLabels[option] }}
      </el-radio-button>
    </el-radio-group>
    <p v-if="!options.includes(feedback)" class="feedback-note muted">
      当前使用旧版设置：{{ practiceFeedbackLabels[feedback] }}。不修改时仍按原设置执行。
    </p>
    <p v-else class="feedback-note muted">{{ practiceFeedbackNotes[feedback] }}</p>
  </el-form-item>
</template>

<style scoped>
.feedback-note {
  flex-basis: 100%;
  margin: 5px 0 0;
  line-height: 1.5;
  font-size: 13px;
}
</style>
