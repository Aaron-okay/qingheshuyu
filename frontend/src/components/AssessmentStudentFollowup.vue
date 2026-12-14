<script setup lang="ts">
import { ref, watch } from 'vue';
import { request, SessionExpiredError } from '../api';
import { assessmentTime } from '../assessment/managementTypes';
import type { AnalysisFollowup, FollowupPractice } from '../assessment/analysisInsights';

const props = defineProps<{ publicationId: string; studentId: string }>();
const open = defineModel<boolean>({ required: true });
const emit = defineEmits<{ view: [attemptId: string, name: string, title: string] }>();
const report = ref<AnalysisFollowup>();
const busy = ref(false);
const error = ref('');
const retry = ref(0);
const statusLabel = {
  submitted: '已交卷',
  grading_pending: '待批改',
  in_progress: '作答中',
  not_started: '未开始',
  closed: '结束未交卷',
};
watch(
  [open, () => props.publicationId, () => props.studentId, retry],
  async ([visible, publication, student], _, onCleanup) => {
    let active = true;
    onCleanup(() => {
      active = false;
    });
    if (!visible) return;
    report.value = undefined;
    error.value = '';
    busy.value = true;
    try {
      const result = await request<AnalysisFollowup>(
        `/assessment/publications/${publication}/analysis/students/${student}`,
      );
      if (active) report.value = result;
    } catch (cause) {
      if (active && !(cause instanceof SessionExpiredError))
        error.value = cause instanceof Error ? cause.message : '无法读取个人跟进。';
    } finally {
      if (active) busy.value = false;
    }
  },
  { immediate: true },
);

function viewAttempt(attempt: FollowupPractice) {
  if (!attempt.attemptId || !report.value) return;
  open.value = false;
  emit('view', attempt.attemptId, report.value.name, attempt.title);
}
</script>

<template>
  <el-dialog
    v-model="open"
    title="学生个人跟进"
    class="followup-dialog analysis-paper-dialog"
    width="min(1000px, 93vw)"
    top="6vh"
  >
    <p v-if="busy" role="status" class="followup-notice">正在读取本班相关任务…</p>
    <p v-else-if="error" role="alert" class="followup-notice">
      {{ error }} <button type="button" @click="retry++">重试</button>
    </p>
    <div v-else-if="report" class="followup-body">
      <header class="followup-person">
        <div>
          <h3>{{ report.name }}</h3>
          <p>{{ report.className }} · 答题编号 {{ report.studentNo }}</p>
        </div>
        <span>仅当前班级 · 每个任务取最近一次交卷</span>
      </header>
      <section class="followup-section" aria-labelledby="followup-repeated-title">
        <h3 id="followup-repeated-title">反复答错的知识点</h3>
        <p>只统计明确作答但答错的题；同一知识点至少在两份不同的非订正任务中出现错误。</p>
        <ul v-if="report.repeatedTopics.length" class="followup-topics">
          <li
            v-for="item in report.repeatedTopics"
            :key="JSON.stringify([item.label, item.chapter])"
          >
            <strong>{{ item.label }}</strong>
            <small
              >{{ item.chapter ? `${item.chapter} · ` : '' }}{{ item.tasks }} 次任务 ·
              {{ item.wrong }} 题次答错</small
            >
          </li>
        </ul>
        <p v-else class="followup-notice">当前范围内未发现反复答错的知识点，或可比较的任务不足。</p>
      </section>
      <section class="followup-section" aria-labelledby="followup-history-title">
        <h3 id="followup-history-title">
          {{ report.matchedByTopic ? '近期相关任务' : '本班近期任务' }}
        </h3>
        <p>
          {{
            report.matchedByTopic
              ? '按当前任务的章节或知识点匹配，最多显示 10 项。'
              : '当前任务未标注章节或知识点，展示本班近期任务，最多 10 项。'
          }}
        </p>
        <div v-if="report.history.length" class="followup-table-wrap">
          <table class="followup-table">
            <thead>
              <tr>
                <th scope="col">任务</th>
                <th scope="col">状态</th>
                <th scope="col">成绩</th>
                <th scope="col">答错</th>
                <th scope="col">未答</th>
                <th scope="col">订正后仍答错</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="attempt in report.history" :key="attempt.publicationId">
                <th scope="row">
                  <strong>{{ attempt.title }}</strong>
                  <small
                    >{{
                      attempt.purpose === 'correction'
                        ? '订正'
                        : attempt.mode === 'exam'
                          ? '考试'
                          : '练习'
                    }}
                    ·
                    {{
                      attempt.submittedAt
                        ? `交卷 ${assessmentTime(attempt.submittedAt)}`
                        : `开放 ${assessmentTime(attempt.opensAt)}`
                    }}</small
                  >
                </th>
                <td>{{ statusLabel[attempt.status] }}</td>
                <td>
                  {{ attempt.score === null ? '—' : `${attempt.score} / ${attempt.maximumScore}` }}
                </td>
                <td>{{ attempt.wrong ?? '—' }}</td>
                <td>{{ attempt.unanswered ?? '—' }}</td>
                <td :class="{ 'followup-still-wrong': (attempt.stillWrong ?? 0) > 0 }">
                  {{ attempt.stillWrong ?? '—' }}
                </td>
                <td>
                  <button v-if="attempt.attemptId" type="button" @click="viewAttempt(attempt)">
                    查看答卷</button
                  ><template v-else>—</template>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="followup-notice">暂无已开放的相关任务。</p>
        <p>
          「订正后仍答错」只计算原任务和订正都已作答且都答错的同一道题；没有可比答卷时显示「—」。
        </p>
      </section>
    </div>
  </el-dialog>
