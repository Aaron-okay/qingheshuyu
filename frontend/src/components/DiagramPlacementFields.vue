<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { GripVertical, X } from 'lucide-vue-next';
import { diagramSlotStyle, type AnswerQuestion } from '../assessment/answerModel';

const props = defineProps<{
  question: AnswerQuestion;
  response?: string[];
  readonly?: boolean;
  showReference?: boolean;
  paperHeadingId?: string;
}>();
const emit = defineEmits<{ answer: [value: string[] | undefined] }>();
const selected = ref<string>();
const dragged = ref<string>();
const target = ref<number>();
const board = ref<HTMLElement>();
const floatingWord = ref<HTMLElement>();
const loaded = ref(false);
const failed = ref(false);
let gesture:
  | { pointerId: number; source: HTMLElement; wordId: string; x: number; y: number }
  | undefined;
let suppressPointerClick = false;
const slots = computed(() => props.question.diagram?.slots ?? []);
const paperLayout = computed(() => props.question.diagram?.layout === 'paper');
const paperLines = computed(() =>
  props.question.prompt.split(/\r?\n/).filter((line) => line.trim()),
);
const answers = computed(() => slots.value.map((_, index) => props.response?.[index] ?? ''));
const remaining = computed(() =>
  props.question.options.filter(({ id }) => !answers.value.includes(id)),
);
const reference = computed(() =>
  props.showReference && Array.isArray(props.question.correct) ? props.question.correct : undefined,
);
watch(
  () => props.question.image,
  () => {
    loaded.value = false;
    failed.value = false;
  },
);
watch(
  () => props.readonly,
  (readonly) => {
    if (readonly) {
      selected.value = undefined;
      finishDrag();
    }
  },
);
function label(id?: string) {
  return props.question.options.find((option) => option.id === id)?.text ?? '';
}
function write(values: string[]) {
  emit('answer', values.some(Boolean) ? values : undefined);
}
function place(index: number, id: string) {
  if (props.readonly || !label(id)) return;
  const values = [...answers.value];
  const source = values.indexOf(id);
  selected.value = undefined;
  if (source === index) return;
  if (source >= 0) values[source] = '';
  values[index] = id;
  write(values);
}
function chooseSlot(event: MouseEvent, index: number) {
  if (suppressPointerClick && event.detail > 0) return;
  if (selected.value) place(index, selected.value);
  else if (answers.value[index]) selected.value = answers.value[index];
}
function chooseWord(event: MouseEvent, id: string) {
  if (suppressPointerClick && event.detail > 0) return;
  selected.value = selected.value === id ? undefined : id;
}
function clear(index: number) {
  if (props.readonly || !answers.value[index]) return;
  const values = [...answers.value];
  values[index] = '';
  selected.value = undefined;
  write(values);
}
function startDrag(event: PointerEvent, wordId: string) {
  if (props.readonly || !event.isPrimary || event.button !== 0 || gesture) return;
  suppressPointerClick = false;
  if (!wordId) return;
  const source = event.currentTarget as HTMLElement;
  gesture = { pointerId: event.pointerId, source, wordId, x: event.clientX, y: event.clientY };
  source.setPointerCapture(event.pointerId);
}
function finishDrag(event?: PointerEvent) {
  if (event && gesture?.pointerId !== event.pointerId) return;
  const current = gesture;
  gesture = undefined;
  dragged.value = undefined;
  target.value = undefined;
  if (current?.source.hasPointerCapture(current.pointerId)) {
    current.source.releasePointerCapture(current.pointerId);
  }
}
function slotAt(event: PointerEvent) {
  const hit = document
    .elementFromPoint(event.clientX, event.clientY)
    ?.closest<HTMLElement>('[data-diagram-slot]');
  return hit && board.value?.contains(hit) ? Number(hit.dataset.diagramSlot) : undefined;
}
function trackDrag(event: PointerEvent) {
  if (gesture?.pointerId !== event.pointerId) return;
  if (!dragged.value) {
    if (Math.hypot(event.clientX - gesture.x, event.clientY - gesture.y) < 5) return;
    dragged.value = gesture.wordId;
    selected.value = undefined;
    suppressPointerClick = true;
  }
  target.value = slotAt(event);
  // Move only the preview chip; the canvas keeps its geometry during the gesture.
  if (floatingWord.value) {
    floatingWord.value.style.transform = `translate3d(${event.clientX + 12}px,${event.clientY + 10}px,0)`;
  }
}
function drop(event: PointerEvent) {
  if (gesture?.pointerId !== event.pointerId) return;
  const word = dragged.value;
  const index = word ? slotAt(event) : undefined;
  finishDrag(event);
  if (word && index !== undefined) place(index, word);
}
function cancelInteraction() {
  selected.value = undefined;
  finishDrag();
}
</script>

