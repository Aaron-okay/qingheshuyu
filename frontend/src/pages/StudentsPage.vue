<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { Plus, Search, Upload, Download } from 'lucide-vue-next';
import { ElMessageBox } from 'element-plus';
import { appState, termClasses, loadCatalogs } from '../store';
import { request, runAction, saveDownload } from '../api';
import type { Student } from '../types';
import PageHeading from '../components/PageHeading.vue';
import EmptyState from '../components/EmptyState.vue';
import ImportDialog from '../components/ImportDialog.vue';
import CatalogFormDialog from '../components/CatalogFormDialog.vue';
const classId = ref(''),
  students = ref<Student[]>([]),
  search = ref(''),
  importStudents = ref(false),
  importClasses = ref(false),
  classDialog = ref(false),
  studentDialog = ref(false),
  loading = ref(false),
  saving = ref(false),
  editedStudent = ref<Student | null>(null);
const studentForm = reactive({ studentNo: '', name: '', classNumber: '' });
const transferOpen = ref(false);
const transferBusy = ref(false);
const transferStudent = ref<Student>();
const targetClass = ref('');
const targetNumber = ref('');
const currentClass = computed(() =>
  termClasses.value.find((schoolClass) => schoolClass.id === classId.value),
);
const filtered = computed(() =>
  students.value.filter(
    (student) => student.name.includes(search.value) || student.student_no.includes(search.value),
  ),
);
watch(
  termClasses,
  (classes) => {
    if (!classes.some((schoolClass) => schoolClass.id === classId.value))
      classId.value = classes[0]?.id || '';
  },
  { immediate: true },
);
async function load() {
  if (!classId.value) {
    students.value = [];
    return;
  }
  loading.value = true;
  await runAction(async () => {
    students.value = await request<Student[]>(`/classes/${classId.value}/students`);
  });
  loading.value = false;
}
watch(classId, load, { immediate: true });
function addStudent(student?: Student) {
  editedStudent.value = student || null;
  Object.assign(studentForm, {
    studentNo: student?.student_no || '',
    name: student?.name || '',
    classNumber: student?.class_number || '',
  });
  studentDialog.value = true;
}
function classSaved(id: string) {
  classId.value = id;
}
async function saveStudent() {
  saving.value = true;
  await runAction(async () => {
    await request(
      `/classes/${classId.value}/students${editedStudent.value ? '/' + editedStudent.value.id : ''}`,
      editedStudent.value ? 'PUT' : 'POST',
      studentForm,
    );
    studentDialog.value = false;
    await load();
    await loadCatalogs();
  }, '学生已保存');
  saving.value = false;
}
async function remove(student: Student) {
  try {
    await ElMessageBox.confirm(`将 ${student.name} 移出本班？历史课堂记录会保留。`, '移出班级', {
      type: 'warning',
    });
  } catch {
    return;
  }
  await runAction(async () => {
    await request(`/classes/${classId.value}/students/${student.id}`, 'DELETE');
    await load();
    await loadCatalogs();
  }, '已移出班级');
}
async function imported() {
  await load();
  await loadCatalogs();
}
function startTransfer(student: Student) {
  transferStudent.value = student;
  targetClass.value = '';
  targetNumber.value = '';
  transferOpen.value = true;
}
async function saveTransfer() {
  const student = transferStudent.value;
  if (!student || !targetClass.value || transferBusy.value) return;
  transferBusy.value = true;
  try {
    if (
      await runAction(
        () =>
          request(`/classes/${classId.value}/students/${student.id}/transfer`, 'POST', {
            targetClassId: targetClass.value,
            classNumber: targetNumber.value,
          }),
        '已完成转班，答题编号不变',
      )
    ) {
      transferOpen.value = false;
      await imported();
    }
  } finally {
    transferBusy.value = false;
  }
}
function exportNumbers() {
  const escapeCell = (value: string) => {
    const safeValue = /^[=+@\-\t\r]/.test(value) ? "'" + value : value;
    return '"' + safeValue.replace(/"/g, '""') + '"';
  };
  const rows = [
    ['班内序号', '姓名', '答题编号 / 学号'],
    ...students.value.map((student) => [
      student.class_number || '',
      student.name,
      student.student_no,
    ]),
  ];
  saveDownload(
    new Blob(['\uFEFF' + rows.map((row) => row.map(escapeCell).join(',')).join('\r\n')], {
      type: 'text/csv;charset=utf-8',
    }),
    `${currentClass.value?.name || '班级'}-答题编号.csv`,
  );
}
</script>
<template>
  <PageHeading title="班级与学生" subtitle="按学期管理班级，支持 Excel、CSV 与直接粘贴名单。"
    ><el-button :icon="Download" :disabled="!students.length || loading" @click="exportNumbers"
      >导出答题编号</el-button
    ><el-button
      v-if="appState.user?.role === 'admin'"
      :disabled="!appState.termId"
      @click="importClasses = true"
      >导入班级</el-button
    ><el-button
      v-if="appState.user?.role === 'admin'"
      :icon="Plus"
      type="primary"
      :disabled="!appState.termId"
      @click="classDialog = true"
      >新建班级</el-button
    ></PageHeading
  >
  <div class="student-columns">
    <aside class="panel class-rail">
      <div class="panel-heading">
        <h2>本学期班级</h2>
        <span class="small-tag">{{ termClasses.length }}</span>
      </div>
      <button
        v-for="schoolClass in termClasses"
        :key="schoolClass.id"
        class="class-choice"
        :class="{ selected: classId === schoolClass.id }"
        @click="classId = schoolClass.id"
      >
        <strong>{{ schoolClass.name }}</strong
        ><small>{{ schoolClass.student_count }} 位学生</small>
      </button>
      <p v-if="!termClasses.length" class="muted">暂无班级，请先创建学期与班级。</p>
    </aside>
    <section class="panel">
      <div class="panel-heading">
        <div>
          <h2>{{ currentClass?.name || '选择班级' }}</h2>
          <p class="muted">{{ students.length }} 位学生 · 同名学生用答题编号区分</p>
        </div>
        <div class="toolbar">
          <el-button :disabled="!classId" :icon="Upload" @click="importStudents = true"
            >批量导入</el-button
          ><el-button :disabled="!classId" type="primary" :icon="Plus" @click="addStudent()"
            >添加学生</el-button
          >
        </div>
      </div>
      <el-input
        v-model="search"
        :prefix-icon="Search"
        placeholder="搜索姓名、答题编号或学号"
        class="search-input"
        clearable
      /><el-table
        v-loading="loading"
        :data="filtered"
        height="clamp(380px,56vh,800px)"
        empty-text="暂无学生，请导入名单"
        stripe
        ><el-table-column label="班内序号" prop="class_number" width="100" /><el-table-column
          label="姓名"
          fixed="left"
          prop="name"
          min-width="140"
        /><el-table-column
          label="答题编号 / 学号"
          prop="student_no"
          min-width="200"
        /><el-table-column
          label="操作"
          fixed="right"
          :width="appState.user?.role === 'admin' ? 192 : 130"
          ><template #default="scope"
            ><el-button link type="primary" @click="addStudent(scope.row)">编辑</el-button
            ><el-button
              v-if="appState.user?.role === 'admin' && termClasses.length > 1"
              link
              type="primary"
              @click="startTransfer(scope.row)"
              >转班</el-button
            ><el-button link type="danger" @click="remove(scope.row)">移出</el-button></template
          ></el-table-column
        ></el-table
      >
      <div class="table-footer">
        显示 {{ filtered.length }} / {{ students.length }} 位学生 ·
        未填写学号时自动生成六位答题编号，转班后仍保留
      </div>
    </section>
  </div>
  <ImportDialog
    v-model="importStudents"
    kind="students"
    :class-id="classId"
    @imported="imported"
  /><ImportDialog v-model="importClasses" kind="classes" @imported="imported" /><CatalogFormDialog
    v-model="classDialog"
    kind="class"
    @saved="classSaved"
  />
  <el-drawer
    append-to-body
    v-model="studentDialog"
    :title="editedStudent ? '编辑学生' : '添加学生'"
    size="min(480px,95vw)"
    ><el-form label-position="top"
      ><el-form-item label="姓名"
        ><el-input v-model="studentForm.name" maxlength="80" /></el-form-item
      ><el-form-item label="答题编号 / 学号（可空，自动生成六位数字）"
        ><el-input
          v-model="studentForm.studentNo"
          :disabled="!!editedStudent"
          maxlength="64" /></el-form-item
      ><el-form-item label="班内序号"
        ><el-input v-model="studentForm.classNumber" maxlength="20" /></el-form-item></el-form
    ><template #footer
      ><el-button @click="studentDialog = false">取消</el-button
      ><el-button type="primary" :loading="saving" @click="saveStudent"
        >保存学生</el-button
      ></template
    ></el-drawer
  >
  <el-drawer
    append-to-body
    v-model="transferOpen"
    title="办理学生转班"
    size="min(490px,95vw)"
    :close-on-click-modal="false"
  >
    <p>
      <strong>{{ transferStudent?.name }}</strong> · {{ currentClass?.name }}
    </p>
    <p class="muted">原班级的历史课程记录、学生答题编号和口令保持不变。</p>
    <el-form label-position="top" :disabled="transferBusy" @submit.prevent="saveTransfer">
      <el-form-item label="转入班级"
        ><el-select v-model="targetClass" filterable aria-label="转入班级">
          <el-option
            v-for="item in termClasses.filter((item) => item.id !== classId)"
            :key="item.id"
            :label="item.name"
            :value="item.id"
          /> </el-select
      ></el-form-item>
      <el-form-item label="新班内序号（可空）"
        ><el-input v-model="targetNumber" maxlength="20"
      /></el-form-item>
      <el-button :disabled="transferBusy" @click="transferOpen = false">取消</el-button>
      <el-button
        native-type="submit"
        type="primary"
        :loading="transferBusy"
        :disabled="!targetClass"
        >确认转班</el-button
      >
    </el-form>
  </el-drawer>
</template>
