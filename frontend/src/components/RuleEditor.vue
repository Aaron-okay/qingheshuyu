<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { appState, termPeriods } from '../store';
import type { Lesson } from '../types';
import type { Grant } from '../planning';
import { request } from '../api';
const props = defineProps<{
  lesson: Lesson;
  rows: Lesson[];
  start: number;
  first: string;
  teachers?: Grant[];
}>();
const emit = defineEmits(['close', 'saved']);
const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日'];
const day = (date: string) => (new Date(date).getUTCDay() + 6) % 7;
const week = (date: string) =>
  1 + Math.floor((Date.parse(date) - Date.parse(props.first)) / 604800000);
const form = reactive({
  fromWeek: props.start,
  pattern: 'all',
  weekday: day(props.lesson.lesson_date) + 1,
  periodId: props.lesson.period_id,
  roomId: props.lesson.room_id,
  teacherId: null as string | null,
  reason: '学期课表调整',
});
type Preview = {
  confirmation: string;
  targets: { week: number; lessonId: string; oldDate: string; date: string }[];
};
const preview = ref<Preview>(),
  busy = ref(false),
  error = ref('');
const grants = computed(() => props.teachers?.filter((t) => t.class_id === props.lesson.class_id));
const period = computed(() => termPeriods.value.find((p) => p.id === form.periodId)?.label);
const room = computed(() => appState.catalogs.rooms.find((r) => r.id === form.roomId)?.name);
function before(id: string) {
  const row = props.rows.find((l) => l.id === String(id));
  return row ? [row.period_label, row.room_name, row.teacher_name].join(' · ') : '课表已更新';
}
watch(
  form,
  () => {
    preview.value = undefined;
    error.value = '';
  },
  { flush: 'sync' },
);
async function submit() {
  if (busy.value) return;
  const checking = !preview.value;
  busy.value = true;
  try {
    const result = await request<Preview>(
      '/timetable/rules/' + props.lesson.origin_entry_id + '?preview=' + checking,
      'POST',
      { ...form, confirmation: preview.value?.confirmation },
    );
    if (checking) preview.value = result;
    else {
      ElMessage.success('已更新 ' + result.targets.length + ' 个课次');
      emit('saved');
    }
  } catch (e) {
    preview.value = undefined;
    error.value = e instanceof Error ? e.message : '无法更新，请重试';
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <el-dialog
    :model-value="true"
    title="调整后续课程"
    width="min(720px,94vw)"
    top="6vh"
    append-to-body
    :show-close="!busy"
    :close-on-click-modal="false"
    :close-on-press-escape="!busy"
    @close="emit('close')"
  >
    <div class="rule-panel">
      <h3>{{ lesson.class_name }} · {{ lesson.course_name }}</h3>
      <p>
        当前选中：{{ lesson.lesson_date }} {{ weekdays[day(lesson.lesson_date)] }}
        {{ lesson.period_label }} · {{ lesson.room_name }} · {{ lesson.teacher_name }}
      </p>
      <el-form label-position="top" :disabled="busy" class="rule-grid">
        <el-form-item label="生效周"
          ><el-select v-model="form.fromWeek"
            ><el-option
              v-for="l in rows"
              :key="l.id"
              :value="week(l.lesson_date)"
              :label="'第 ' + week(l.lesson_date) + ' 周 · ' + l.lesson_date" /></el-select
        ></el-form-item>
        <el-form-item label="调整范围"
          ><el-radio-group v-model="form.pattern"
            ><el-radio-button value="all">全部后续</el-radio-button
            ><el-radio-button value="odd">仅单周</el-radio-button
            ><el-radio-button value="even">仅双周</el-radio-button></el-radio-group
          ></el-form-item
        >
        <el-form-item label="星期"
          ><el-select v-model="form.weekday"
            ><el-option
              v-for="(name, i) in weekdays"
              :key="i"
              :value="i + 1"
              :label="name" /></el-select
        ></el-form-item>
        <el-form-item label="节次"
          ><el-select v-model="form.periodId"
            ><el-option
              v-for="p in termPeriods"
              :key="p.id"
              :value="p.id"
              :label="
                p.label + ' · ' + p.starts_at.slice(0, 5) + '–' + p.ends_at.slice(0, 5)
              " /></el-select
        ></el-form-item>
        <el-form-item label="上课地点"
          ><el-select v-model="form.roomId"
            ><el-option
              v-for="r in appState.catalogs.rooms"
              :key="r.id"
              :value="r.id"
              :label="r.name" /></el-select
        ></el-form-item>
        <el-form-item v-if="teachers" label="授课教师"
          ><el-select
            v-model="form.teacherId"
            clearable
            :value-on-clear="null"
            placeholder="各课次保留原教师"
            ><el-option
              v-for="t in grants"
              :key="t.id"
              :value="t.id"
              :label="t.display_name + ' · ' + t.username" /></el-select
        ></el-form-item>
        <el-form-item label="调整原因" style="grid-column: 1/-1"
          ><el-input v-model="form.reason" maxlength="230"
        /></el-form-item>
      </el-form>
      <p>
        仅更新本学期同一规则下已排的未来课次。保留历史、已单独调课、已取消及未选周次，不新增课次。
      </p>
      <el-alert v-if="error" type="error" :closable="false" :title="error" />
      <template v-if="preview">
        <h3>
          将变更 {{ preview.targets.length }} 节 · {{ weekdays[form.weekday - 1] }} {{ period }} ·
          {{ room }} ·
          {{ grants?.find((t) => t.id === form.teacherId)?.display_name || '教师不变' }}
        </h3>
        <div class="changes">
          <div v-for="t in preview.targets" :key="t.lessonId">
            第 {{ t.week }} 周　{{ t.oldDate }} {{ before(t.lessonId) }} → {{ t.date }}
          </div>
        </div>
      </template>
    </div>
    <template #footer
      ><el-button :disabled="busy" @click="emit('close')">取消</el-button
      ><el-button
        type="primary"
        :loading="busy"
        :disabled="!form.reason.trim() || !form.periodId || !form.roomId"
        @click="submit"
        >{{ preview ? '确认调整 ' + preview.targets.length + ' 节' : '预览并检查冲突' }}</el-button
      ></template
    >
  </el-dialog>
</template>
<style scoped>
.rule-panel {
  max-height: 65vh;
  overflow: auto;
  padding: 0 6px;
}
.rule-panel h3 {
  margin: 6px 0;
  color: var(--el-text-color-primary);
}
.rule-panel p {
  line-height: 1.6;
  margin: 6px 0 15px;
}
.rule-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(265px, 100%), 1fr));
  gap: 0 16px;
}
.changes div {
  padding: 9px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
</style>