<template>
  <section
    ref="board"
    class="diagram-answer"
    :class="{ 'diagram-answer-paper': paperLayout }"
    aria-label="示意图填空"
    @pointermove="trackDrag"
    @pointerup="drop"
    @pointercancel="finishDrag"
    @lostpointercapture="finishDrag"
    @keydown.esc="cancelInteraction"
  >
    <div v-if="paperLayout" class="diagram-paper-prompt">
      <h2 :id="paperHeadingId">{{ paperLines[0] || '示意图填空' }}</h2>
      <p v-for="(line, index) in paperLines.slice(1)" :key="index">{{ line }}</p>
    </div>
    <p v-if="!readonly" :class="paperLayout ? 'diagram-sr-only' : 'diagram-instructions'">
      把词条拖到图中的空位，也可以先点词条、再点空位。词条可换位或清除。
    </p>
    <div v-if="!readonly && !paperLayout" class="diagram-words" aria-label="待选词条">
      <button
        v-for="word in remaining"
        :key="word.id"
        type="button"
        class="diagram-word"
        :aria-pressed="selected === word.id"
        @click="chooseWord($event, word.id)"
        @pointerdown="startDrag($event, word.id)"
      >
        <GripVertical :size="14" aria-hidden="true" />{{ word.text }}
      </button>
      <span v-if="!remaining.length" class="diagram-instructions">所有词条均已放置</span>
      <span class="diagram-progress" aria-live="polite"
        >{{ answers.filter(Boolean).length }} / {{ slots.length }} 空已填</span
      >
    </div>
    <div
      v-if="question.image"
      class="diagram-stage"
      :class="{ 'diagram-stage-paper': paperLayout }"
    >
      <img
        :src="question.image"
        alt="题目示意图"
        draggable="false"
        @load="
          loaded = true;
          failed = false;
        "
        @error="
          loaded = false;
          failed = true;
        "
      />
      <template v-if="loaded">
        <div
          v-if="paperLayout && !readonly"
          class="diagram-paper-words"
          :style="{ '--diagram-word-count': question.options.length }"
          aria-label="待选词条"
        >
          <button
            v-for="word in question.options"
            :key="word.id"
            type="button"
            class="diagram-word diagram-paper-word"
            :class="{ 'is-used': answers.includes(word.id) }"
            :disabled="answers.includes(word.id)"
            :aria-pressed="selected === word.id"
            @click="chooseWord($event, word.id)"
            @pointerdown="startDrag($event, word.id)"
          >
            {{ word.text }}
          </button>
          <span class="diagram-sr-only" aria-live="polite">
            {{ answers.filter(Boolean).length }} / {{ slots.length }} 空已填
          </span>
        </div>
        <div
          v-for="(slot, index) in slots"
          :key="slot.id"
          class="diagram-position"
          :class="{ 'is-target': target === index, 'is-filled': !!answers[index] }"
          :style="diagramSlotStyle(slot)"
          :data-diagram-slot="index"
        >
          <span v-if="readonly" class="diagram-slot">{{
            label(answers[index]) || (paperLayout ? '' : index + 1)
          }}</span>
          <template v-else>
            <button
              class="diagram-slot"
              type="button"
              :aria-label="`空位 ${index + 1}：${label(answers[index]) || '未填'}`"
              :title="label(answers[index]) || `空位 ${index + 1}`"
              :aria-pressed="!!answers[index] && selected === answers[index]"
              @click="chooseSlot($event, index)"
              @keydown.delete.prevent="clear(index)"
              @pointerdown="startDrag($event, answers[index])"
            >
              <span>{{ label(answers[index]) || (paperLayout ? '' : index + 1) }}</span>
            </button>
            <button
              v-if="answers[index]"
              type="button"
              class="diagram-clear"
              :aria-label="`清除空位 ${index + 1}`"
              @click="clear(index)"
            >
              <X :size="13" aria-hidden="true" />
            </button>
          </template>
        </div>
      </template>
    </div>
    <p v-if="failed || !question.image" class="diagram-instructions" role="alert">
      示意图加载失败，请刷新后重试。
    </p>
    <ul v-if="reference" class="diagram-reference" aria-label="各空参考答案">
      <li v-for="(slot, index) in slots" :key="slot.id">
        <span>空位 {{ index + 1 }}</span>
        <strong>{{ label(reference[index]) }}</strong>
      </li>
    </ul>
    <Teleport to="body">
      <span ref="floatingWord" v-show="dragged" class="diagram-floating-word" aria-hidden="true">{{
        label(dragged)
      }}</span>
    </Teleport>
  </section>
