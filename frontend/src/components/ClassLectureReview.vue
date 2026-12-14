<script setup lang="ts">
import TeachingReport from '../components/TeachingReport.vue';
import { computed, defineAsyncComponent, ref, watch } from 'vue';
import { ArrowRight, BookOpen, ClipboardCheck, Plus } from 'lucide-vue-next';
import { request, runAction } from '../api';
import type { AnswerQuestion, PracticeFeedback } from '../assessment/answerModel';

const AnswerQuestionCard = defineAsyncComponent(() => import('./AnswerQuestionCard.vue'));
const AssessmentFollowupDialog = defineAsyncComponent(
  () => import('./AssessmentFollowupDialog.vue'),
);

interface ReviewSource {
  id: string;
  title: string;
  classId: string;
  className: string;
  mode: 'practice' | 'exam';
  durationMinutes: number;
  practiceFeedback: PracticeFeedback;
}
interface QuestionSignal {
  questionId: string;
  number: number;
  topic: string;
  prompt: string | null;
  correct: number;
  wrong: number;
  unanswered: number;
  answered: number;
  wrongPercent: number;
  unansweredPercent: number;
  commonWrong: { label: string; count: number } | null;
}
interface LectureDraft {
  source: ReviewSource;
  revision: number;
  questions: { id: string; label: string }[];
}
interface LectureOverview {
  latest: {
    source: ReviewSource;
    basis: 'first' | 'latest';
    signals: {
      graded: number;
      submitted: number;
      smallSample: boolean;
      recommendations: QuestionSignal[];
      unansweredAlerts: QuestionSignal[];
      sample: QuestionSignal[];
    };
  } | null;
  drafts: LectureDraft[];
}

const props = defineProps<{
  classes: { id: string; name: string }[];
  preferredClassId?: string;
}>();
const activeClassId = ref('');
const fallbackClassId = computed(() => props.classes[0]?.id ?? '');
const overview = ref<LectureOverview>();
const loading = ref(false);
const error = ref('');
const saving = ref(false);
const previewOpen = ref(false);
const previewBusy = ref(false);
const previewError = ref('');
const original = ref<{ number: number; question: AnswerQuestion }>();
const publishOpen = ref(false);
const publishDraft = ref<LectureDraft>();
const latest = computed(() => overview.value?.latest);
const signals = computed(() => latest.value?.signals);
const latestDraft = computed(() =>
  overview.value?.drafts.find((draft) => draft.source.id === latest.value?.source.id),
);
const publishSource = computed(() => {
  const source = publishDraft.value?.source;
  return source
    ? {
        id: source.id,
        title: source.title,
        class_name: source.className,
        duration_minutes: source.durationMinutes,
        practice_feedback: source.practiceFeedback,
      }
    : undefined;
});
let overviewRequest = 0;
let originalRequest = 0;

watch(
  [() => props.preferredClassId, fallbackClassId],
  ([preferred, fallback], previous) => {
    if (preferred !== previous?.[0] && props.classes.some((item) => item.id === preferred))
      activeClassId.value = preferred!;
    else if (!props.classes.some((item) => item.id === activeClassId.value))
      activeClassId.value = props.classes.some((item) => item.id === preferred)
        ? preferred!
        : fallback;
  },
  { immediate: true },
);

async function loadOverview() {
  const sequence = ++overviewRequest;
  const classId = activeClassId.value;
  error.value = '';
  if (!classId) return;
  loading.value = true;
  try {
    const data = await request<LectureOverview>(`/assessment/classes/${classId}/lecture-review`);
    if (sequence === overviewRequest) overview.value = data;
  } catch (failure) {
    if (sequence === overviewRequest)
      error.value = failure instanceof Error ? failure.message : '暂时无法读取讲评数据';
  } finally {
    if (sequence === overviewRequest) loading.value = false;
  }
}
watch(
  activeClassId,
  () => {
    overview.value = undefined;
    previewOpen.value = false;
    publishOpen.value = false;
    void loadOverview();
  },
  { immediate: true },
);
watch(previewOpen, (open) => {
  if (!open) originalRequest++;
});

