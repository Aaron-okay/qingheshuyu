<script setup lang="ts">
import { computed, onUnmounted, ref } from 'vue';
import PythonCompletionFields from './PythonCompletionFields.vue';
import DiagramPlacementFields from './DiagramPlacementFields.vue';
import { vLiquidQuestion } from '../assessment/liquidQuestion';
import {
  ArrowDown,
  ArrowUp,
  BookOpen,
  Check,
  Eraser,
  Flag,
  GripVertical,
  PencilLine,
  Star,
} from 'lucide-vue-next';
import {
  formatQuestionTime,
  questionTypeLabels,
  responseIsCorrect,
  type AnswerQuestion,
  type QuestionResponse,
} from '../assessment/answerModel';

const props = defineProps<{
  question: AnswerQuestion;
  index: number;
  response?: QuestionResponse;
  excludedOptions?: string[];
  marked: boolean;
  reviewed: boolean;
  reviewLayout?: boolean;
  disablePointerEffects?: boolean;
  showScore?: boolean;
  showCohortAccuracy?: boolean;
  personalOnly?: boolean;
  readonly: boolean;
  pythonReadonly?: boolean;
  studyTools?: boolean;
  draftTool?: boolean;
  draftOpen?: boolean;
  favorite?: boolean;
  favoritePending?: boolean;
}>();
const emit = defineEmits<{
  answer: [value: QuestionResponse | undefined];
  exclude: [optionId: string];
  mark: [];
  'toggle-favorite': [];
  'open-draft': [];
}>();
const draggedId = ref<string | null>(null);
const dropTarget = ref<string | null>(null);
const questionType = computed(() => questionTypeLabels[props.question.type]);
const supportsExclusion = computed(
  () =>
    ['single', 'judgment'].includes(props.question.type) &&
    props.excludedOptions !== undefined &&
    !props.reviewed &&
    !props.reviewLayout,
);
const excludedOptions = computed(
  () => new Set(supportsExclusion.value ? props.excludedOptions : []),
);
let optionPress: { pointerId: number; x: number; y: number } | undefined;
let optionPressTimer: ReturnType<typeof setTimeout> | undefined;
let heldOption: string | undefined;

function endOptionPress(event?: PointerEvent) {
  if (event && event.pointerId !== optionPress?.pointerId) return;
  clearTimeout(optionPressTimer);
  optionPress = undefined;
}

function toggleExclusion(optionId: string) {
  if (supportsExclusion.value && !props.readonly) emit('exclude', optionId);
}

function beginOptionPress(event: PointerEvent, optionId: string) {
  if (
    !supportsExclusion.value ||
    props.readonly ||
    event.button !== 0 ||
    event.pointerType !== 'mouse'
  )
    return;
  endOptionPress();
  heldOption = undefined;
  optionPress = { pointerId: event.pointerId, x: event.clientX, y: event.clientY };
  optionPressTimer = setTimeout(() => {
    heldOption = optionId;
    toggleExclusion(optionId);
  }, 500);
}

function moveOptionPress(event: PointerEvent) {
  if (optionPress?.pointerId !== event.pointerId) return;
  if (Math.hypot(event.clientX - optionPress.x, event.clientY - optionPress.y) > 8)
    endOptionPress(event);
}

function handleOptionClick(event: MouseEvent, optionId: string) {
  // A completed hold must not activate the label after the button is released.
  if (event.detail !== 0 && heldOption === optionId) {
    heldOption = undefined;
    event.preventDefault();
    event.stopPropagation();
  } else if (excludedOptions.value.has(optionId)) {
    event.preventDefault();
    event.stopPropagation();
    toggleExclusion(optionId);
  }
}

