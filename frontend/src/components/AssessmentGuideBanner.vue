<script setup lang="ts">
import { computed } from 'vue';
import { ArrowRight, Check, ListChecks } from 'lucide-vue-next';
import { guideLabels, guideSteps } from '../assessment/assessmentGuide';
import { useAssessmentGuide } from '../assessment/useAssessmentGuide';

const props = defineProps<{
  home?: boolean;
  unavailable?: boolean;
  noClasses?: boolean;
  nextTabLabel?: string;
}>();
const emit = defineEmits<{ action: []; 'file-ready': [] }>();
const { progress, active, saveError, advance, retry, spotlightAvailable, spotlightEnabled } =
  useAssessmentGuide();
const details = {
  template: {
    title: '准备题目模板',
    description: '从题库右上角下载中文模板，保留表头，替换示例题。',
  },
  import: {
    title: '预览并导入题目',
    description: '点击「批量导入」，上传文件。先检查预览，再确认导入。',
  },
  publish: {
    title: '组卷并预览',
    description: '在「班级发布」新建任务，选题、选班后查看学生视角。',
  },
  review: {
    title: '核对发布信息',
    description: '核对班级、开放时间和可登录人数，再确认发布。',
  },
};
const current = computed(() =>
  guideSteps.indexOf(progress.value?.step as (typeof guideSteps)[number]),
);
const content = computed(() =>
  current.value < 0 ? undefined : details[guideSteps[current.value]!],
);
const resumeLabel = computed(() => (current.value === 0 ? '开始引导' : '继续引导'));
const classWarning = computed(() => !props.home && props.noClasses && current.value >= 2);
</script>

<template>
  <section v-if="active && content" class="guide-banner" aria-label="首次发布引导">
    <div class="guide-intro">
      <div class="guide-icon"><ListChecks :size="20" aria-hidden="true" /></div>
      <div>
        <p class="guide-eyebrow">
          教师发布引导<span v-if="!home"> · 第 {{ current + 1 }} 步，共 4 步</span>
        </p>
        <h2>{{ home ? '发布第一份练习或考试' : content.title }}</h2>
        <p>
          {{
            home ? '四步完成题目导入、试卷预览和班级发布。确认前不会发布。' : content.description
          }}
        </p>
        <p v-if="classWarning" class="guide-warning" data-assessment-spotlight="publish-no-class">
          当前学期没有可发布的班级。可切换学期，或请管理员分配任教班级。
        </p>
        <button v-if="saveError" type="button" class="guide-text guide-warning" @click="retry">
          引导进度未同步，点击重试
        </button>
      </div>
    </div>
    <ol v-if="!home" class="guide-steps" aria-label="引导进度">
      <li
        v-for="(label, index) in guideLabels"
        :key="label"
        :aria-current="index === current ? 'step' : undefined"
        :class="{ 'is-current': index === current, 'is-done': index < current }"
      >
        <span aria-hidden="true"
          ><Check v-if="index < current" :size="12" />{{ index < current ? '' : index + 1 }}</span
        >
        {{ label }}
      </li>
    </ol>
    <div class="guide-actions">
      <el-button v-if="home" type="primary" @click="emit('action')">
        {{ resumeLabel }}<ArrowRight :size="14" aria-hidden="true" />
      </el-button>
      <button
        v-if="!home && current === 0"
        type="button"
        class="guide-text"
        @click="emit('file-ready')"
      >
        我已有模板
      </button>
      <button
        v-if="!home && !unavailable && (spotlightAvailable || nextTabLabel)"
        type="button"
        class="guide-text"
        @click="emit('action')"
      >
        {{
          nextTabLabel ? `前往${nextTabLabel}` : spotlightEnabled ? '重看本步提示' : '显示步骤提示'
        }}
      </button>
      <button type="button" class="guide-text" @click="advance({ type: 'dismiss' })">
        跳过引导
      </button>
    </div>
  </section>
  <p v-else-if="saveError" class="guide-retry">
    <button type="button" class="guide-text guide-warning" @click="retry">
      引导进度未同步，点击重试
    </button>
  </p>
</template>

<style scoped>
.guide-banner {
  box-sizing: border-box;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  column-gap: 24px;
  row-gap: 14px;
  margin: 0 0 18px;
  padding: 17px 20px;
  border: 1px solid #d5e2d6;
  border-radius: 16px;
  background: #f8faf4;
  color: #193a31;
}
.guide-intro {
  display: flex;
  align-items: flex-start;
  gap: 13px;
  flex: 1 1 420px;
}
.guide-icon {
  display: grid;
  place-items: center;
  flex: 0 0 38px;
  height: 38px;
  border-radius: 11px;
  background: #e5eddf;
  color: #256048;
}
.guide-intro h2 {
  margin: 2px 0 4px;
  font-size: 17px;
  line-height: 1.4;
}
.guide-intro p {
  margin: 0;
  color: #506358;
  font-size: 13px;
  line-height: 1.5;
}
.guide-intro .guide-eyebrow {
  color: #31654c;
  font-size: 12px;
  font-weight: 650;
}
.guide-steps {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 13px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.guide-steps li {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: #53635a;
}
.guide-steps li > span {
  display: grid;
  place-items: center;
  width: 17px;
  height: 17px;
  border-radius: 50%;
  border: 1px solid #cbd9cf;
  font-variant-numeric: tabular-nums;
}
.guide-steps .is-done > span {
  background: #e4eee5;
  color: #235841;
}
.guide-steps .is-current {
  color: #235841;
  font-weight: 700;
}
.guide-steps .is-current > span {
  background: #285c43;
  color: #fff;
  border-color: #285c43;
}
.guide-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.guide-actions .el-button :deep(span) {
  gap: 6px;
}
.guide-text {
  appearance: none;
  background: none;
  border: 0;
  padding: 5px 1px;
  color: #41614f;
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}
.guide-text:hover {
  text-decoration: underline;
  text-underline-offset: 3px;
}
.guide-text:focus-visible {
  outline: 2px solid #2d6a4b;
  outline-offset: 3px;
  border-radius: 3px;
}
.guide-intro .guide-warning,
.guide-text.guide-warning {
  color: #7b4d20;
  margin-top: 5px;
}
.guide-retry {
  margin: 0 0 10px;
}
</style>
