<script setup lang="ts">
import { computed } from 'vue';
import { ChevronDown, Folder, Sparkle, Star } from 'lucide-vue-next';
import {
  answerProgressStats,
  groupAnswerProgress,
  groupKnowledgeProgress,
  overviewDuration,
  type AnswerProgressEntry,
} from '../assessment/answerOverview';
import AnswerKnowledgeRows from './AnswerKnowledgeRows.vue';

const props = defineProps<{
  title: string;
  entries: AnswerProgressEntry[];
  times: Record<string, number>;
  elapsed: number;
  graded: boolean;
  practice?: boolean;
}>();
const emit = defineEmits<{ navigate: [id: string] }>();
const overall = computed(() => answerProgressStats(props.entries, props.times, props.graded));
const groups = computed(() =>
  groupAnswerProgress(props.entries).map((group) => ({
    ...group,
    stats: answerProgressStats(group.entries, props.times, props.graded),
    topics: props.graded
      ? groupKnowledgeProgress(group.entries)
      : { children: [], directEntries: group.entries },
  })),
);
const outcomeLabels = { correct: '答对', incorrect: '答错', unanswered: '未答' };
</script>

<template>
  <section class="exam-overview" aria-labelledby="answer-overview-heading">
    <h2 id="answer-overview-heading">
      <span class="overview-folder" aria-hidden="true"
        ><Folder :size="18" /><Sparkle :size="9"
      /></span>
      {{ practice ? '练习情况' : '考试情况' }}
    </h2>
    <div class="overview-total">
      <strong class="overview-title"
        ><span class="overview-badge"><Star :size="14" aria-hidden="true" /></span
        >{{ title }}</strong
      >
      <dl class="overview-stats">
        <div>
          <dt>共计</dt>
          <dd>{{ overall.total }}题</dd>
        </div>
        <template v-if="graded">
          <div>
            <dt>答对</dt>
            <dd class="overview-correct">{{ overall.correct }}题</dd>
          </div>
          <div>
            <dt>答错</dt>
            <dd class="overview-incorrect">{{ overall.answered - overall.correct }}题</dd>
          </div>
        </template>
        <div v-else>
          <dt>已答</dt>
          <dd>{{ overall.answered }}题</dd>
        </div>
        <div>
          <dt>未答</dt>
          <dd class="overview-unanswered">{{ overall.unanswered }}题</dd>
        </div>
        <div>
          <dt>用时</dt>
          <dd>{{ overviewDuration(elapsed) }}</dd>
        </div>
      </dl>
    </div>
    <details v-for="group in groups" :key="group.key" class="overview-group">
      <summary>
        <span class="overview-group-name"
          ><ChevronDown :size="16" aria-hidden="true" />{{ group.label }}</span
        >
        <span class="overview-stats">
          <span
            >总题数 <b>{{ group.stats.total }}题</b></span
          >
          <template v-if="graded">
            <span
              >答对 <b>{{ group.stats.correct }}道</b></span
            >
            <span title="本次答对数 ÷ 该章节在本卷的总题数，未答题计入总数"
              >正确率 <b>{{ group.stats.accuracy }}%</b></span
            >
          </template>
          <template v-else>
            <span
              >已答 <b>{{ group.stats.answered }}道</b></span
            >
            <span
              >未答 <b class="overview-unanswered">{{ group.stats.unanswered }}题</b></span
            >
          </template>
          <span
            >用时 <b>{{ overviewDuration(group.stats.seconds) }}</b></span
          >
        </span>
      </summary>
      <AnswerKnowledgeRows
        v-for="topic in group.topics.children"
        :key="topic.label"
        :node="topic"
        :times="times"
        @navigate="emit('navigate', $event)"
      />
      <div v-if="group.topics.directEntries.length" class="overview-questions">
        <button
          v-for="entry in group.topics.directEntries"
          :key="entry.question.id"
          type="button"
          @click="emit('navigate', entry.question.id)"
        >
          第{{ entry.index + 1 }}题
          <span :class="entry.outcome === 'unanswered' ? 'overview-unanswered' : undefined">{{
            graded ? outcomeLabels[entry.outcome] : entry.outcome === 'unanswered' ? '未答' : '已答'
          }}</span>
        </button>
      </div>
    </details>
  </section>