</template>

<style scoped>
.followup-body {
  max-height: calc(88vh - 78px);
  overflow-y: auto;
  scrollbar-gutter: stable;
  overscroll-behavior: contain;
}
.followup-person {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 12px 15px;
  color: #24342c;
  background: #e7eee4;
  border-radius: 10px;
}
.followup-person h3 {
  margin: 0;
  font-size: 18px;
}
.followup-person p,
.followup-person > span {
  margin: 3px 0 0;
  font-size: 12px;
  color: #646a5e;
}
.followup-section {
  display: grid;
  gap: 7px;
  margin-top: 18px;
  color: #24342c;
}
.followup-section h3 {
  margin: 0;
  font-size: 15px;
}
.followup-section p {
  margin: 0;
  color: #646a5e;
  font-size: 12px;
}
.followup-notice {
  margin: 0;
  padding: 9px 11px;
  background: #f3f2e9;
  color: #646a5e;
  border-radius: 7px;
  font-size: 13px;
}
.followup-topics {
  list-style: none;
  padding: 0;
  margin: 0;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.followup-topics li {
  display: grid;
  min-width: 0;
  gap: 4px;
  padding: 9px 11px;
  color: #694822;
  background: #fbf6ed;
  border: 1px solid #efe3d1;
  border-radius: 8px;
  overflow-wrap: anywhere;
}
.followup-topics small {
  font-size: 11px;
  color: #705a41;
}
.followup-table-wrap {
  overflow: auto;
}
.followup-table {
  width: 100%;
  border-collapse: collapse;
  text-align: left;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}
.followup-table th,
.followup-table td {
  padding: 9px 8px;
  border-bottom: 1px solid #e3dfd4;
}
.followup-table thead {
  background: #f3f2e9;
}
.followup-table tbody tr:hover {
  background: #f9f9f2;
}
.followup-table tbody th {
  width: 32%;
  overflow-wrap: anywhere;
}
.followup-table small {
  display: block;
  margin-top: 3px;
  color: #646a5e;
  font-weight: 400;
}
.followup-table td {
  white-space: nowrap;
}
.followup-table .followup-still-wrong {
  color: #8a4f18;
  font-weight: 650;
}
.followup-table button,
.followup-notice button {
  border: 0;
  background: none;
  padding: 2px;
  color: #275441;
  font: inherit;
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 3px;
}
</style>
