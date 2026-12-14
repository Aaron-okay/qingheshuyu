<script setup lang="ts">
import { computed } from 'vue';
import AssessmentBarChart from './AssessmentBarChart.vue';
import type { AssessmentChartOption } from '../assessment/analysisCharts';
import { type GradeThresholds, summarizeGrades } from '../assessment/gradeThresholds';

const props = defineProps<{
  thresholds: GradeThresholds;
  summary: ReturnType<typeof summarizeGrades>;
}>();
const percentage = (count: number) =>
  props.summary.total ? `${((count * 100) / props.summary.total).toFixed(1)}%` : '—';
const bands = computed(() => {
  const { pass, excellent, top } = props.thresholds;
  const { below, passed, excellent: excellentCount, top: topCount } = props.summary.counts;
  return [
    { name: '不及格', range: `低于 ${pass}%`, value: below, color: '#9a6d61' },
    { name: '及格档', range: `${pass}% 至低于 ${excellent}%`, value: passed, color: '#93a58e' },
    {
      name: '优秀档',
      range: `${excellent}% 至低于 ${top}%`,
      value: excellentCount,
      color: '#4f725d',
    },
    {
      name: top === 100 ? '满分' : '满分档',
      range: `达到 ${top}%`,
      value: topCount,
      color: '#c49451',
    },
  ];
});
const rates = computed(() => {
  const { below, passed, excellent, top } = props.summary.counts;
  return [
    { label: '及格率', count: passed + excellent + top, threshold: `≥ ${props.thresholds.pass}%` },
    { label: '优秀率', count: excellent + top, threshold: `≥ ${props.thresholds.excellent}%` },
    {
      label: props.thresholds.top === 100 ? '满分率' : '满分档占比',
      count: top,
      threshold: `≥ ${props.thresholds.top}%`,
    },
    { label: '不及格率', count: below, threshold: `< ${props.thresholds.pass}%` },
  ];
});
const chart = computed<AssessmentChartOption>(() => ({
  animation: false,
  tooltip: {
    trigger: 'item',
    confine: true,
    renderMode: 'richText',
    formatter: '{b}：{c} 人（{d}%）',
  },
  series: [
    {
      type: 'pie',
      center: ['50%', '50%'],
      radius: ['64%', '92%'],
      label: { show: false },
      itemStyle: { borderColor: '#fcfaf5', borderWidth: 2, borderRadius: 4 },
      data: bands.value
        .filter(({ value }) => value > 0)
        .map(({ name, value, color }) => ({
          name,
          value,
          itemStyle: { color },
        })),
    },
  ],
}));
</script>

<template>
  <section class="grade-overview" aria-labelledby="grade-overview-heading">
    <header>
      <h2 id="grade-overview-heading">成绩等级</h2>
      <p>只统计已判分答卷。及格率包含优秀和满分，环图中每人只计入一个档位。</p>
    </header>
    <div class="grade-overview-body">
      <div class="grade-ring">
        <AssessmentBarChart
          v-if="summary.total"
          :option="chart"
          :description="bands.map(({ name, value }) => `${name} ${value} 人`).join('，')"
        />
        <div v-else class="grade-ring-empty" aria-hidden="true"></div>
        <div class="grade-total">
          <strong>{{ summary.total }}</strong
          ><small>已判分人数</small>
        </div>
      </div>
      <ul class="grade-bands" aria-label="各档人数">
        <li v-for="band in bands" :key="band.name">
          <i :style="{ background: band.color }" aria-hidden="true"></i>
          <span
            >{{ band.name }} <small>{{ band.range }}</small></span
          ><b>{{ band.value }} 人</b>
        </li>
      </ul>
      <dl class="grade-rates" aria-label="成绩等级比率">
        <div v-for="rate in rates" :key="rate.label">
          <dt>{{ rate.label }}</dt>
          <dd>{{ percentage(rate.count) }}</dd>
          <small>{{ rate.threshold }} · {{ rate.count }} 人</small>
        </div>
      </dl>
    </div>
  </section>
</template>

<style scoped>
.grade-overview {
  padding: 16px 20px;
  border: 1px solid #e3dfd3;
  border-radius: 14px;
  background: #fbfaf5;
  color: #24342c;
}
.grade-overview header h2 {
  margin: 0 0 4px;
  font-size: 18px;
}
.grade-overview header p {
  margin: 0;
  color: #5b655c;
  font-size: 12px;
}
.grade-overview-body {
  display: grid;
  grid-template-columns: 150px minmax(190px, 1fr) minmax(238px, 1fr);
  align-items: center;
  gap: 12px 15px;
  margin-top: 9px;
}
.grade-ring {
  position: relative;
  --assessment-chart-height: 145px;
}
.grade-ring-empty {
  width: 119px;
  height: 119px;
  margin: 13px auto;
  border: 15px solid #e9e4d8;
  border-radius: 50%;
}
.grade-total {
  position: absolute;
  inset: 0;
  display: grid;
  align-content: center;
  justify-items: center;
  pointer-events: none;
}
.grade-total strong,
.grade-rates dd {
  font-variant-numeric: tabular-nums;
}
.grade-total strong {
  font-size: 26px;
  line-height: 1.15;
}
.grade-total small,
.grade-bands small,
.grade-rates small {
  color: #5b655c;
  font-size: 11px;
}
.grade-bands {
  display: grid;
  gap: 9px;
  margin: 0;
  padding: 0 12px 0 0;
  list-style: none;
}
.grade-bands li {
  display: grid;
  grid-template-columns: 9px 1fr auto;
  align-items: center;
  gap: 8px;
  font-size: 12px;
}
.grade-bands i {
  width: 9px;
  height: 9px;
  border-radius: 3px;
}
.grade-bands b {
  font-variant-numeric: tabular-nums;
  font-weight: 600;
}
.grade-rates {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px 12px;
  border-left: 1px solid #e3dfd3;
  margin: 0;
  padding-left: 17px;
}
.grade-rates dt {
  font-size: 12px;
}
.grade-rates dd {
  margin: 2px 0;
  font-size: 22px;
  font-weight: 690;
  line-height: 1.12;
}
@media (max-width: 1040px) {
  .grade-overview-body {
    grid-template-columns: 135px 1fr;
  }
  .grade-rates {
    grid-column: 1 / -1;
    grid-template-columns: repeat(4, 1fr);
    border-left: 0;
    border-top: 1px solid #e3dfd3;
    padding: 10px 0 0;
  }
}
</style>
