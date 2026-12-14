<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { ShieldCheck } from 'lucide-vue-next';
import { request, runAction } from '../api';
import { appState, termClasses } from '../store';
import { dateString } from '../utils';
import type { Student } from '../types';
import PageHeading from '../components/PageHeading.vue';
const classId = ref(''),
  studentId = ref(''),
  students = ref<Student[]>([]),
  busy = ref(false),
  loaded = ref(false),
  existing = ref(false),
  rosterLoading = ref(false),
  profileLoading = ref(false),
  readError = ref(''),
  form = reactive({
    marked: true,
    notes: '',
    validFrom: dateString(),
    validUntil: '',
    reviewOn: '',
  });
const authorized = computed(() => !!appState.user?.canManageSupport);
const selectedStudent = computed(() =>
  students.value.find((student) => student.id === studentId.value),
);
let rosterSequence = 0,
  profileSequence = 0;
watch(
  termClasses,
  (classes) => {
    if (!classes.some((schoolClass) => schoolClass.id === classId.value))
      classId.value = classes[0]?.id || '';
  },
  { immediate: true },
);
async function loadStudents() {
  const sequence = ++rosterSequence;
  profileSequence++;
  const requestedClassId = classId.value;
  studentId.value = '';
  students.value = [];
  loaded.value = false;
  profileLoading.value = false;
  readError.value = '';
  if (!requestedClassId || !authorized.value) {
    rosterLoading.value = false;
    return;
  }
  rosterLoading.value = true;
  try {
    const response = await request<Student[]>(`/classes/${requestedClassId}/students`);
    if (sequence === rosterSequence && classId.value === requestedClassId)
      students.value = response;
  } catch (error) {
    if (sequence === rosterSequence)
      readError.value = error instanceof Error ? error.message : '学生名单读取失败';
  } finally {
    if (sequence === rosterSequence) rosterLoading.value = false;
  }
}
watch([classId, authorized], loadStudents, { immediate: true });
async function read() {
  const sequence = ++profileSequence;
  const requestedClassId = classId.value,
    requestedStudentId = studentId.value;
  loaded.value = false;
  readError.value = '';
  if (!requestedStudentId || !authorized.value) {
    profileLoading.value = false;
    return;
  }
  profileLoading.value = true;
  try {
    const response = await request<{
      profile: null | {
        payload: { marked: boolean; notes: string };
        valid_from: string;
        valid_until: string | null;
        review_on: string | null;
      };
    }>(`/classes/${requestedClassId}/support/${requestedStudentId}`);
    if (
      sequence !== profileSequence ||
      classId.value !== requestedClassId ||
      studentId.value !== requestedStudentId
    )
      return;
    existing.value = response.profile !== null;
    Object.assign(form, {
      marked: response.profile?.payload.marked ?? true,
      notes: response.profile?.payload.notes || '',
      validFrom: response.profile?.valid_from || dateString(),
      validUntil: response.profile?.valid_until || '',
      reviewOn: response.profile?.review_on || '',
    });
    loaded.value = true;
  } catch (error) {
    if (sequence === profileSequence)
      readError.value = error instanceof Error ? error.message : '关怀档案读取失败';
  } finally {
    if (sequence === profileSequence) profileLoading.value = false;
  }
}
watch(studentId, read);
async function save() {
  if (
    busy.value ||
    !loaded.value ||
    !authorized.value ||
    !studentId.value ||
    !form.notes.trim() ||
    !form.validFrom
  )
    return;
  busy.value = true;
  const requestedClassId = classId.value,
    requestedStudentId = studentId.value;
  const saved = await runAction(
    () => request(`/classes/${requestedClassId}/support/${requestedStudentId}`, 'PUT', { ...form }),
    '关怀档案已加密保存',
  );
  if (saved && classId.value === requestedClassId && studentId.value === requestedStudentId)
    existing.value = true;
  busy.value = false;
}
</script>
<template>
  <PageHeading
    title="关怀档案"
    subtitle="仅在独立授权页面查看和维护，不在普通名单、排座或课堂投屏中显示。"
  />
  <div v-if="authorized" class="notice warning">
    <ShieldCheck :size="18" />此页包含受限信息，请在个人屏幕上使用。每次查看和修改都会记录操作人。
  </div>
  <section v-if="authorized" class="panel">
    <div class="support-guide">
      <h2>如何新增关怀学生？</h2>
      <ol>
        <li>选择班级和学生</li>
        <li>开启关怀标记</li>
        <li>填写说明和生效日期</li>
        <li>保存关怀档案</li>
      </ol>
      <p>从已导入的班级名单中选择学生；截止日期和复查日期可以不填。</p>
    </div>
    <div class="filter-bar">
      <label>班级</label
      ><el-select v-model="classId" :disabled="busy" aria-label="关怀班级"
        ><el-option
          v-for="schoolClass in termClasses"
          :key="schoolClass.id"
          :value="schoolClass.id"
          :label="schoolClass.name" /></el-select
      ><label>学生</label
      ><el-select
        v-model="studentId"
        filterable
        :disabled="busy || rosterLoading || !classId"
        :loading="rosterLoading"
        placeholder="选择学生后新增或编辑档案"
        aria-label="关怀学生"
        ><el-option
          v-for="student in students"
          :key="student.id"
          :value="student.id"
          :label="`${student.name} · ${student.student_no}`"
      /></el-select>
    </div>
    <div v-if="readError" class="notice warning" role="alert">
      {{ readError }}<el-button @click="studentId ? read() : loadStudents()">重新读取</el-button>
    </div>
    <div v-if="profileLoading" class="empty-state" role="status">正在读取所选学生的档案…</div>
    <h2 v-if="loaded" class="support-section-title">
      {{ existing ? '编辑关怀档案' : '新增关怀档案' }} · {{ selectedStudent?.name }}
    </h2>
    <el-form
      v-if="loaded && appState.user?.canManageSupport"
      class="support-form"
      :disabled="busy"
      label-position="top"
      ><el-form-item label="关怀标记"
        ><el-switch v-model="form.marked" aria-label="启用关怀标记" /><span class="muted field-hint"
          >有效期内开启标记后，该学生会自动排除随机抽答；标记仅在本页可见。</span
        ></el-form-item
      ><el-form-item label="说明与教学支持建议（必填）"
        ><el-input
          v-model="form.notes"
          type="textarea"
          :rows="5"
          maxlength="4000"
          show-word-limit
          placeholder="记录必要的教学支持说明，避免不必要的个人信息。"
      /></el-form-item>
      <div class="form-triple">
        <el-form-item label="生效日期"
          ><el-date-picker
            v-model="form.validFrom"
            type="date"
            value-format="YYYY-MM-DD" /></el-form-item
        ><el-form-item label="截止日期（选填）"
          ><el-date-picker
            v-model="form.validUntil"
            type="date"
            value-format="YYYY-MM-DD" /></el-form-item
        ><el-form-item label="复查日期（选填）"
          ><el-date-picker v-model="form.reviewOn" type="date" value-format="YYYY-MM-DD"
        /></el-form-item>
      </div>
      <el-button
        type="primary"
        :loading="busy"
        :disabled="!form.notes.trim() || !form.validFrom"
        @click="save"
        >{{ existing ? '保存关怀档案' : '新增关怀档案' }}</el-button
      ></el-form
    >
    <div v-if="!loaded && !profileLoading && !readError" class="empty-state">
      <ShieldCheck :size="30" />
      <h3>{{ !classId ? '请先导入班级和学生名单' : '选择学生新增或编辑档案' }}</h3>
      <p>档案不会随班级名单批量加载。</p>
    </div>
  </section>
  <section v-else class="panel empty-state">
    <ShieldCheck :size="30" />
    <h3>此账号尚未开通关怀档案权限</h3>
    <p>请管理员在教学设置中授权关怀档案，并分配负责班级。</p>
  </section>
</template>

<style scoped>
.support-guide {
  background: var(--brand-soft);
  border-radius: 12px;
  padding: 16px 20px;
  margin-bottom: 20px;
}
.support-guide h2 {
  margin: 0 0 12px;
  font-size: 17px;
}
.support-guide ol {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 28px;
  margin: 0;
  padding-left: 20px;
  line-height: 1.6;
}
.support-guide p {
  margin: 12px 0 0;
  color: var(--muted);
  font-size: 12px;
}
.support-section-title {
  font-size: 18px;
  margin: 22px 0 18px;
}
</style>
