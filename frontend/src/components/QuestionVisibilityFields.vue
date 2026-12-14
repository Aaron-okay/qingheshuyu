<script setup lang="ts">
import { CircleHelp } from 'lucide-vue-next';

defineProps<{ courses: { id: string; name: string }[]; disabled?: boolean }>();
const course = defineModel<string>('course', { required: true });
const shared = defineModel<boolean>('shared', { required: true });
const help =
  '共享后，获授权的同科目教师可以查看和组卷，但不能修改原题；学生看不到题库。取消共享只影响后续选题，已发布试卷不变。';
</script>

<template>
  <section class="question-visibility" aria-label="科目与共享">
    <label class="visibility-course">
      <span>所属学科 <small v-if="shared">必选</small></span>
      <el-select
        v-model="course"
        filterable
        clearable
        :disabled="disabled"
        aria-label="题目科目"
        placeholder="选择题目所属学科"
      >
        <el-option v-for="item in courses" :key="item.id" :label="item.name" :value="item.id" />
      </el-select>
    </label>
    <div class="visibility-options">
      <div class="visibility-option">
        <el-checkbox v-model="shared" :disabled="disabled">共享给同科教师</el-checkbox>
        <el-tooltip
          placement="top"
          :trigger="['hover', 'focus']"
          :show-after="100"
          :hide-after="0"
          :content="help"
          popper-class="question-sharing-tooltip"
        >
          <button type="button" class="visibility-help" :aria-label="'共享说明：' + help">
            <CircleHelp :size="17" aria-hidden="true" />
          </button>
        </el-tooltip>
      </div>
      <small v-if="!courses.length" class="visibility-note"
        >尚未分配学科，可私有保存。如需共享，请联系管理员分配学科。</small
      >
      <small v-else class="visibility-note">{{
        shared ? '仅对获授权的同科目教师可见' : '仅本人和管理员可管理，不对其他教师开放'
      }}</small>
    </div>
  </section>
</template>

<style scoped>
.question-visibility {
  display: grid;
  grid-template-columns: minmax(160px, 1fr) minmax(220px, 1.25fr);
  gap: 1rem;
  align-items: center;
  padding: 0.75rem 0.9rem;
  margin: 0 0 0.8rem;
  border: 1px solid #dbe6dc;
  border-radius: 12px;
  background: #f4f7f1;
}
.visibility-course {
  display: grid;
  gap: 0.25rem;
  color: #203d30;
  font-size: 0.84rem;
  font-weight: 600;
}
.visibility-course small {
  margin-left: 0.25rem;
  font-weight: 400;
  color: #586a5d;
}
.visibility-options {
  min-width: 0;
}
.visibility-option {
  display: flex;
  align-items: center;
  gap: 4px;
}
.visibility-help {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: #4a6252;
  cursor: help;
  transition:
    background-color 0.16s ease,
    color 0.16s ease;
}
.visibility-help:hover,
.visibility-help:focus-visible {
  background: #dce9de;
  color: #1e5038;
}
.visibility-help:focus-visible {
  outline: 2px solid #347756;
  outline-offset: 2px;
}
.visibility-note {
  display: block;
  line-height: 1.45;
  color: #4b5e51;
}
@media (prefers-reduced-motion: reduce) {
  .visibility-help {
    transition: none;
  }
}
</style>
<style>
.question-sharing-tooltip {
  max-width: 285px;
  line-height: 1.55;
}
</style>
