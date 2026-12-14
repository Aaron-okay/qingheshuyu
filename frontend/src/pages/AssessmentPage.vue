<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { useRoute, useRouter } from 'vue-router';
import { BookOpen, Timer, ArrowUpRight, Copy, ExternalLink, Upload, Plus } from 'lucide-vue-next';
import PageHeading from '../components/PageHeading.vue';
import AssessmentQuestionBank from '../components/AssessmentQuestionBank.vue';
import AssessmentPublications from '../components/AssessmentPublications.vue';
import AssessmentStudentAccess from '../components/AssessmentStudentAccess.vue';
import AssessmentRecords from '../components/AssessmentRecords.vue';
import AssessmentGuideBanner from '../components/AssessmentGuideBanner.vue';
import { assessmentTab, type AssessmentTab } from '../navigation';
import { useAssessmentGuide } from '../assessment/useAssessmentGuide';
import { useAssessmentSpotlight } from '../assessment/useAssessmentSpotlight';
import { assessmentGuideTab } from '../assessment/assessmentGuide';
import type { AssessmentSpotlight } from '../assessment/assessmentSpotlight';
import { appState } from '../store';
import { useRememberedTabScroll } from '../components/useRememberedTabScroll';
const router = useRouter(),
  route = useRoute(),
  recordPublicationId = ref(''),
  recordView = ref<'list' | 'analysis'>('list');
const active = computed(() => assessmentTab(route.query.tab));
const visited = ref(new Set<AssessmentTab>([active.value]));
useRememberedTabScroll(active, () => route.path === '/assessment');
watch(active, (tab) => {
  if (route.path === '/assessment') visited.value.add(tab);
});
const bank = ref<InstanceType<typeof AssessmentQuestionBank>>();
const publisher = ref<InstanceType<typeof AssessmentPublications>>();
const guide = useAssessmentGuide();
const { teacherId, progress, active: guideActive } = guide;
const guideVisible = computed(
  () => active.value === 'questions' || active.value === 'publications',
);
const guideTab = computed(() => assessmentGuideTab(progress.value?.step));
const guideIsElsewhere = computed(() => !!guideTab.value && active.value !== guideTab.value);
const hasPublishClasses = computed(() =>
  appState.catalogs.classes.some((row) => row.term_id === appState.termId),
);
const guideUnavailable = computed(() => {
  if (bank.value?.importDialogActive) return true;
  if (publisher.value?.publicationDialogActive) return true;
  if (progress.value?.step === 'template' || progress.value?.step === 'import')
    return active.value === 'questions' && !bank.value;
  return active.value === 'publications' && !publisher.value;
});
const spotlight = computed<AssessmentSpotlight | undefined>(() => {
  const step = progress.value?.step;
  if (!guideVisible.value || !guide.spotlightEnabled.value || !guideActive.value || !step) return;
  if (bank.value?.importDialogActive) return bank.value.importSpotlight;
  if (publisher.value?.publicationDialogActive) return publisher.value.publicationSpotlight;
  if (guideUnavailable.value || guideIsElsewhere.value) return;
  if (step === 'template') return 'template-download';
  if (step === 'import') return 'import-entry';
  if (!hasPublishClasses.value) return 'publish-no-class';
  return step === 'review' ? 'publish-resume' : 'publish-entry';
});
useAssessmentSpotlight(spotlight, guide.spotlightRevision, guide.pauseSpotlight);