onUnmounted(endOptionPress);
const orderedOptions = computed(() => {
  const order = Array.isArray(props.response)
    ? props.response
    : props.question.options.map((option) => option.id);
  return order
    .map((id) => props.question.options.find((option) => option.id === id)!)
    .filter(Boolean);
});
const correct = computed(() => responseIsCorrect(props.question, props.response));
const earnedScore = computed(
  () => props.question.earnedScore ?? (correct.value ? props.question.score : 0),
);
const showAnswer = computed(() => props.reviewed && props.question.correct != null);
const showGrade = computed(
  () =>
    props.showScore !== false &&
    (showAnswer.value ||
      (props.reviewed &&
        (props.question.python != null || props.question.diagram != null) &&
        props.question.earnedScore !== undefined)),
);
const showExplanation = computed(
  () => props.reviewed && (props.question.explanation !== undefined || showGrade.value),
);
const outcome = computed(() =>
  props.response === undefined ? 'unanswered' : correct.value ? 'correct' : 'incorrect',
);
const outcomeLabel = computed(() =>
  (props.question.python || props.question.diagram) &&
  outcome.value === 'incorrect' &&
  (earnedScore.value ?? 0) > 0
    ? '部分得分'
    : { unanswered: '未作答', correct: '答对', incorrect: '答错' }[outcome.value],
);
function accuracy(statistics?: AnswerQuestion['classAnswerStats']) {
  return statistics?.answered
    ? `${Math.round((statistics.correct / statistics.answered) * 100)}%`
    : '—';
}
function answerText(response: QuestionResponse | undefined) {
  if (response === undefined) return '未作答';
  if (props.question.diagram && Array.isArray(response)) {
    return response
      .map(
        (id, index) =>
          `${index + 1}. ${props.question.options.find((option) => option.id === id)?.text || '未填'}`,
      )
      .join(' · ');
  }
  const ids = Array.isArray(response) ? response : [response];
  return ids
    .map((id) => {
      const index = props.question.options.findIndex((option) => option.id === id);
      const option = props.question.options[index];
      if (!option) return id;
      if (props.question.type === 'judgment') return option.text || id;
      const letter = String.fromCharCode(65 + index);
      return props.question.type === 'ordering' && option.text ? option.text : letter;
    })
    .join(' → ');
}
function moveItem(id: string, targetIndex: number) {
  if (props.readonly || targetIndex < 0 || targetIndex >= orderedOptions.value.length) return;
  const order = orderedOptions.value.map((option) => option.id);
  const sourceIndex = order.indexOf(id);
  if (sourceIndex < 0 || sourceIndex === targetIndex) return;
  order.splice(sourceIndex, 1);
  order.splice(targetIndex, 0, id);
  emit('answer', order);
}
function startDrag(event: DragEvent, id: string) {
  if (props.readonly) {
    event.preventDefault();
    return;
  }
  draggedId.value = id;
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', id);
  }
}
function finishDrag() {
  draggedId.value = null;
  dropTarget.value = null;
}
function dropItem(index: number) {
  if (draggedId.value) moveItem(draggedId.value, index);
  finishDrag();
}
</script>

