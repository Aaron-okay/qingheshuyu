<script setup lang="ts">
import TeachingReport from '../components/TeachingReport.vue';
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { useRouter } from 'vue-router';
import { request, runAction } from '../api';
import { termClasses, selectedTerm } from '../store';
import { dateString, statusLabel, dateTime } from '../utils';
import type { Lesson, LessonDetail } from '../types';
import PageHeading from '../components/PageHeading.vue';
import ReviewDialog from '../components/ReviewDialog.vue';
import DrawNotesRecordsPanel from '../components/DrawNotesRecordsPanel.vue';
const router = useRouter(),
  recordsView = ref<'notes' | 'lessons'>('notes'),
  lessons = ref<Lesson[]>([]),
  loading = ref(false),
  classId = ref(''),
  result = ref(''),
  inspected = ref<LessonDetail | null>(null),
  detailOpen = ref(false),
  reviewOpen = ref(false),
  reviewLesson = ref<Lesson | null>(null),
  range = ref<[string, string]>([
    selectedTerm.value?.starts_on || dateString(),
    selectedTerm.value?.ends_on || dateString(),
  ]);
const filtered = computed(() =>
  lessons.value.filter(
    (lesson) =>
      termClasses.value.some((schoolClass) => schoolClass.id === lesson.class_id) &&
      (!classId.value || lesson.class_id === classId.value) &&
      (!result.value || lesson.review_result === result.value),
  ),
);
let loadRevision = 0;
async function load() {
  const revision = ++loadRevision;
  const [start, end] = range.value;
  loading.value = true;
  try {
    const rows = await request<Lesson[]>(`/lessons?${new URLSearchParams({ start, end })}`);
    if (revision === loadRevision) lessons.value = rows;
  } catch (error) {
    if (revision === loadRevision) {
      lessons.value = [];
      ElMessage.error(error instanceof Error ? error.message : '课堂记录加载失败');
    }
  } finally {
    if (revision === loadRevision) loading.value = false;
  }
}
watch(range, load, { immediate: true });
onBeforeUnmount(() => {
  loadRevision += 1;
});
async function inspect(lesson: Lesson) {
  await runAction(async () => {
    inspected.value = await request<LessonDetail>(`/lessons/${lesson.id}`);
    detailOpen.value = true;
  });
}
function amend(lesson: Lesson) {
  reviewLesson.value = lesson;
  reviewOpen.value = true;
}
</script>
<template>
  <PageHeading title="课堂记录" subtitle="把今天发生的事情记清楚，也让每次课堂提醒有迹可循。" />
  <nav class="records-view-tabs" aria-label="课堂记录分类">
    <button
      :class="{ active: recordsView === 'notes' }"
      :aria-pressed="recordsView === 'notes'"
      @click="recordsView = 'notes'"
    >
      今日标注
    </button>
    <button
      :class="{ active: recordsView === 'lessons' }"
      :aria-pressed="recordsView === 'lessons'"
      @click="recordsView = 'lessons'"
    >
      课堂记录
    </button>
  </nav>
  <DrawNotesRecordsPanel v-if="recordsView === 'notes'" />
  <template v-else>
    <div class="panel filter-bar">
      <el-select v-model="classId" clearable placeholder="全部班级" aria-label="课堂记录班级"
        ><el-option
          v-for="schoolClass in termClasses"
          :key="schoolClass.id"
          :value="schoolClass.id"
          :label="schoolClass.name" /></el-select
      ><el-select v-model="result" clearable placeholder="全部纪律结果" aria-label="课堂纪律结果"
        ><el-option
          v-for="value in ['good', 'reminded', 'failed']"
          :key="value"
          :value="value"
          :label="statusLabel(value)" /></el-select
      ><el-date-picker
        v-model="range"
        type="daterange"
        value-format="YYYY-MM-DD"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        :clearable="false"
        :show-confirm="false"
      />
    </div>
    <section class="panel">
      <el-table v-loading="loading" :data="filtered" empty-text="没有符合条件的课堂记录"
        ><el-table-column prop="lesson_date" label="日期" width="120" /><el-table-column
          prop="class_name"
          label="班级"
          min-width="150"
        /><el-table-column prop="course_name" label="课程" min-width="120" /><el-table-column
          prop="room_name"
          label="实际地点"
          min-width="120"
        /><el-table-column label="状态" width="100"
          ><template #default="scope"
            ><span class="status-tag" :class="scope.row.status">{{
              statusLabel(scope.row.status)
            }}</span></template
          ></el-table-column
        ><el-table-column label="纪律" width="130"
          ><template #default="scope"
            ><span
              v-if="scope.row.review_result"
              class="status-tag"
              :class="scope.row.review_result"
              >{{ statusLabel(scope.row.review_result) }}</span
            ><span v-else class="muted">尚未确认</span></template
          ></el-table-column
        ><el-table-column label="操作" width="248"
          ><template #default="scope"
            ><el-button link type="primary" @click="inspect(scope.row)">详情</el-button
            ><TeachingReport
              v-if="scope.row.status === 'completed'"
              kind="lesson"
              :source-id="scope.row.id"
              compact
            />
            <el-button v-if="scope.row.status === 'completed'" link @click="amend(scope.row)"
              >修订评价</el-button
            ><el-button
              v-else-if="scope.row.status === 'in_progress'"
              link
              @click="router.push(`/classroom/${scope.row.id}`)"
              >继续课堂</el-button
            ></template
          ></el-table-column
        ></el-table
      >
      <div class="table-footer">{{ filtered.length }} 节课程</div>
    </section>
    <div class="notice warning">
      纪律未通过时，下一节同班同课程改在普通教室。评价修订后，未执行的地点调整会同步重新计算。
    </div>
    <el-drawer append-to-body v-model="detailOpen" title="课堂详情" size="min(980px,95vw)"
      ><template v-if="inspected"
        ><h3>{{ inspected.lesson.class_name }} · {{ inspected.lesson.lesson_date }}</h3>
        <h2 class="dialog-section-title">纪律评价历史</h2>
        <el-table :data="inspected.reviews" empty-text="尚未确认课堂纪律">
          <el-table-column prop="revision" label="版本" width="70" />
          <el-table-column label="结果" width="140"
            ><template #default="scope"
              >{{ statusLabel(scope.row.result)
              }}{{ scope.row.superseded_at ? '（历史）' : '（当前）' }}</template
            ></el-table-column
          >
          <el-table-column prop="reason" label="说明" min-width="200" />
          <el-table-column prop="confirmed_by" label="确认人" width="110" />
          <el-table-column label="时间" width="180"
            ><template #default="scope">{{
              dateTime(scope.row.confirmed_at)
            }}</template></el-table-column
          >
        </el-table>
        <h2 class="dialog-section-title">回答记录</h2>
        <el-table :data="inspected.answers"
          ><el-table-column prop="name" label="学生" width="100" /><el-table-column
            prop="prompt_snapshot"
            label="题目"
            min-width="180"
          /><el-table-column
            prop="response_snapshot"
            label="回答"
            min-width="160"
          /><el-table-column label="结果" width="120"
            ><template #default="scope">{{
              statusLabel(scope.row.result)
            }}</template></el-table-column
          ></el-table
        >
        <h2 class="dialog-section-title">课堂事件</h2>
        <el-table :data="inspected.behaviors"
          ><el-table-column prop="name" label="学生 / 全班" width="120" /><el-table-column
            label="类型"
            width="140"
            ><template #default="scope">{{
              statusLabel(scope.row.type)
            }}</template></el-table-column
          ><el-table-column prop="description" label="描述" /></el-table></template></el-drawer
    ><ReviewDialog
      v-if="reviewLesson"
      v-model="reviewOpen"
      :lesson-id="reviewLesson.id"
      :class-name="reviewLesson.class_name"
      @saved="load"
    />
  </template>
</template>
<style scoped>
.records-view-tabs {
  display: flex;
  gap: 24px;
  margin: -4px 0 20px;
  border-bottom: 1px solid var(--border);
}
.records-view-tabs button {
  padding: 11px 4px 14px;
  border: 0;
  border-bottom: 3px solid transparent;
  background: transparent;
  color: var(--muted);
  font-size: 16px;
  font-weight: 700;
  cursor: pointer;
}
.records-view-tabs button.active {
  color: var(--ink);
  border-bottom-color: var(--accent);
}
</style>