</template>

<style scoped>
.exam-overview {
  border-radius: 8px;
  padding: 18px 16px 6px;
  background: var(--answer-paper, #fff);
  color: var(--answer-ink, #111);
}
h2 {
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 0 0 18px;
  font-size: 18px;
  line-height: 24px;
  font-weight: 700;
}
.overview-folder {
  position: relative;
  height: 18px;
  color: #cbd2e0;
}
.overview-folder > svg:first-child {
  fill: currentColor;
}
.overview-folder > svg:last-child {
  position: absolute;
  bottom: 0;
  right: -1px;
  color: #505875;
  fill: currentColor;
}
.overview-total,
.overview-group summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-width: 0;
  min-height: 54px;
  gap: 12px;
  padding: 0 8px 0 20px;
}
.overview-total {
  margin-bottom: 6px;
  border-radius: 8px;
  background: linear-gradient(
    90deg,
    var(--answer-overview-tint, #f1f7fc),
    var(--answer-paper, #fff)
  );
}
.overview-title,
.overview-group-name {
  display: flex;
  align-items: center;
  gap: 11px;
  font-size: 15px;
  font-weight: 700;
}
.overview-badge {
  display: grid;
  place-items: center;
  flex: 0 0 21px;
  height: 21px;
  border-radius: 7px;
  background: linear-gradient(135deg, #ffd080, #ff960a);
  color: white;
}
.overview-badge svg {
  fill: currentColor;
}
.overview-group {
  border-bottom: 1px dashed var(--answer-overview-divider, #f2f5fa);
}
.overview-group:last-child {
  border-bottom: 0;
}
.overview-group summary {
  cursor: pointer;
  list-style: none;
}
.overview-group summary::-webkit-details-marker {
  display: none;
}
.overview-group-name svg {
  flex: 0 0 16px;
  border-radius: 50%;
  padding: 2px;
  box-sizing: border-box;
  background: #3f7ff7;
  color: white;
  box-shadow: 0 0 4px #377bff4d;
}
.overview-group[open] .overview-group-name svg {
  transform: rotate(180deg);
}
.overview-stats {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  margin: 0;
  font-size: 14px;
  font-variant-numeric: tabular-nums;
  color: var(--answer-overview-muted, #868ea8);
}
.overview-stats > * {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  white-space: nowrap;
}
.overview-stats > * + *::before {
  content: '';
  height: 10px;
  border-left: 1px solid var(--answer-line, #dee4ed);
  margin: 0 7px 0 11px;
}
.overview-stats dd,
.overview-stats b {
  margin: 0;
  font-weight: 400;
  color: var(--answer-ink, #111);
}
.overview-stats .overview-correct {
  color: #00b992;
}
.overview-stats .overview-incorrect {
  color: #ff353d;
}
.overview-unanswered,
.overview-stats .overview-unanswered {
  color: var(--answer-overview-blue, #3878ff);
}
.overview-questions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 0 12px 12px 48px;
}
.overview-topic {
  color: var(--answer-muted);
  font-size: 13px;
  min-width: 95px;
}
.overview-questions button {
  border: 1px solid var(--answer-line);
  border-radius: 5px;
  padding: 4px 8px;
  color: var(--answer-ink);
  background: var(--answer-paper);
  font-size: 13px;
}
@media (max-width: 760px) {
  .overview-total,
  .overview-group summary {
    align-items: flex-start;
    flex-direction: column;
    gap: 6px;
    padding: 10px;
  }
  .overview-stats {
    justify-content: flex-start;
  }
}
</style>