<template>
  <article
    v-liquid-question="!disablePointerEffects"
    :id="`answer-question-${question.id}`"
    class="answer-question"
    tabindex="-1"
    :class="{ 'answer-question-review': reviewLayout }"
    :data-outcome="reviewLayout && showGrade ? outcome : undefined"
    :aria-labelledby="`question-title-${question.id}`"
  >
    <header class="answer-question-heading">
      <div>
        <span class="question-number">{{ index + 1 }}.</span
        ><span class="question-type">{{ questionType }}</span>
      </div>
      <div class="question-heading-actions">
        <div v-if="showGrade" class="question-review-state" :data-outcome="outcome">
          <Flag v-if="marked" :size="14" aria-label="已标记" />
          <span>{{ outcomeLabel }}</span>
        </div>
        <div v-if="draftTool || studyTools || (!reviewLayout && !reviewed)" class="question-tools">
          <template v-if="!reviewLayout && !reviewed">
            <button
              type="button"
              :disabled="readonly"
              :class="{ 'is-marked': marked }"
              :aria-label="`${marked ? '取消标记' : '标记'}第${index + 1}题`"
              :aria-pressed="marked"
              :title="marked ? '取消标记' : '稍后再看'"
              @click="emit('mark')"
            >
              <Flag :size="17" :stroke-width="1.7" />
            </button>
            <button
              type="button"
              :aria-label="`清除第${index + 1}题答案`"
              title="清除答案"
              :disabled="readonly || response === undefined"
              @click="emit('answer', undefined)"
            >
              <Eraser :size="17" :stroke-width="1.7" />
            </button>
          </template>
          <button
            v-if="draftTool"
            type="button"
            :aria-label="`打开第${index + 1}题草稿`"
            :aria-expanded="!!draftOpen"
            :disabled="readonly && !draftOpen"
            title="草稿"
            @click="emit('open-draft')"
          >
            <PencilLine :size="17" :stroke-width="1.7" />
          </button>
          <button
            v-if="studyTools"
            type="button"
            :aria-label="`${favorite ? '取消收藏' : '收藏'}第${index + 1}题`"
            :aria-pressed="!!favorite"
            :class="{ 'is-favorite': favorite }"
            :disabled="favoritePending"
            :title="favorite ? '取消收藏' : '收藏题目'"
            @click="emit('toggle-favorite')"
          >
            <Star :size="17" :stroke-width="1.7" />
          </button>
        </div>
      </div>
    </header>
    <h2
      v-if="question.diagram?.layout !== 'paper'"
      :id="`question-title-${question.id}`"
      class="question-prompt"
    >
      {{ question.prompt }}
    </h2>
    <el-image
      v-if="question.image && question.type !== 'diagram'"
      class="question-picture"
      :src="question.image"
      :alt="question.prompt || '题干图片'"
      :preview-src-list="[question.image]"
      preview-teleported
      fit="contain"
      ><template #error><span>图片加载失败，请检查连接后刷新</span></template></el-image
    >
    <PythonCompletionFields
      v-if="question.python"
      :config="question.python"
      :response="Array.isArray(response) ? response : undefined"
      :readonly="pythonReadonly ?? readonly"
      :show-reference="reviewed"
      @answer="emit('answer', $event)"
    />
    <DiagramPlacementFields
      v-else-if="question.type === 'diagram'"
      :question="question"
      :response="Array.isArray(response) ? response : undefined"
      :readonly="readonly"
      :show-reference="showAnswer"
      :paper-heading-id="`question-title-${question.id}`"
      @answer="emit('answer', $event)"
    />
    <fieldset v-else-if="question.type !== 'ordering'" class="answer-options" :disabled="readonly">
      <legend class="answer-sr-only">
        第{{ index + 1 }}题，{{ questionType }}，{{ question.prompt }}
      </legend>
      <p v-if="supportsExclusion" class="exclusion-hint">长按左键排除选项，点击划线选项恢复</p>
      <label
        v-for="(option, optionIndex) in question.options"
        :key="option.id"
        class="answer-option"
        :class="{
          'is-selected': response === option.id,
          'is-excluded': excludedOptions.has(option.id),
          'is-review-correct': showAnswer && question.correct === option.id,
          'is-review-incorrect': showGrade && response === option.id && !correct,
        }"
        :tabindex="excludedOptions.has(option.id) && !readonly ? 0 : undefined"
        :aria-label="
          excludedOptions.has(option.id) ? `${option.text || '图片选项'}，已排除` : undefined
        "
        @pointerdown="beginOptionPress($event, option.id)"
        @pointermove="moveOptionPress"
        @pointerup="endOptionPress"
        @pointerleave="endOptionPress"
        @pointercancel="endOptionPress"
        @click.capture="handleOptionClick($event, option.id)"
        @keydown.enter="excludedOptions.has(option.id) && toggleExclusion(option.id)"
        @keydown.delete.prevent="toggleExclusion(option.id)"
        @dragstart.prevent
      >
        <input
          type="radio"
          :aria-label="option.text || `选项${String.fromCharCode(65 + optionIndex)}`"
          :name="`question-${question.id}`"
          :value="option.id"
          :checked="response === option.id"
          :disabled="excludedOptions.has(option.id)"
          @change="emit('answer', option.id)"
        />
        <span class="option-letter" aria-hidden="true">{{
          String.fromCharCode(65 + optionIndex)
        }}</span>
        <span class="option-content"
          ><span>{{ option.text }}</span
          ><el-image
            v-if="option.image"
            class="option-picture"
            :src="option.image"
            :alt="option.text || '选项图片'"
            :preview-src-list="[option.image]"
            preview-teleported
            fit="contain"
            @click.stop.prevent
            ><template #error><span>选项图片加载失败</span></template></el-image
          ></span
        >
        <Check
          v-if="showAnswer && !reviewLayout && question.correct === option.id"
          class="option-result-icon"
          :size="18"
          aria-hidden="true"
        />
      </label>
    </fieldset>
    <div v-else class="ordering-question">
      <p v-if="!readonly" class="ordering-hint">
        拖动调整顺序，或使用每行右侧的上下按钮。{{
          response === undefined ? '调整后记为已作答。' : ''
        }}
      </p>
      <ol class="ordering-list" :aria-label="`第${index + 1}题排序步骤`">
        <li
          v-for="(option, optionIndex) in orderedOptions"
          :key="option.id"
          class="ordering-step"
          :class="{
            'is-dragging': draggedId === option.id,
            'is-drop-target': dropTarget === option.id,
          }"
          :draggable="!readonly"
          :data-step-id="option.id"
          @dragstart="startDrag($event, option.id)"
          @dragend="finishDrag"
          @dragover.prevent="!readonly && (dropTarget = option.id)"
          @drop.prevent="dropItem(optionIndex)"
        >
          <GripVertical v-if="!readonly" :size="17" class="ordering-grip" aria-hidden="true" />
          <span class="step-position" aria-hidden="true">{{ optionIndex + 1 }}</span
          ><span class="step-label"
            >{{ option.text
            }}<el-image
              v-if="option.image"
              class="option-picture"
              :src="option.image"
              :alt="option.text || '排序步骤图片'"
              :preview-src-list="[option.image]"
              preview-teleported
              fit="contain"
              @click.stop.prevent
              ><template #error><span>排序步骤图片加载失败</span></template></el-image
            ></span
          >
          <div v-if="!readonly" class="ordering-controls">
            <button
              type="button"
              :disabled="readonly || optionIndex === 0"
              :aria-label="`上移：${option.text}`"
              @click="moveItem(option.id, optionIndex - 1)"
            >
              <ArrowUp :size="16" />
            </button>
            <button
              type="button"
              :disabled="readonly || optionIndex === orderedOptions.length - 1"
              :aria-label="`下移：${option.text}`"
              @click="moveItem(option.id, optionIndex + 1)"
            >
              <ArrowDown :size="16" />
            </button>
          </div>
        </li>
      </ol>
    </div>
    <section
      v-if="showAnswer || showExplanation"
      class="question-feedback"
      :aria-label="`第${index + 1}题${showExplanation ? '解析' : '答案'}`"
    >
      <dl
        v-if="showAnswer || ((question.python || question.diagram) && showGrade)"
        class="question-comparison"
        :class="{
          'with-cohort': reviewLayout && showCohortAccuracy && showGrade,
          'personal-only': reviewLayout && personalOnly && showGrade,
          'answer-only': !showGrade,
        }"
      >
        <div v-if="showAnswer">
          <dt>正确答案</dt>
          <dd data-outcome="correct">{{ answerText(question.correct) }}</dd>
        </div>
        <div v-if="showGrade && !question.python">
          <dt>你的答案</dt>
          <dd :data-outcome="outcome">{{ answerText(response) }}</dd>
        </div>
        <div v-if="reviewLayout && showGrade && !personalOnly">
          <dt>全部班级正确率</dt>
          <dd
            :title="
              question.classAnswerStats
                ? `答对 ${question.classAnswerStats.correct} 次，已作答 ${question.classAnswerStats.answered} 次`
                : '暂无已交卷的作答记录'
            "
          >
            {{ accuracy(question.classAnswerStats) }}
          </dd>
        </div>
        <div v-if="reviewLayout && showCohortAccuracy && showGrade && !personalOnly">
          <dt>本班正确率</dt>
          <dd
            :title="
              question.cohortAnswerStats
                ? `答对 ${question.cohortAnswerStats.correct} 人，已作答 ${question.cohortAnswerStats.answered} 人`
                : '本班至少 5 人作答本题后显示'
            "
          >
            {{ accuracy(question.cohortAnswerStats) }}
          </dd>
        </div>
        <div v-if="showGrade && (reviewLayout || question.timeSpentMilliseconds != null)">
          <dt>答题用时</dt>
          <dd>{{ formatQuestionTime(question.timeSpentMilliseconds) }}</dd>
        </div>
        <div v-if="showGrade && !reviewLayout && question.score !== undefined">
          <dt>本题得分</dt>
          <dd>{{ earnedScore }} / {{ question.score }} 分</dd>
        </div>
      </dl>
      <div v-if="showExplanation" class="question-explanation">
        <div class="question-explanation-heading">
          <h3><BookOpen :size="17" aria-hidden="true" />解析</h3>
          <span v-if="showGrade && reviewLayout && question.score !== undefined">
            本题得分 {{ earnedScore }} / {{ question.score }}
          </span>
        </div>
        <p>{{ question.explanation || '本题暂无文字解析。' }}</p>
        <p v-if="question.gradeAdjustment" class="question-adjustment">
          {{
            question.gradeAdjustment === 'award'
              ? '计分说明：本题给所有已交卷考生送分。'
              : '计分说明：本题已从试卷满分中剔除，不计分。'
          }}
        </p>
      </div>
    </section>
    <slot name="review-extension" />
    <slot name="draft-overlay" />
  </article>
