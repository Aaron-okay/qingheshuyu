<script setup lang="ts">
import { computed } from 'vue';
import { CircleCheck, RefreshCw } from 'lucide-vue-next';
import {
  assessmentTime,
  type AssessmentCloseReceipt,
  type Publication,
} from '../assessment/managementTypes';

const props = defineProps<{
  task: Publication;
  receipt: AssessmentCloseReceipt;
  refreshing: boolean;
}>();
const open = defineModel<boolean>({ required: true });
const emit = defineEmits<{ refresh: []; roster: []; makeup: []; closed: [] }>();
const title = computed(() => (props.task.mode === 'exam' ? '已结束本班考试' : '已结束本班练习'));
const hasUnsubmitted = computed(() => props.receipt.unsubmittedStudentIds.length > 0);
const canMakeup = computed(
  () => hasUnsubmitted.value && props.task.mode === 'exam' && props.task.purpose !== 'makeup',
);
</script>

<template>
  <el-dialog
    v-model="open"
    title="收卷结果"
    width="600"
    :close-on-click-modal="false"
    @closed="emit('closed')"
  >
    <header class="receipt-header">
      <span class="receipt-check"><CircleCheck :size="24" aria-hidden="true" /></span>
      <div>
        <h3>{{ title }}</h3>
        <p>{{ task.class_name }} · {{ task.title }}</p>
      </div>
    </header>
    <dl class="receipt-counts" aria-label="本班实际收卷人数">
      <div>
        <dt>已交卷</dt>
        <dd>{{ receipt.counts.submitted }} <small>人</small></dd>
      </div>
      <div>
        <dt>作答未交</dt>
        <dd>{{ receipt.counts.unsubmitted }} <small>人</small></dd>
      </div>
      <div>
        <dt>未开始</dt>
        <dd>{{ receipt.counts.notStarted }} <small>人</small></dd>
      </div>
    </dl>
    <p v-if="receipt.counts.settling" class="receipt-pending">
      另有 <strong>{{ receipt.counts.settling }} 人</strong>已到时，正在等待系统结算。
      他们暂不计入未交卷名单，也不会被选入补测。
    </p>
    <p v-else-if="!hasUnsubmitted" class="receipt-all-done">本班没有未交卷的学生。</p>
    <div class="receipt-update">
      <span role="status">统计时间：{{ assessmentTime(receipt.countedAt) }}</span>
      <el-button link type="primary" :loading="refreshing" @click="emit('refresh')">
        <RefreshCw :size="14" aria-hidden="true" />刷新统计
      </el-button>
    </div>
    <template #footer>
      <el-button :type="hasUnsubmitted ? undefined : 'primary'" @click="open = false">
        完成
      </el-button>
      <el-button
        v-if="hasUnsubmitted"
        :type="canMakeup ? undefined : 'primary'"
        @click="emit('roster')"
      >
        查看未交卷名单
      </el-button>
      <el-button v-if="canMakeup" type="primary" @click="emit('makeup')">安排补测</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.receipt-header {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}
.receipt-check {
  display: grid;
  flex: none;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: 13px;
  background: #e6f1e8;
  color: #2a6546;
}
.receipt-header h3 {
  margin: 0;
  color: var(--el-text-color-primary);
  font-size: 17px;
}
.receipt-header p {
  margin: 4px 0 0;
  color: var(--el-text-color-regular);
  overflow-wrap: anywhere;
}
.receipt-counts {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin: 0;
}
.receipt-counts > div {
  padding: 11px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  background: var(--el-fill-color-light);
}
.receipt-counts dd {
  margin: 2px 0 0;
  color: var(--el-text-color-primary);
  font-size: 25px;
  font-variant-numeric: tabular-nums;
  font-weight: 650;
}
.receipt-counts small {
  font-size: 12px;
  font-weight: 400;
}
.receipt-pending,
.receipt-all-done {
  margin: 12px 0 0;
  padding: 9px 11px;
  border-radius: 8px;
  line-height: 1.6;
}
.receipt-pending {
  background: var(--el-color-warning-light-9);
  color: #765019;
}
.receipt-all-done {
  background: #eef5ef;
  color: #2a6546;
}
.receipt-update {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  margin-top: 12px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.receipt-update svg {
  margin-right: 4px;
}
</style>
