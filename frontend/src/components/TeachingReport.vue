<script setup lang="ts">
import { ref, computed, watch } from 'vue';
import { FileText } from 'lucide-vue-next';
import { request, downloadFile } from '../api';
const props = defineProps<{
  kind: 'assessment' | 'lesson';
  sourceId: string | number;
  basis?: 'first' | 'latest';
  compact?: boolean;
}>();
interface Report {
  title: string;
  subtitle: string;
  basis: string;
  summary: string;
  metrics: { label: string; value: string }[];
  sections: { heading: string; lines: string[] }[];
  followup: string[];
  generated: string;
}
const path = computed(
  () =>
    '/teaching-reports/' + props.kind + '/' + props.sourceId + '?basis=' + (props.basis || 'first'),
);
const report = ref<Report>(),
  open = ref(false),
  names = ref(false),
  busy = ref(false),
  saving = ref(''),
  error = ref(''),
  downloadError = ref('');
let version = 0;
async function load() {
  const ticket = ++version;
  busy.value = true;
  error.value = '';
  downloadError.value = '';
  names.value = false;
  report.value = undefined;
  try {
    const r = await request<Report>(path.value);
    if (ticket === version) report.value = r;
  } catch (e) {
    if (ticket === version) error.value = e instanceof Error ? e.message : '报告生成失败';
  } finally {
    if (ticket === version) busy.value = false;
  }
}
watch(
  path,
  () => {
    version++;
    open.value = false;
    report.value = undefined;
    if (!props.compact) void load();
  },
  { immediate: true },
);
function show() {
  open.value = true;
  names.value = false;
  void load();
}
async function save(type: 'docx' | 'pdf') {
  if (!report.value || saving.value) return;
  const name = report.value.title.replace(/[\\/:*?"<>|]/g, '-').slice(0, 65);
  saving.value = type;
  downloadError.value = '';
  try {
    await downloadFile(
      path.value + '&format=' + type + '&names=' + names.value,
      name + '-教学报告' + (names.value ? '-含名单' : '') + '.' + type,
    );
  } catch (e) {
    downloadError.value = e instanceof Error ? e.message : '导出失败，请重试';
  } finally {
    saving.value = '';
  }
}
</script>
<template>
  <el-button v-if="compact" link type="primary" @click.stop="show"
    ><FileText :size="15" />教学报告</el-button
  >
  <div v-else class="tr-preview">
    <FileText :size="21" aria-hidden="true" />
    <div>
      <b>教学报告</b>
      <p aria-live="polite">{{ busy ? '正在汇总教学数据…' : error || report?.summary }}</p>
    </div>
    <el-button plain type="primary" :disabled="busy" @click="show">{{
      error ? '重试' : '查看与导出'
    }}</el-button>
  </div>
  <el-dialog
    v-if="open"
    v-model="open"
    append-to-body
    title="教学报告"
    width="min(840px, 95vw)"
    top="5vh"
    @closed="names = false"
  >
    <p v-if="busy" role="status">正在生成教学报告…</p>
    <p v-else-if="error" role="alert">{{ error }} <el-button @click="load">重试</el-button></p>
    <article v-else-if="report" class="tr-paper">
      <h2>{{ report.title }}</h2>
      <small>{{ report.subtitle }}</small>
      <dl>
        <div v-for="m in report.metrics" :key="m.label">
          <dt>{{ m.label }}</dt>
          <dd>{{ m.value }}</dd>
        </div>
      </dl>
      <small>{{ report.basis }}</small>
      <p class="tr-summary">{{ report.summary }}</p>
      <section v-for="s in report.sections" :key="s.heading">
        <h3>{{ s.heading }}</h3>
        <ul>
          <li v-for="(line, i) in s.lines" :key="i">{{ line }}</li>
        </ul>
      </section>
      <section v-if="names">
        <h3>跟进名单</h3>
        <p v-for="(line, i) in report.followup" :key="i">{{ line }}</p>
      </section>
      <small>生成于 {{ report.generated }} · 导出时按最新数据重新生成</small>
    </article>
    <template #footer
      ><div v-if="report" class="tr-actions">
        <el-checkbox v-if="report.followup.length" v-model="names" :disabled="!!saving"
          >显示并导出跟进名单</el-checkbox
        >
        <div>
          <el-button :disabled="!!saving" @click="load">刷新</el-button
          ><el-button :disabled="!!saving" :loading="saving === 'docx'" @click="save('docx')"
            >导出 Word</el-button
          ><el-button
            type="primary"
            :disabled="!!saving"
            :loading="saving === 'pdf'"
            @click="save('pdf')"
            >导出 PDF</el-button
          >
        </div>
        <span v-if="downloadError" role="alert">{{ downloadError }}</span>
      </div></template
    >
  </el-dialog>
</template>
<style scoped>
.tr-preview,
.tr-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.tr-preview {
  background: #f0f7f3;
  color: #165949;
  border: 1px solid #d6e8de;
  padding: 14px 18px;
  border-radius: 12px;
  margin: 0 0 16px;
  font-size: 15px;
}
.tr-preview div {
  flex: 1;
  min-width: 175px;
}
.tr-preview p {
  margin: 3px 0 0;
  line-height: 1.6;
  color: #3b5a52;
  font-size: 14px;
}
.tr-paper {
  max-height: 65vh;
  overflow: auto;
  padding: 4px 16px 16px 8px;
  color: #263d39;
  font-size: 15px;
  line-height: 1.7;
  overflow-wrap: anywhere;
  text-align: left;
  white-space: normal;
}
.tr-paper h2 {
  font-size: 23px;
  margin: 0 0 4px;
}
.tr-paper small {
  color: #62766f;
  font-size: 13px;
}
.tr-paper dl {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  background: #f1f7f4;
  border-radius: 12px;
  padding: 16px;
  margin: 16px 0 6px;
  gap: 10px;
}
.tr-paper dd {
  font-size: 23px;
  color: #155e50;
  font-weight: 650;
  margin: 0;
}
.tr-summary {
  border-left: 3px solid #38816a;
  padding: 4px 12px;
}
.tr-paper section {
  border-top: 1px solid #e3eae6;
  padding: 13px 0;
}
.tr-paper h3 {
  font-size: 16px;
  margin: 0;
  color: #18594c;
}
.tr-paper ul {
  margin: 6px 0;
  padding-left: 20px;
}
.tr-paper li + li {
  margin-top: 5px;
}
.tr-actions {
  justify-content: space-between;
}
.tr-actions div {
  margin-left: auto;
}
.tr-actions span[role='alert'] {
  color: #aa3030;
}
@media (max-width: 570px) {
  .tr-paper dl {
    grid-template-columns: repeat(2, 1fr);
  }
  .tr-actions .el-button {
    padding: 6px 9px;
    margin-left: 4px;
  }
}
</style>