function isInDraft(questionId: string) {
  return latestDraft.value?.questions.some((question) => question.id === questionId) ?? false;
}
async function setDraftQuestion(source: ReviewSource, questionId: string, included: boolean) {
  if (saving.value) return;
  saving.value = true;
  await runAction(
    async () => {
      const draft = await request<LectureDraft>(
        `/assessment/publications/${source.id}/lecture-draft/questions`,
        'PUT',
        { questionId, included },
      );
      if (!overview.value || activeClassId.value !== source.classId) return;
      const otherDrafts = overview.value.drafts.filter((item) => item.source.id !== source.id);
      overview.value.drafts = draft.questions.length ? [draft, ...otherDrafts] : otherDrafts;
    },
    included ? '已加入订正草稿，尚未发布' : '已从订正草稿移出',
  );
  saving.value = false;
}
async function readOriginal(source: ReviewSource, signal: QuestionSignal) {
  const sequence = ++originalRequest;
  previewOpen.value = true;
  previewBusy.value = true;
  previewError.value = '';
  original.value = undefined;
  try {
    const result = await request<{ number: number; question: AnswerQuestion }>(
      `/assessment/publications/${source.id}/lecture-question?${new URLSearchParams({ questionId: signal.questionId })}`,
    );
    if (sequence === originalRequest) original.value = result;
  } catch (failure) {
    if (sequence === originalRequest)
      previewError.value = failure instanceof Error ? failure.message : '暂时无法读取原题';
  } finally {
    if (sequence === originalRequest) previewBusy.value = false;
  }
}
function reviewDraft(draft: LectureDraft) {
  publishDraft.value = draft;
  publishOpen.value = true;
}
function onDraftPublished() {
  if (overview.value)
    overview.value.drafts = overview.value.drafts.filter(
      (draft) => draft.source.id !== publishDraft.value?.source.id,
    );
  publishDraft.value = undefined;
  void loadOverview();
}
</script>

