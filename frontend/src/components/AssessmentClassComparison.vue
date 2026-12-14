<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { request, SessionExpiredError } from '../api';
import { ratioText, type ClassAnalysisComparison } from '../assessment/analysisInsights';

const props = defineProps<{ publicationId: string; attemptBasis: string; refreshKey: number }>();
const emit = defineEmits<{ open: [publicationId: string] }>();
const report = ref<ClassAnalysisComparison>();
const loading = ref(false);
const error = ref('');
const retry = ref(0);
const selectedIndex = ref(0);
const topic = computed(() => report.value?.topics[selectedIndex.value]);
watch(
  [() => props.publicationId, () => props.attemptBasis, () => props.refreshKey, retry],
  async ([id, basis], previous, onCleanup) => {
    let active = true;
    onCleanup(() => {
      active = false;
    });
    if (previous?.[0] !== id) selectedIndex.value = 0;
    report.value = undefined;
    error.value = '';
    loading.value = Boolean(id);
    if (!id) return;
    try {
      const result = await request<ClassAnalysisComparison>(
        `/assessment/publications/${id}/analysis/compare?attemptBasis=${basis}`,
      );
      if (!active) return;
      if (!result.topics[selectedIndex.value]) selectedIndex.value = 0;
      report.value = result;
    } catch (cause) {
      if (active && !(cause instanceof SessionExpiredError))
        error.value = cause instanceof Error ? cause.message : '无法读取跨班对比。';
    } finally {
      if (active) loading.value = false;
    }
  },
  { immediate: true },
);
</script>

<template>
  <section class="compare-board" aria-labelledby="assessment-cross-title">
    <header class="compare-header">
      <div>
        <h2 id="assessment-cross-title">同一任务跨班对比</h2>
        <p>只纳入同一发布批次、同一试卷版本且有查看权限的班级；不按成绩排名。</p>
      </div>
      <span v-if="report" class="compare-tag">{{
        report.attemptBasis === 'first' ? '首次交卷' : '最近一次交卷'
      }}</span>
    </header>
    <p v-if="loading" class="compare-empty" role="status">正在汇总各班数据…</p>
    <p v-else-if="error" class="compare-empty" role="alert">
      {{ error }} <button type="button" @click="retry++">重试</button>
    </p>
    <template v-else-if="report">
      <p v-if="report.classes.length < 2" class="compare-empty">
        当前任务没有其他可对比班级。请在上方选择发布给多个班级的任务。
      </p>
      <template v-else>
        <div class="compare-topic">
          <label for="analysis-class-topic">知识点</label>
          <select v-if="topic" id="analysis-class-topic" v-model="selectedIndex">
            <option v-for="(item, index) in report.topics" :key="index" :value="index">
              {{ item.label }}{{ item.chapter ? ` · ${item.chapter}` : '' }}
            </option>
          </select>
          <span v-if="topic">共 {{ topic.questionCount }} 道题 · 题次 = 对应题数 × 交卷人数</span>
        </div>
        <div class="compare-table-wrap">
          <table class="compare-table">
            <thead>
              <tr>
                <th scope="col">班级</th>
                <th scope="col">交卷率</th>
                <th scope="col">平均得分率</th>
                <th v-if="topic" scope="col">知识点 · 答对</th>
                <th v-if="topic" scope="col">答错 / 未答</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in report.classes" :key="row.publicationId">
                <th scope="row">
                  {{ row.className }}
                  <span v-if="row.publicationId === publicationId" class="compare-reference"
                    >参考班级</span
                  >
                </th>
                <td>
                  <div class="compare-progress">
                    <span
                      ><strong>{{ ratioText(row.submitted, row.assigned) }}</strong>
                      <small>{{ row.submitted }}/{{ row.assigned }} 人</small></span
                    >
                    <progress
                      v-if="row.assigned"
                      :value="row.submitted"
                      :max="row.assigned"
                      :aria-label="`${row.className}交卷进度`"
                    />
                  </div>
                </td>
                <td>
                  <strong v-if="row.averagePercent !== null"
                    >{{ row.averagePercent.toFixed(1) }}%</strong
                  >
                  <span v-else class="compare-muted">{{
                    row.submitted < report.minimumSample ? '数据不足' : '—'
                  }}</span>
                </td>
                <template v-if="topic">
                  <template v-if="row.topics[selectedIndex]">
                    <td>
                      <strong>{{
                        ratioText(
                          row.topics[selectedIndex].correct,
                          topic.questionCount * row.submitted,
                        )
                      }}</strong>
                    </td>
                    <td>
                      {{ row.topics[selectedIndex].wrong }} /
                      {{ row.topics[selectedIndex].unanswered }} 题次
                    </td>
                  </template>
                  <td v-else colspan="2" class="compare-muted">数据不足</td>
                </template>
                <td>
                  <button
                    type="button"
                    class="compare-link"
                    @click="emit('open', row.publicationId)"
                  >
                    查看本班
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p class="compare-note">
          已交卷少于
          {{ report.minimumSample }} 人的班级只显示交卷情况，不比较得分和知识点。<template
            v-if="report.limited"
            >只展示前 {{ report.classes.length }} 个有权查看的班级。</template
          >
        </p>
      </template>
    </template>
  </section>
