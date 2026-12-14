<script setup lang="ts">
import { init, use, type EChartsType } from 'echarts/core';
import { BarChart, LineChart, PieChart } from 'echarts/charts';
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components';
import { SVGRenderer } from 'echarts/renderers';
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import type { AssessmentChartOption } from '../assessment/analysisCharts';

use([BarChart, LineChart, PieChart, GridComponent, LegendComponent, TooltipComponent, SVGRenderer]);

const props = defineProps<{ option: AssessmentChartOption; description: string }>();
const emit = defineEmits<{ select: [index: number] }>();
const container = ref<HTMLElement>();
let chart: EChartsType | undefined;
let observer: ResizeObserver | undefined;

onMounted(() => {
  const element = container.value;
  if (!element) return;
  observer = new ResizeObserver(() => {
    if (!element.clientWidth || !element.clientHeight) return;
    if (chart) {
      chart.resize();
      return;
    }
    chart = init(element, null, { renderer: 'svg' });
    chart.on('click', 'series', ({ dataIndex }) => emit('select', dataIndex));
    chart.setOption(props.option);
  });
  observer.observe(element);
});
watch(
  () => props.option,
  (options) => chart?.setOption(options, { notMerge: true }),
);
onBeforeUnmount(() => {
  observer?.disconnect();
  chart?.dispose();
});
</script>

<template>
  <div ref="container" class="assessment-chart" role="img" :aria-label="description" />
</template>

<style scoped>
.assessment-chart {
  width: 100%;
  height: var(--assessment-chart-height, 224px);
  overflow: clip;
}
</style>