<template>
  <section v-if="classes.length" class="lecture-panel" aria-labelledby="class-lecture-heading">
    <header class="lecture-header">
      <div>
        <h2 id="class-lecture-heading">课后讲评</h2>
        <p>根据本班已判分的答卷找出值得讲的题。</p>
      </div>
      <div class="lecture-controls">
        <label class="lecture-class">
          <span>班级</span>
          <select v-model="activeClassId" aria-label="讲评班级" :disabled="saving">
            <option v-for="item in classes" :key="item.id" :value="item.id">{{ item.name }}</option>
          </select>
        </label>
        <button type="button" :disabled="saving || loading" @click="loadOverview">刷新讲评</button>
      </div>
    </header>

    <p v-if="loading && !overview" class="lecture-state" role="status">正在读取讲评数据…</p>
    <div v-else-if="error" class="lecture-state">
      <span>{{ error }}</span>
      <button type="button" :disabled="loading" @click="loadOverview">重试</button>
    </div>
    <p v-else-if="!latest || !signals" class="lecture-state">
      本班暂无由你发布且已结束的测评。结束练习或考试后，可在这里查看讲评建议。
    </p>
    <template v-else>
      <div class="lecture-context">
        <BookOpen :size="16" aria-hidden="true" />
        <strong>{{ latest.source.title }}</strong><TeachingReport kind="assessment" :source-id="latest.source.id" :basis="latest.basis" compact />
        
        <span>已判分 {{ signals.graded }} / 已交卷 {{ signals.submitted }} 份</span>
        <span>{{ latest.basis === 'first' ? '每人取首次交卷' : '每人取最近一次交卷' }}</span>
      </div>
      <p v-if="signals.smallSample" class="lecture-state">
        样本较少：已判分答卷不足 15 份，只展示数据，不自动推荐。
      </p>
      <p v-else-if="!signals.recommendations.length" class="lecture-state">
        暂无达到推荐条件的题目。可在学情分析中查看完整作答情况。
      </p>
      <div v-if="signals.recommendations.length || signals.sample.length" class="lecture-grid">
        <article
          v-for="signal in signals.smallSample ? signals.sample : signals.recommendations"
          :key="signal.questionId"
          class="lecture-card"
        >
          <div class="lecture-card-title">
            <span v-if="!signals.smallSample" class="lecture-badge">优先讲评</span>
            <strong>第 {{ signal.number }} 题 · {{ signal.topic }}</strong>
          </div>
          <h3>{{ signal.prompt || '图片题，点击查看原题' }}</h3>
          <p class="lecture-numbers">
            {{ signal.answered }} 人作答，<strong
              >{{ signal.wrong }} 人答错<span v-if="signal.answered"
                >（{{ signal.wrongPercent }}%）</span
              ></strong
            >，另有 {{ signal.unanswered }} 人未答。
          </p>
          <p v-if="signal.commonWrong && !signals.smallSample" class="lecture-distractor">
            常见错选：{{ signal.commonWrong.count }} 人选了「{{ signal.commonWrong.label }}」。
          </p>
          <div class="lecture-actions">
            <button type="button" @click="readOriginal(latest.source, signal)">查看原题</button>
            <template v-if="!signals.smallSample">
              <span v-if="isInDraft(signal.questionId)" class="lecture-saved"
                ><ClipboardCheck :size="15" aria-hidden="true" />已加入草稿</span
              >
              <button
                v-else
                type="button"
                class="lecture-add"
                :disabled="saving"
                @click="setDraftQuestion(latest.source, signal.questionId, true)"
              >
                <Plus :size="15" aria-hidden="true" />加入订正草稿
              </button>
            </template>
          </div>
        </article>
      </div>
      <section
        v-if="signals.unansweredAlerts.length"
        class="lecture-unanswered"
        aria-label="未答提醒"
      >
        <h3>较多学生未答</h3>
        <p>先确认是否来不及作答或遇到了操作困难，不把未答当成答错。</p>
        <ul>
          <li v-for="signal in signals.unansweredAlerts" :key="signal.questionId">
            <button type="button" @click="readOriginal(latest.source, signal)">
              第 {{ signal.number }} 题
            </button>
            <span
              >{{ signal.unanswered }} 人未答（占已判分答卷 {{ signal.unansweredPercent }}%）</span
            >
          </li>
        </ul>
      </section>
      <details class="lecture-rule">
        <summary>推荐规则</summary>
        <p>
          至少 15 份已判分答卷，且本题至少 5 人答错、错率达到 25%
          才推荐。错率只按实际作答人数计算；未答从已判分答卷中单独统计。
        </p>
      </details>
    </template>

    <section v-if="overview?.drafts.length" class="lecture-drafts" aria-label="订正草稿">
      <header>
        <h3>订正草稿</h3>
        <p>已保存到系统，需核对后另行发布。</p>
      </header>
      <article v-for="draft in overview.drafts" :key="draft.source.id">
        <div class="lecture-draft-title">
          <strong>{{ draft.source.title }}</strong>
          <button type="button" class="lecture-add" :disabled="saving" @click="reviewDraft(draft)">
            核对订正练习 <ArrowRight :size="15" aria-hidden="true" />
          </button>
        </div>
        <ul>
          <li v-for="question in draft.questions" :key="question.id">
            <span>{{ question.label }}</span>
            <button
              type="button"
              :aria-label="`从草稿移出：${question.label}`"
              :disabled="saving"
              @click="setDraftQuestion(draft.source, question.id, false)"
            >
              移出
            </button>
          </li>
        </ul>
      </article>
    </section>
  </section>
  <el-dialog v-model="previewOpen" title="查看原题" width="min(740px, 92vw)" destroy-on-close>
    <p v-if="previewBusy" role="status">正在读取原题…</p>
    <p v-else-if="previewError" role="alert">{{ previewError }}</p>
    <AnswerQuestionCard
      v-else-if="original"
      :question="original.question"
      :index="original.number - 1"
      :marked="false"
      :reviewed="true"
      :show-score="false"
      readonly
    />
  </el-dialog>
  <AssessmentFollowupDialog
    v-if="publishOpen && publishDraft && publishSource"
    v-model="publishOpen"
    :source="publishSource"
    kind="correction"
    :questions="publishDraft.questions"
    :recommended-question-ids="publishDraft.questions.map((question) => question.id)"
    :lecture-draft-revision="publishDraft.revision"
    @created="onDraftPublished"
  />
</template>