function restartGuide() {
  guide.advance({ type: 'restart' });
  guide.showSpotlight();
  selectTab('questions');
}
function showGuideStep() {
  if (!guideTab.value || guideUnavailable.value) return;
  guide.showSpotlight();
  selectTab(guideTab.value);
}
function followImportedQuestions() {
  if (guide.spotlightEnabled.value && progress.value?.step === 'publish') selectTab('publications');
}
const showingBank = computed(() => active.value === 'questions');
const showingAnalysis = computed(
  () => active.value === 'records' && recordView.value === 'analysis',
);
function selectTab(value: unknown) {
  const tab = assessmentTab(value);
  if (tab === active.value) return;
  void router.replace({ query: { ...route.query, tab: tab === 'questions' ? undefined : tab } });
}
const studentUrl = computed(() => `${window.location.origin}/#/student`);
const showAssessmentIntro = computed(
  () => !showingBank.value && (active.value !== 'records' || recordView.value !== 'analysis'),
);
function showRecords(id: string, view: 'list' | 'analysis') {
  recordPublicationId.value = id;
  recordView.value = view;
  selectTab('records');
}
async function copyLink() {
  try {
    await navigator.clipboard.writeText(studentUrl.value);
    ElMessage.success('学生入口已复制');
  } catch {
    ElMessage.info('请选中右侧地址复制。');
  }
}
</script>
<template>
  <div :class="{ 'typeset-bank-page': showingBank, 'assessment-analysis-view': showingAnalysis }">
    <header v-if="showingBank" class="typeset-bank-header">
      <p class="typeset-bank-kicker">题库与测评</p>
      <div class="typeset-bank-heading-row">
        <div class="typeset-bank-title">
          <h1>题库管理</h1>
          <span v-if="bank"
            >{{ bank.chapterCount }} 个题库 <i>·</i> {{ bank.totalQuestions }} 道题目</span
          >
        </div>
        <div class="typeset-bank-actions" aria-label="题库操作">
          <el-button v-if="teacherId && !guideActive" text @click="restartGuide"
            >发布指引</el-button
          >
          <button
            type="button"
            class="typeset-template-action"
            data-assessment-spotlight="template-download"
            :disabled="!bank"
            @click="bank?.downloadQuestionTemplate()"
          >
            下载模板
          </button>
          <el-button
            :icon="Upload"
            :disabled="!bank"
            data-assessment-spotlight="import-entry"
            @click="bank?.openImport()"
            >批量导入</el-button
          >
          <el-button type="primary" :icon="Plus" :disabled="!bank" @click="bank?.openEditor()"
            >新建题目</el-button
          >
        </div>
      </div>
    </header>
    <PageHeading
      v-if="showAssessmentIntro"
      title="题库与测评"
      subtitle="准备题目，发布到班级，查看每一份答卷。"
    >
      <el-button
        v-if="teacherId && !guideActive && active === 'publications'"
        text
        @click="restartGuide"
        >发布指引</el-button
      >
    </PageHeading>
    <AssessmentGuideBanner
      v-if="guideVisible"
      :unavailable="guideUnavailable"
      :no-classes="!hasPublishClasses"
      :next-tab-label="
        guideIsElsewhere ? (guideTab === 'questions' ? '题库管理' : '班级发布') : undefined
      "
      @action="showGuideStep"
      @file-ready="guide.advance({ type: 'template-ready' })"
    />
    <div v-if="showAssessmentIntro" class="assessment-entry">
      <div>
        <strong>学生答题入口</strong><span>先开通学生账号，再将练习或考试发布到班级。</span>
      </div>
      <div class="assessment-entry-link">
        <el-input :model-value="studentUrl" readonly aria-label="学生答题入口地址" /><el-button
          @click="copyLink"
          ><Copy :size="15" />复制</el-button
        ><a :href="studentUrl" target="_blank" rel="noopener"
          >打开入口<ExternalLink :size="14"
        /></a>
      </div>
    </div>
    <el-tabs
      :model-value="active"
      class="assessment-tabs"
      :class="{ 'typeset-bank-tabs': showingBank }"
      @update:model-value="selectTab"
      ><el-tab-pane label="题库管理" name="questions"
        ><AssessmentQuestionBank
          v-if="visited.has('questions')"
          ref="bank"
          @ready-to-compose="followImportedQuestions" /></el-tab-pane
      ><el-tab-pane label="班级发布" name="publications"
        ><AssessmentPublications
          v-if="visited.has('publications')"
          ref="publisher"
          @records="showRecords" /></el-tab-pane
      ><el-tab-pane label="学生账号" name="access"
        ><AssessmentStudentAccess v-if="active === 'access'" /></el-tab-pane
      ><el-tab-pane label="答题记录" name="records"
        ><AssessmentRecords
          v-if="visited.has('records')"
          :active="active === 'records'"
          :publication-id="recordPublicationId"
          v-model:view="recordView" /></el-tab-pane
      ><el-tab-pane label="示例体验" name="preview"
        ><section v-if="active === 'preview'" class="panel assessment-preview">
          <h2>先试一试答题界面</h2>
          <p class="muted">10道信息科技示例题，记录归属当前教师账号，不计入学生课堂成绩。</p>
          <div class="assessment-preview-modes">
            <article class="card-border-beam">
              <BookOpen :size="28" />
              <h3>自主练习</h3>
              <p>不限时，可暂停，交卷后查看答案与解析。</p>
              <el-button type="primary" @click="router.push('/answer-preview?mode=practice')"
                >进入练习<ArrowUpRight :size="16"
              /></el-button>
            </article>
            <article class="card-border-beam">
              <Timer :size="28" />
              <h3>限时测验</h3>
              <p>20分钟，交卷后统一查看答案与解析。</p>
              <el-button @click="router.push('/answer-preview?mode=exam')"
                >进入测验<ArrowUpRight :size="16"
              /></el-button>
            </article>
          </div></section></el-tab-pane
    ></el-tabs>
  </div>