</template>

<style scoped>
.diagram-answer {
  --diagram-border: #638576;
  --diagram-ink: #214d3c;
  margin: 18px 0;
  min-width: 0;
}
.diagram-word,
button.diagram-slot {
  user-select: none;
  touch-action: none;
}
.diagram-floating-word {
  position: fixed;
  z-index: 3500;
  left: 0;
  top: 0;
  transform: translate3d(-200px, -200px, 0);
  pointer-events: none;
  border: 1px solid #397758;
  border-radius: 7px;
  background: #f4faf5;
  color: #214d3c;
  padding: 6px 12px;
  box-shadow: 0 4px 12px #173d2b29;
  font-size: 14px;
  font-weight: 650;
}
.diagram-instructions {
  color: #5a6862;
  font-size: 13px;
  margin: 0 0 10px;
}
.diagram-words {
  width: 100%;
  max-width: 760px;
  min-height: 48px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 7px 10px;
  margin-bottom: 10px;
  border: 1px solid #dce5df;
  background: #f5f8f5;
  border-radius: 9px;
}
.diagram-words button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  cursor: grab;
  color: var(--diagram-ink);
  background: #fff;
  border: 1px solid #b9cfc2;
  border-radius: 6px;
  padding: 6px 10px;
}
.diagram-words button:active {
  cursor: grabbing;
}
.diagram-words button[aria-pressed='true'],
.diagram-slot[aria-pressed='true'] {
  outline: 2px solid #357a5c;
  outline-offset: 2px;
}
.diagram-progress {
  color: #53665e;
  margin-left: auto;
  font-size: 12px;
  white-space: nowrap;
}
.diagram-stage {
  position: relative;
  width: fit-content;
  max-width: 100%;
}
.diagram-stage img {
  display: block;
  max-width: 100%;
  max-height: 650px;
  user-select: none;
}
.diagram-position {
  position: absolute;
}
.diagram-slot {
  width: 100%;
  height: 100%;
  display: grid;
  place-items: center;
  box-sizing: border-box;
  border: 1.5px dashed var(--diagram-border);
  border-radius: 4px;
  background: #f5faf6ed;
  color: var(--diagram-ink);
  font: inherit;
  font-size: clamp(11px, 1.1vw, 15px);
  font-weight: 650;
  padding: 0;
}
button.diagram-slot {
  cursor: pointer;
}
.diagram-slot span {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.diagram-position.is-filled .diagram-slot {
  background: #e8f2ea;
  border-style: solid;
}
.diagram-position.is-target .diagram-slot {
  box-shadow: 0 0 0 2px #438666;
  background: #d8eddf;
}
.diagram-clear {
  position: absolute;
  z-index: 1;
  right: -8px;
  top: -8px;
  display: grid;
  place-items: center;
  width: 21px;
  height: 21px;
  border-radius: 50%;
  border: 1px solid #b9cfc2;
  background: #fff;
  color: var(--diagram-ink);
  cursor: pointer;
}
.diagram-words button:focus-visible,
.diagram-slot:focus-visible,
.diagram-clear:focus-visible {
  outline: 2px solid #357a5c;
  outline-offset: 2px;
}
.diagram-reference {
  list-style: none;
  margin: 12px 0 0;
  padding: 0;
  display: flex;
  gap: 6px 16px;
  flex-wrap: wrap;
}
.diagram-reference li {
  display: flex;
  gap: 6px;
  color: #50665c;
}
.diagram-reference strong {
  color: var(--diagram-ink);
}
.diagram-sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}
.diagram-paper-prompt {
  max-width: 685px;
  color: #22262b;
  font-family: FangSong, STFangsong, 'Noto Serif CJK SC', SimSun, serif;
  font-size: 16px;
  letter-spacing: 0.025em;
  line-height: 2.14;
}
.diagram-paper-prompt h2 {
  margin: 0 0 10px;
  font-family: SimSun, 'Songti SC', 'Noto Serif CJK SC', serif;
  font-size: 17px;
  line-height: 1.55;
  font-weight: 700;
}
.diagram-paper-prompt p {
  margin: 0;
  padding-inline-start: 1.75em;
}
.diagram-paper-prompt p:first-of-type {
  padding-inline-start: 0;
  text-indent: 1.75em;
}
.diagram-stage-paper {
  container-type: inline-size;
  width: 380px;
  margin-top: 5px;
  margin-inline-start: min(8%, 58px);
  max-width: calc(100% - min(8%, 58px));
}
.diagram-stage-paper img {
  width: 100%;
  height: auto;
  max-height: none;
}
.diagram-paper-words {
  position: absolute;
  display: flex;
  align-items: stretch;
  left: 2.034%;
  top: 2.759%;
  width: 76.949%;
  height: 16.207%;
}
.diagram-paper-word {
  flex: 0 0 min(21.146%, calc(100% / var(--diagram-word-count)));
  min-width: 0;
  padding: 0 1px;
  border: 1px dashed #6f6a53;
  border-radius: 0;
  background: #f3f2ea;
  color: #344c72;
  cursor: grab;
  overflow-wrap: anywhere;
  font:
    650 clamp(11px, 4.6cqw, 18px) / 1.14 'Microsoft YaHei',
    'PingFang SC',
    sans-serif;
}
.diagram-paper-word.is-used {
  visibility: hidden;
}
.diagram-paper-word:focus-visible,
.diagram-paper-word[aria-pressed='true'],
.diagram-stage-paper .diagram-slot[aria-pressed='true'] {
  position: relative;
  z-index: 1;
  outline: 2px solid #376477;
  outline-offset: -1px;
}
.diagram-stage-paper .diagram-slot {
  border: 1px dashed #6f6a53;
  border-radius: 0;
  background: #f3f2ea;
  color: #344c72;
  font:
    650 clamp(10px, 3.9cqw, 15px) / 1.18 'Microsoft YaHei',
    'PingFang SC',
    sans-serif;
}
.diagram-stage-paper .diagram-position.is-filled .diagram-slot {
  border-style: solid;
  background: #eef1f4;
}
.diagram-stage-paper .diagram-position.is-target .diagram-slot {
  box-shadow: inset 0 0 0 1px #376477;
  background: #e2e9ef;
}
.diagram-stage-paper .diagram-clear {
  width: 19px;
  height: 19px;
  color: #344c72;
  border-color: #b4c0ce;
}
</style>
