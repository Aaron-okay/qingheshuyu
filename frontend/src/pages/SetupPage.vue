<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { Check, ArrowRight, RotateCw } from 'lucide-vue-next';
import { appState, loadCatalogs, selectedTerm, termClasses } from '../store';
import { request } from '../api';
import type { SetupProgress, CatalogFormKind } from '../types';
import PageHeading from '../components/PageHeading.vue';
import CatalogFormDialog from '../components/CatalogFormDialog.vue';
import ImportDialog from '../components/ImportDialog.vue';
import TeacherAccountFormDialog from '../components/TeacherAccountFormDialog.vue';

const router = useRouter();
const progress = ref<SetupProgress>();
const activeStep = ref('term');
const loading = ref(false);
const failure = ref('');
const catalogDialog = ref(false);
const catalogKind = ref<CatalogFormKind>('term');
const roomKind = ref<'lab' | 'classroom'>('lab');
const classId = ref('');
const importStudents = ref(false);
const importClasses = ref(false);
const teacherDialog = ref(false);
const setupTotal = computed(() => progress.value?.total ?? 9);
const currentStep = computed(() =>
  progress.value?.steps.find((step) => step.key === activeStep.value),
);
const labs = computed(() => appState.catalogs.rooms.filter((room) => room.kind === 'lab'));
const classrooms = computed(() =>
  appState.catalogs.rooms.filter((room) => room.kind === 'classroom'),
);
const notes: Record<string, string> = {
  term: '先确定本学期的起止日期，课表会按教学周安排。',
  subjects: '先添加排课与题库共用的学科，例如「信息科技」。建立班级后，再分配给教师。',
  classes: '只需填写班级名称，也可以一次导入多个班级。班级编码留空会自动生成。',
  teachers: '为教师开通账号，同时选择本学期负责的班级和任教学科。教师首次登录时须修改初始密码。',
  students: '选择一个班级，再导入学生名单。只有姓名是必填项，也支持每行粘贴一个姓名。',
  resources: '添加机房和普通教室。普通教室用于纪律未通过后的下节课地点安排。',
  layout:
    '先选择常用布局、竖列数量和每列座位数，再拖动微调。每组座位从上到下编号，保存后保留独立布局版本。',
  seating: '为每个班级选择机房，按名单或随机排座，再发布座位安排。',
  timetable: '课表一般每学期导入一次。日常临时调整直接在对应课次中调课或取消。',
};
async function loadProgress(chooseNext = false) {
  if (appState.user?.role !== 'admin') return;
  loading.value = true;
  failure.value = '';
  try {
    progress.value = await request<SetupProgress>(
      `/setup/progress${appState.termId ? '?termId=' + appState.termId : ''}`,
    );
    if (chooseNext)
      activeStep.value = progress.value.steps.find((step) => !step.complete)?.key || 'timetable';
  } catch (error) {
    failure.value = error instanceof Error ? error.message : '无法读取配置进度';
  } finally {
    loading.value = false;
  }
}
watch(
  () => appState.termId,
  () => void loadProgress(true),
  { immediate: true },
);
watch(
  termClasses,
  (classes) => {
    if (!classes.some((schoolClass) => schoolClass.id === classId.value))
      classId.value =
        classes.find((schoolClass) => !schoolClass.student_count)?.id || classes[0]?.id || '';
  },
  { immediate: true },
);
function openCatalog(kind: CatalogFormKind, initialRoomKind: 'lab' | 'classroom' = 'lab') {
  catalogKind.value = kind;
  roomKind.value = initialRoomKind;
  catalogDialog.value = true;
}
async function imported() {
  await loadCatalogs();
  await loadProgress();
}
function nextStep() {
  const steps = progress.value?.steps || [];
  const index = steps.findIndex((step) => step.key === activeStep.value);
  activeStep.value = steps[index + 1]?.key || 'timetable';
}
</script>
<template>
  <PageHeading title="首次使用向导" subtitle="按照教学准备顺序配置，完成一项就更新一项。"
    ><el-button :icon="RotateCw" :loading="loading" @click="loadProgress()"
      >刷新进度</el-button
    ></PageHeading
  >
  <section v-if="appState.user?.role !== 'admin'" class="panel">
    <p>基础配置由管理员完成，你可以直接进入今日课堂。</p>
    <el-button class="paste-button" @click="router.push('/')">进入今日课堂</el-button>
  </section>
  <template v-else>
    <el-alert
      v-if="failure"
      :title="failure"
      type="error"
      :closable="false"
      show-icon
      class="import-failure"
    />
    <div class="setup-progress-summary">
      <strong>{{ selectedTerm?.name || '先创建本学期' }}</strong
      ><span>已完成 {{ progress?.completed || 0 }} / {{ setupTotal }} 项</span
      ><el-progress
        :percentage="Math.round(((progress?.completed || 0) / setupTotal) * 100)"
        :show-text="false"
        :stroke-width="6"
      />
    </div>
    <div v-loading="loading" class="setup-columns">
      <nav class="panel setup-step-list" aria-label="教学准备步骤">
        <button
          v-for="(step, index) in progress?.steps"
          :key="step.key"
          class="setup-step"
          :class="{ selected: activeStep === step.key, complete: step.complete }"
          :aria-current="activeStep === step.key ? 'step' : undefined"
          @click="activeStep = step.key"
        >
          <span class="setup-step-number"
            ><Check v-if="step.complete" :size="17" /><template v-else>{{
              index + 1
            }}</template></span
          ><span
            ><strong>{{ step.title }}</strong
            ><small>{{ step.complete ? '已完成' : '待准备' }}</small></span
          >
        </button>
      </nav>
      <section class="panel setup-detail">
        <div class="panel-heading">
          <h2>{{ currentStep?.title || '教学准备' }}</h2>
          <span v-if="currentStep?.complete" class="status-tag good">已完成</span>
        </div>
        <p class="setup-explanation">{{ notes[activeStep] }}</p>
        <p class="setup-current-status">{{ currentStep?.detail }}</p>
        <div class="setup-actions" v-if="activeStep === 'term'">
          <el-button type="primary" @click="openCatalog('term')">新建学期</el-button
          ><el-button :disabled="!appState.termId" @click="router.push('/settings')"
            >检查每日节次</el-button
          >
        </div>
        <div v-else-if="activeStep === 'subjects'">
          <div class="setup-actions">
            <el-button type="primary" @click="openCatalog('course')">添加学科</el-button>
            <el-button @click="router.push('/subjects')">管理学科</el-button>
          </div>
          <div v-if="appState.catalogs.courses.length" class="setup-data-list">
            <div v-for="course in appState.catalogs.courses" :key="course.id">
              <span>{{ course.name }}</span
              ><small class="success-text">已启用</small>
            </div>
          </div>
        </div>
        <div class="setup-actions" v-else-if="activeStep === 'classes'">
          <el-button type="primary" :disabled="!appState.termId" @click="openCatalog('class')"
            >新建班级</el-button
          ><el-button :disabled="!appState.termId" @click="importClasses = true"
            >批量导入班级</el-button
          >
        </div>
        <div v-else-if="activeStep === 'teachers'">
          <div class="setup-actions">
            <el-button
              type="primary"
              :disabled="!termClasses.length || !appState.catalogs.courses.length"
              @click="teacherDialog = true"
              >添加教师</el-button
            >
            <el-button @click="router.push('/teachers')">管理和授权已有教师</el-button>
          </div>
          <p v-if="!termClasses.length || !appState.catalogs.courses.length" class="muted">
            先完成「增设学科」和「建立班级」，再为教师分配任教范围。
          </p>
        </div>
        <div v-else-if="activeStep === 'students'">
          <div class="inline-field">
            <label>导入到哪个班级</label
            ><el-select v-model="classId" aria-label="导入目标班级"
              ><el-option
                v-for="schoolClass in termClasses"
                :key="schoolClass.id"
                :value="schoolClass.id"
                :label="schoolClass.name"
            /></el-select>
          </div>
          <div class="setup-actions">
            <el-button type="primary" :disabled="!classId" @click="importStudents = true"
              >导入学生名单</el-button
            ><el-button @click="router.push('/students')">管理班级与学生</el-button>
          </div>
          <div class="setup-data-list">
            <div v-for="schoolClass in termClasses" :key="schoolClass.id">
              <span>{{ schoolClass.name }}</span
              ><small :class="{ 'success-text': schoolClass.student_count > 0 }">{{
                schoolClass.student_count ? schoolClass.student_count + ' 位学生' : '待导入名单'
              }}</small>
            </div>
          </div>
        </div>
        <div v-else-if="activeStep === 'resources'" class="setup-resource-list">
          <div>
            <span
              ><strong>机房</strong
              ><small>{{ labs.map((room) => room.name).join('、') || '尚未添加' }}</small></span
            ><el-button @click="openCatalog('room')">添加机房</el-button>
          </div>
          <div>
            <span
              ><strong>普通教室</strong
              ><small>{{
                classrooms.map((room) => room.name).join('、') || '尚未添加'
              }}</small></span
            ><el-button @click="openCatalog('room', 'classroom')">添加普通教室</el-button>
          </div>
        </div>
        <div class="setup-actions" v-else-if="activeStep === 'layout'">
          <el-button
            type="primary"
            :disabled="!labs.length"
            @click="router.push('/layout?templates=1')"
            >选择布局模板</el-button
          >
        </div>
        <div class="setup-actions" v-else-if="activeStep === 'seating'">
          <el-button
            type="primary"
            :disabled="!termClasses.length || !labs.length"
            @click="router.push('/seating')"
            >编排并发布座位</el-button
          >
        </div>
        <div class="setup-actions" v-else-if="activeStep === 'timetable'">
          <el-button
            type="primary"
            :disabled="!termClasses.length"
            @click="router.push('/timetable')"
            >导入学期课表</el-button
          ><el-button :disabled="!termClasses.length" @click="router.push('/')"
            >先临时开课</el-button
          >
        </div>
        <div class="setup-detail-footer">
          <span class="muted">进度根据已保存的数据计算，可以随时回来继续。</span
          ><el-button
            v-if="activeStep !== 'timetable'"
            :disabled="!currentStep?.complete"
            @click="nextStep"
            >下一步<ArrowRight :size="16" /></el-button
          ><el-button v-else type="primary" @click="router.push('/')"
            >进入今日课堂<ArrowRight :size="16"
          /></el-button>
        </div>
      </section>
    </div>
  </template>
  <CatalogFormDialog
    v-model="catalogDialog"
    :kind="catalogKind"
    :room-kind="roomKind"
    @saved="loadProgress()"
  />
  <TeacherAccountFormDialog
    v-if="appState.user?.role === 'admin'"
    v-model="teacherDialog"
    :classes="termClasses"
    require-assignment
    @saved="loadProgress()"
  />
  <ImportDialog
    v-model="importStudents"
    kind="students"
    :class-id="classId"
    @imported="imported"
  /><ImportDialog v-model="importClasses" kind="classes" @imported="imported" />
</template>