</template>

<style scoped>
.compare-board {
  display: grid;
  gap: 14px;
  padding: 18px;
  border: 1px solid var(--analysis-line);
  border-radius: 12px;
  background: var(--analysis-paper);
}
.compare-header,
.compare-topic {
  display: flex;
  align-items: center;
  gap: 8px 12px;
  flex-wrap: wrap;
}
.compare-header {
  justify-content: space-between;
}
.compare-header h2 {
  margin: 0 0 4px;
  font-size: 19px;
}
.compare-header p,
.compare-note,
.compare-topic span {
  margin: 0;
  color: var(--analysis-muted);
  font-size: 12px;
}
.compare-tag,
.compare-reference {
  padding: 3px 6px;
  border-radius: 5px;
  background: #e7eee4;
  color: #275441;
  font-size: 11px;
  font-weight: 500;
}
.compare-topic {
  font-size: 13px;
}
.compare-topic select {
  max-width: min(300px, 52vw);
  min-height: 33px;
  padding: 4px 9px;
  border: 1px solid var(--analysis-line);
  border-radius: 7px;
  background: var(--analysis-paper);
  color: var(--analysis-ink);
  font: inherit;
}
.compare-table-wrap {
  overflow: auto;
}
.compare-table {
  width: 100%;
  border-collapse: collapse;
  text-align: left;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}
.compare-table th,
.compare-table td {
  padding: 10px 9px;
  border-bottom: 1px solid var(--analysis-line);
}
.compare-table thead {
  background: #f3f2e9;
}
.compare-table tbody tr:hover {
  background: #f9f9f2;
}
.compare-progress {
  display: grid;
  gap: 4px;
  white-space: nowrap;
}
.compare-progress small,
.compare-muted {
  color: var(--analysis-muted);
  font-size: 12px;
}
.compare-progress small {
  margin-inline-start: 5px;
}
.compare-progress progress {
  width: min(100%, 100px);
  height: 5px;
  border: 0;
  border-radius: 4px;
  background: #eae9e0;
  color: #5c7862;
}
.compare-progress progress::-webkit-progress-bar {
  border-radius: 4px;
  background: #eae9e0;
}
.compare-progress progress::-webkit-progress-value {
  border-radius: 4px;
  background: #5c7862;
}
.compare-empty {
  padding: 10px 12px;
  margin: 0;
  border-radius: 8px;
  background: #f3f2e9;
  color: var(--analysis-muted);
  font-size: 13px;
}
.compare-board button.compare-link {
  padding: 5px 8px;
  border: 1px solid var(--analysis-line);
  border-radius: 6px;
  background: var(--analysis-paper);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 3px;
  color: var(--analysis-accent);
}
.compare-board button.compare-link:hover {
  background: #e7eee4;
}
.compare-board :is(button, select):focus-visible {
  outline: 2px solid var(--analysis-accent);
  outline-offset: 2px;
}
</style>