</template>
<style scoped>
.assessment-analysis-view :deep(.assessment-tabs > .el-tabs__header),
.assessment-analysis-view :deep(.assessment-record-tabs > .el-tabs__header) {
  display: none;
}
.assessment-analysis-view :deep(.el-tabs__content) {
  overflow: visible;
}
.typeset-bank-page {
  --bank-paper: #fffdfa;
  --bank-line: #dce5df;
  --bank-ink: #173732;
  --bank-muted: #516963;
  --bank-green: #226144;
  font-family: var(--classroom-typeset);
  font-synthesis: none;
  color: var(--bank-ink);
}
.typeset-bank-header {
  padding: 0 5px 30px clamp(5px, 1.2vw, 18px);
}
.typeset-bank-kicker {
  display: flex;
  align-items: center;
  gap: 9px;
  margin: 0 0 13px;
  color: #355a50;
  font-size: 15px;
  font-weight: 550;
}
.typeset-bank-kicker::before {
  width: 3px;
  height: 17px;
  content: '';
  border-radius: 3px;
  background: #e7c252;
}
.typeset-bank-heading-row,
.typeset-bank-title,
.typeset-bank-actions {
  display: flex;
  align-items: center;
}
.typeset-bank-heading-row {
  justify-content: space-between;
  gap: 16px;
}
.typeset-bank-title {
  align-items: baseline;
  gap: clamp(12px, 1.5vw, 22px);
}
.typeset-bank-title h1 {
  margin: 0;
  color: #102f2c;
  font: inherit;
  font-size: clamp(32px, 2.84vw, 42px);
  line-height: 1.25;
  font-weight: 650;
  white-space: nowrap;
}
.typeset-bank-title span {
  color: var(--bank-muted);
  font-size: 16px;
  font-variant-numeric: tabular-nums;
}
.typeset-bank-title i {
  margin: 0 5px;
  font-style: normal;
}
.typeset-bank-actions {
  gap: 12px;
  flex-shrink: 0;
}
.typeset-template-action {
  padding: 6px 2px;
  color: #285f49;
  background: transparent;
  border: 0;
  font: inherit;
  font-size: 15px;
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
}
.typeset-template-action:hover {
  text-decoration: underline;
  text-underline-offset: 4px;
}
.typeset-template-action:disabled {
  opacity: 0.45;
}
.typeset-bank-actions .el-button {
  min-height: 45px;
  padding-inline: 15px;
  margin: 0;
  font-size: 15px;
  font-weight: 550;
}
.typeset-bank-actions .el-button:not(.el-button--primary) {
  border-color: #9db9ac;
  color: #245440;
  background: #f7fcf8b0;
}
.typeset-bank-actions .el-button--primary {
  --el-button-bg-color: #226446;
  --el-button-border-color: #1f593e;
}
.assessment-tabs.typeset-bank-tabs :deep(.el-tabs__nav-wrap::after) {
  height: 1px;
  background: #a9cec1;
}
.assessment-tabs.typeset-bank-tabs :deep(.el-tabs__active-bar) {
  height: 3px;
  border-radius: 5px 5px 0 0;
  background: #267052;
}
.assessment-tabs.typeset-bank-tabs :deep(.el-tabs__item) {
  font-weight: 400;
  color: #47635c;
  font-size: 16px;
  height: 58px;
  padding-inline: clamp(12px, 1.7vw, 25px);
}
.assessment-tabs.typeset-bank-tabs :deep(.el-tabs__item.is-active) {
  color: #215f48;
  font-weight: 600;
}
.assessment-tabs.typeset-bank-tabs :deep(.el-tabs__header) {
  margin-bottom: clamp(18px, 1.95vw, 29px);
}
@media (max-width: 1230px) {
  .typeset-bank-title span {
    font-size: 13px;
  }
  .typeset-bank-actions {
    gap: 8px;
  }
  .typeset-bank-actions .el-button {
    padding-inline: 10px;
    font-size: 14px;
  }
}
.assessment-entry {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  padding: 20px 24px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 14px;
  margin-bottom: 24px;
}
.assessment-entry > div:first-child {
  display: grid;
  gap: 7px;
}
.assessment-entry strong {
  font-size: 14px;
}
.assessment-entry span {
  font-size: 12px;
  color: var(--muted);
}
.assessment-entry-link {
  display: flex;
  align-items: center;
  gap: 12px;
}
.assessment-entry-link > .el-input {
  width: 285px;
}
.assessment-entry-link > a {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  white-space: nowrap;
}
.assessment-tabs :deep(.el-tabs__item) {
  font-size: 15px;
  padding: 0 26px;
  height: 48px;
}
.assessment-tabs :deep(.el-tabs__header) {
  margin-bottom: 20px;
}
.assessment-preview {
  padding: 32px;
}
.assessment-preview > h2 {
  margin-bottom: 12px;
}
.assessment-preview > p {
  font-size: 13px;
}
.assessment-preview-modes {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 24px;
  margin-top: 28px;
}
.assessment-preview-modes article {
  padding: 28px;
  border: 1px solid var(--border);
  border-radius: 12px;
}
.assessment-preview-modes h3 {
  font-size: 20px;
  margin: 14px 0;
}
.assessment-preview-modes p {
  font-size: 13px;
  color: var(--muted);
  margin-bottom: 22px;
}
.assessment-preview-modes .el-button {
  gap: 10px;
}
</style>