</template>

<style scoped>
.question-heading-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.question-tools button.is-favorite {
  color: #a66109;
  background: #fff5d9;
  border-color: #f5ddb1;
}
.question-tools button.is-favorite svg {
  fill: #ffc751;
}
.question-picture {
  display: block;
  width: fit-content;
  max-width: 100%;
  margin: 16px 0 22px;
  cursor: zoom-in;
}
.question-picture :deep(img) {
  max-height: 380px;
  max-width: min(900px, 100%);
  width: auto;
  height: auto;
  object-fit: contain;
}
.option-content {
  display: grid;
  gap: 10px;
  min-width: 0;
}
.option-picture {
  display: block;
  max-width: min(500px, 100%);
  cursor: zoom-in;
}
.option-picture :deep(img) {
  max-height: 240px;
  max-width: 100%;
  width: auto;
  height: auto;
  object-fit: contain;
}
.answer-sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
  border: 0;
}
.answer-question {
  position: relative;
  padding: 22px 28px 26px;
  background: var(--answer-paper);
  border: 1px solid var(--answer-paper-border);
  border-radius: 10px;
  scroll-margin-top: 84px;
}
.answer-question-heading,
.answer-question-heading > div,
.question-tools {
  display: flex;
  align-items: center;
}
.answer-question-heading {
  justify-content: space-between;
  margin-bottom: 16px;
}
.answer-question-heading > div {
  gap: 14px;
}
.question-number {
  font-size: 14px;
  color: var(--answer-ink);
}
.question-type {
  font-size: 12px;
  color: var(--answer-accent);
  background: var(--answer-accent-soft);
  border-radius: 3px;
  padding: 2px 7px;
}
.question-tools {
  gap: 9px !important;
}
.question-tools button,
.ordering-controls button {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  padding: 0;
  border: 1px solid var(--answer-line);
  border-radius: 5px;
  color: var(--answer-muted);
  background: transparent;
}
.question-tools button:hover:not(:disabled),
.ordering-controls button:hover:not(:disabled) {
  color: var(--answer-accent);
  background: var(--answer-accent-soft);
}
.question-tools button.is-marked {
  color: #b47715;
  background: #fff4d9;
  border-color: #f3dca4;
}
.question-tools button:disabled,
.ordering-controls button:disabled {
  opacity: 0.3;
}
.question-prompt {
  color: var(--answer-ink);
  font: inherit;
  font-size: var(--answer-font-size);
  font-weight: 400;
  line-height: 1.9;
  margin-bottom: 12px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.answer-options {
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
}
.answer-option {
  display: flex;
  align-items: flex-start;
  gap: 16px;
  position: relative;
  padding: 11px 12px;
  margin: 2px -12px;
  border-radius: 6px;
  font-size: var(--answer-font-size);
  line-height: 1.7;
  color: var(--answer-ink);
  cursor: pointer;
  user-select: none;
}
.answer-option:hover {
  background: var(--answer-hover);
}
.answer-option input {
  position: absolute;
  opacity: 0;
  width: 1px;
  height: 1px;
}
.option-letter {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  flex-shrink: 0;
  border: 1px solid var(--answer-line);
  border-radius: 50%;
  color: var(--answer-muted);
  font-size: 15px;
  line-height: 1;
}
.answer-option input:focus-visible + .option-letter {
  outline: 2px solid var(--answer-accent);
  outline-offset: 4px;
}
.answer-option:focus-visible {
  outline: 2px solid var(--answer-accent);
  outline-offset: 2px;
}
.exclusion-hint {
  color: var(--answer-muted);
  font-size: 12px;
  margin: 0 0 8px;
}
.answer-option.is-excluded {
  color: var(--answer-muted);
}
.is-excluded .option-letter,
.is-excluded .option-content > span {
  text-decoration: line-through;
}
.is-excluded .option-picture {
  position: relative;
  filter: grayscale(1);
  opacity: 0.6;
}
.is-excluded .option-picture::after {
  position: absolute;
  inset-inline: 0;
  top: 50%;
  border-top: 2px solid currentColor;
  content: '';
  pointer-events: none;
}
.answer-option.is-selected {
  background: var(--answer-accent-soft);
}
.answer-option.is-selected .option-letter {
  background: var(--answer-accent);
  color: white;
  border-color: var(--answer-accent);
}
.answer-option.is-review-correct .option-letter {
  background: #21856b;
  border-color: #21856b;
  color: white;
}
.answer-option.is-review-incorrect .option-letter {
  background: #c35b54;
  border-color: #c35b54;
  color: white;
}
.answer-options:disabled .answer-option {
  cursor: default;
}
.option-result-icon {
  margin: 5px 0 0 auto;
  flex-shrink: 0;
  color: #21856b;
}
.ordering-hint {
  color: var(--answer-muted);
  font-size: 13px;
  line-height: 1.7;
  margin-bottom: 14px;
}
.ordering-list {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
  max-width: 900px;
}
.ordering-step {
  display: flex;
  align-items: center;
  gap: 13px;
  min-height: 54px;
  padding: 8px 12px;
  border: 1px solid var(--answer-line);
  border-radius: 7px;
  background: var(--answer-paper);
  font-size: var(--answer-font-size);
  color: var(--answer-ink);
}
.ordering-step[draggable='true'] {
  cursor: grab;
}
.ordering-step[draggable='true']:active {
  cursor: grabbing;
}
.ordering-step.is-dragging {
  opacity: 0.4;
}
.ordering-step.is-drop-target {
  border-color: var(--answer-accent);
  background: var(--answer-accent-soft);
}
.ordering-grip,
.step-position {
  color: var(--answer-muted);
  flex-shrink: 0;
}
.step-position {
  font-size: 13px;
}
.step-label {
  flex: 1;
  line-height: 1.6;
}
.ordering-controls {
  display: flex;
  gap: 5px;
  flex-shrink: 0;
}

.question-review-state span {
  padding: 4px 10px;
  border-radius: 6px;
  background: var(--answer-review-soft);
  font-size: 13px;
}
[data-outcome='correct'] {
  color: var(--answer-correct, #167052);
}
[data-outcome='incorrect'] {
  color: var(--answer-incorrect, #a53842);
}
[data-outcome='unanswered'] {
  color: var(--answer-muted);
}
.question-feedback {
  margin-top: 20px;
}
.question-comparison {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(95px, 1fr));
  gap: 12px;
  padding: 16px;
  margin: 0;
  border-radius: 10px;
  background: var(--answer-review-soft);
}
.question-comparison div {
  min-width: 0;
}
.question-comparison dt {
  font-size: 12px;
  color: var(--answer-muted);
}
.question-comparison dd {
  margin: 5px 0 0;
  font-size: var(--answer-font-size);
  font-weight: 700;
  overflow-wrap: anywhere;
}
.question-explanation {
  margin-top: 16px;
  padding: 14px 16px;
  border: 1px solid var(--answer-line);
  border-radius: 10px;
}
.question-explanation h3 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 8px;
  color: var(--answer-ink);
  font-size: 15px;
}
.question-explanation p {
  margin: 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  color: var(--answer-ink);
  line-height: 1.8;
}
.question-explanation-heading {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
}
.question-explanation-heading > span {
  color: var(--answer-muted);
  font-size: 13px;
}
.answer-question-review {
  padding: 22px 20px 20px;
  border-radius: 8px;
  scroll-margin-top: 72px;
}
.answer-question-review[data-outcome='correct'] {
  --question-review-status: var(--answer-correct);
  --question-review-tint: var(--answer-question-correct-tint);
}
.answer-question-review[data-outcome='incorrect'] {
  --question-review-status: var(--answer-incorrect);
  --question-review-tint: var(--answer-question-incorrect-tint);
}
.answer-question-review[data-outcome='unanswered'] {
  --question-review-status: var(--answer-review-blue);
  --question-review-tint: var(--answer-report-tint);
}
.answer-question-review[data-outcome] {
  background: linear-gradient(180deg, var(--question-review-tint), var(--answer-paper) 110px);
}
.answer-question-review .answer-question-heading {
  min-height: 27px;
  margin-bottom: 12px;
}
.answer-question-review .answer-question-heading > div {
  gap: 9px;
}
.answer-question-review .question-type,
.answer-question-review .question-review-state span {
  color: var(--question-review-status, var(--answer-review-blue));
  background: var(--question-review-tint, var(--answer-report-tint));
  border-radius: 4px;
  padding: 2px 8px;
  font-size: 12px;
}
.answer-question-review .question-prompt {
  margin-bottom: 2px;
  line-height: 1.65;
}
.answer-question-review .answer-option {
  align-items: flex-start;
  gap: 16px;
  padding: 8px 0;
  margin: 0;
}
.answer-question-review .answer-option:hover,
.answer-question-review .answer-option.is-selected {
  background: transparent;
}
.answer-question-review .option-letter {
  align-self: flex-start;
  width: 32px;
  height: 32px;
  font-size: 14px;
}
.answer-question-review .option-content {
  padding-top: 3px;
}
.answer-question-review .answer-option.is-review-correct .option-letter {
  border-color: var(--answer-review-green);
  background: transparent;
  color: var(--answer-correct);
}
.answer-question-review .answer-option.is-review-correct.is-selected .option-letter {
  background: var(--answer-review-green);
  color: #fff;
}
.answer-question-review .answer-option.is-review-incorrect .option-letter {
  border-color: var(--answer-review-red);
  background: var(--answer-review-red);
  color: #fff;
}
.answer-question-review .question-feedback {
  margin-top: 10px;
}
.answer-question-review .question-comparison {
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 0;
  padding: 14px 0;
  border: 1px solid var(--answer-line);
  border-inline-start: 3px solid var(--answer-review-blue);
  border-radius: 10px;
  text-align: start;
}
.answer-question-review .question-comparison > div {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 0 16px;
}
.answer-question-review .question-comparison.with-cohort {
  grid-template-columns: repeat(5, minmax(0, 1fr));
}
.answer-question-review .question-comparison.personal-only {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.answer-question-review .question-comparison.answer-only {
  grid-template-columns: minmax(0, 1fr);
}
.answer-question-review .question-comparison > div + div {
  border-inline-start: 1px solid var(--answer-line);
}
.answer-question-review .question-comparison dt {
  font-size: 14px;
}
.answer-question-review .question-comparison dd {
  margin: 0;
  font-size: 21px;
  line-height: 1.35;
  font-variant-numeric: tabular-nums;
}
.answer-question-review .question-comparison dd:not([data-outcome]) {
  color: var(--answer-review-blue);
}
.answer-question-review .question-explanation {
  margin-top: 20px;
  padding: 17px 20px;
  border-radius: 8px;
}
.answer-question-review .question-explanation h3 {
  gap: 11px;
  margin-bottom: 12px;
  font-size: 16px;
}
.answer-question-review .question-explanation h3 svg {
  color: var(--answer-review-blue);
}
.answer-question-review .question-explanation p {
  font-size: var(--answer-font-size);
}
</style>
