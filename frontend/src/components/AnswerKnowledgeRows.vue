<script setup lang="ts">
import { computed } from 'vue';
import { ChevronDown } from 'lucide-vue-next';
import {
  answerProgressStats,
  overviewDuration,
  type KnowledgeProgress,
} from '../assessment/answerOverview';
const props = defineProps<{
  node: KnowledgeProgress;
  times: Record<string, number>;
  depth?: number;
}>();
const emit = defineEmits<{ navigate: [id: string] }>();
const stats = computed(() => answerProgressStats(props.node.entries, props.times, true));
const status = { correct: '答对', incorrect: '答错', unanswered: '未答' };
</script>

<template>
  <details
    class="knowledge-row"
    :open="!!node.children.length"
    :style="{ '--knowledge-inset': `${21 + (depth ?? 0) * 29}px` }"
  >
    <summary>
      <span class="knowledge-label"
        ><ChevronDown :size="15" aria-hidden="true" />{{ node.label }}</span
      >
      <span class="knowledge-metrics">
        <span
          >总题数 <b>{{ stats.total }} 题</b></span
        >
        <span
          >答对 <b>{{ stats.correct }} 道</b></span
        >
        <span title="本次答对数 ÷ 该考点在本卷的总题数，未答题计入总数"
          >正确率 <b>{{ stats.accuracy }}%</b></span
        >
        <span
          >用时 <b>{{ overviewDuration(stats.seconds) }}</b></span
        >
      </span>
    </summary>
    <AnswerKnowledgeRows
      v-for="child in node.children"
      :key="child.label"
      :node="child"
      :times="times"
      :depth="(depth ?? 0) + 1"
      @navigate="emit('navigate', $event)"
    />
    <div v-if="node.directEntries.length" class="knowledge-questions">
      <button
        v-for="entry in node.directEntries"
        :key="entry.question.id"
        type="button"
        @click="emit('navigate', entry.question.id)"
      >
        第{{ entry.index + 1 }}题 <span>{{ status[entry.outcome] }}</span>
      </button>
    </div>
  </details>
</template>

<style scoped>
.knowledge-row > summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-height: 40px;
  padding: 6px 8px 6px var(--knowledge-inset);
  list-style: none;
  cursor: pointer;
}
.knowledge-row > summary::-webkit-details-marker {
  display: none;
}
.knowledge-label {
  display: flex;
  align-items: center;
  gap: 11px;
  font-weight: 500;
  font-size: 14px;
}
.knowledge-label svg {
  color: #4180f2;
  flex: none;
}
.knowledge-row[open] > summary .knowledge-label svg {
  transform: rotate(180deg);
}
.knowledge-metrics {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  color: var(--answer-overview-muted, #868ea8);
  font-size: 14px;
}
.knowledge-metrics > span {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  white-space: nowrap;
}
.knowledge-metrics > span + span::before {
  content: '';
  height: 10px;
  border-left: 1px solid var(--answer-line, #dee4ed);
  margin: 0 7px 0 11px;
}
.knowledge-metrics b {
  font-weight: 400;
  color: var(--answer-ink, #111);
}
.knowledge-questions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 3px 8px 10px calc(var(--knowledge-inset) + 26px);
}
.knowledge-questions button {
  border: 1px solid var(--answer-line);
  background: var(--answer-paper);
  color: var(--answer-ink);
  border-radius: 5px;
  padding: 4px 8px;
  font-size: 13px;
  cursor: pointer;
}
.knowledge-questions span {
  color: var(--answer-muted);
}
@media (max-width: 760px) {
  .knowledge-row > summary {
    align-items: flex-start;
    flex-direction: column;
    gap: 6px;
  }
  .knowledge-metrics {
    justify-content: flex-start;
  }
}
</style>