<style scoped>
.lecture-panel {
  min-width: 0;
  padding: clamp(18px, 2vw, 28px);
  margin-top: 18px;
  border: 1px solid #dfdfd3;
  border-radius: 20px;
  background: #fcfbf6;
  color: #26362f;
}
.lecture-header,
.lecture-controls,
.lecture-context,
.lecture-actions,
.lecture-draft-title,
.lecture-card-title,
.lecture-class {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.lecture-header,
.lecture-draft-title {
  justify-content: space-between;
}
.lecture-panel h2,
.lecture-panel h3,
.lecture-panel p {
  margin: 0;
}
.lecture-panel h2 {
  font-size: 22px;
}
.lecture-header p,
.lecture-context,
.lecture-rule,
.lecture-panel .lecture-state,
.lecture-drafts p {
  color: #58645c;
  font-size: 13px;
}
.lecture-header p {
  margin-top: 4px;
}
.lecture-class {
  color: #58645c;
  font-size: 13px;
}
.lecture-class select {
  max-width: 220px;
  min-height: 34px;
  padding: 4px 10px;
  color: #26362f;
  border: 1px solid #d6d9cd;
  border-radius: 8px;
  background: #fcfbf6;
}
.lecture-context {
  margin: 15px 0;
  gap: 8px 14px;
}
.lecture-context strong {
  color: #26362f;
  overflow-wrap: anywhere;
}
.lecture-panel .lecture-state {
  padding: 11px 13px;
  margin-top: 10px;
  background: #f0eee5;
  border-radius: 8px;
}
.lecture-state button {
  margin-left: 8px;
}
.lecture-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 260px), 1fr));
  gap: 12px;
  margin-top: 12px;
}
.lecture-card {
  display: flex;
  flex-direction: column;
  gap: 9px;
  min-width: 0;
  padding: 15px;
  border: 1px solid #dddfd1;
  border-radius: 12px;
  background: #fffefa;
  overflow-wrap: anywhere;
}
.lecture-card h3 {
  font-size: 15px;
  line-height: 1.5;
}
.lecture-card-title {
  font-size: 13px;
}
.lecture-badge {
  padding: 2px 7px;
  border-radius: 5px;
  color: #704515;
  background: #f6ead1;
}
.lecture-numbers,
.lecture-distractor,
.lecture-unanswered,
.lecture-drafts {
  font-size: 13px;
}
.lecture-numbers strong {
  color: #855130;
}
.lecture-distractor {
  color: #665a48;
}
.lecture-actions {
  margin-top: auto;
  padding-top: 3px;
  gap: 8px;
}
.lecture-panel button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 32px;
  border: 1px solid transparent;
  padding: 3px 7px;
  border-radius: 6px;
  background: transparent;
  color: #265442;
  font: inherit;
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 3px;
}
.lecture-panel button:hover:not(:disabled) {
  background: #edf1e7;
}
.lecture-panel button:focus-visible,
.lecture-panel select:focus-visible,
.lecture-rule summary:focus-visible {
  outline: 2px solid #66816f;
  outline-offset: 2px;
}
.lecture-panel button:disabled {
  opacity: 0.55;
  cursor: default;
}
.lecture-panel button.lecture-add {
  border-color: #b8cabd;
  text-decoration: none;
}
.lecture-saved {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: #425e4b;
  font-size: 13px;
}
.lecture-unanswered,
.lecture-drafts {
  margin-top: 14px;
  border-top: 1px solid #e1e0d5;
  padding-top: 12px;
}
.lecture-unanswered h3,
.lecture-drafts h3 {
  margin-bottom: 3px;
  font-size: 15px;
}
.lecture-unanswered p {
  color: #5d6259;
}
.lecture-unanswered ul,
.lecture-drafts ul {
  margin: 5px 0 0;
  padding: 0;
  list-style: none;
}
.lecture-unanswered li,
.lecture-drafts li {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
}
.lecture-unanswered li button {
  padding-left: 0;
}
.lecture-drafts article {
  margin-top: 10px;
  padding: 9px 12px;
  border: 1px solid #e2dfd5;
  border-radius: 9px;
}
.lecture-draft-title strong,
.lecture-drafts li span {
  overflow-wrap: anywhere;
}
.lecture-rule {
  margin-top: 12px;
}
.lecture-rule summary {
  display: list-item;
  width: fit-content;
  cursor: pointer;
}
.lecture-rule p {
  margin-top: 4px;
}
</style>
