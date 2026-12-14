<script setup lang="ts">
import { ref, watch } from 'vue';
import { request, runAction } from '../api';
import { termClasses } from '../store';

const open = defineModel<boolean>({ required: true });
const emit = defineEmits<{ saved: [] }>();
const classId = ref('');
const teacherId = ref('');
const data = ref<{ count: number; teachers: { id: string; display_name: string }[] }>();
const loading = ref(false);
const busy = ref(false);
watch(open, (visible) => {
  if (visible) classId.value = '';
});
watch(classId, async (selected, _, cleanup) => {
  let current = true;
  cleanup(() => {
    current = false;
  });
  data.value = undefined;
  teacherId.value = '';
  loading.value = !!selected;
  if (!selected) return;
  try {
    await runAction(async () => {
      const options = await request<NonNullable<typeof data.value>>(
        `/timetable/handover/${selected}`,
      );
      if (current) data.value = options;
    });
  } finally {
    if (current) loading.value = false;
  }
});
async function save() {
  if (!data.value?.count || !teacherId.value || busy.value) return;
  busy.value = true;
  try {
    if (
      await runAction(
        () =>
          request(`/timetable/handover/${classId.value}`, 'POST', {
            teacherId: teacherId.value,
            expectedCount: data.value?.count,
          }),
        '旧课次已移交给所选教师',
      )
    ) {
      open.value = false;
      emit('saved');
    }
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <el-dialog
    v-model="open"
    title="移交旧课表"
    width="520"
    :close-on-click-modal="false"
    :close-on-press-escape="!busy"
    :show-close="!busy"
  >
    <p class="muted">把管理员名下尚未开始的课次交给实际授课教师。时间、地点和历史课次不改动。</p>
    <el-form label-position="top" :disabled="busy" @submit.prevent="save">
      <el-form-item label="班级"
        ><el-select v-model="classId" filterable aria-label="移交班级">
          <el-option
            v-for="item in termClasses"
            :key="item.id"
            :label="item.name"
            :value="item.id"
          /> </el-select
      ></el-form-item>
      <p v-if="loading" class="muted">正在检查旧课表…</p>
      <template v-else-if="data">
        <p role="status">
          <strong>可移交 {{ data.count }} 节课</strong>
        </p>
        <el-form-item v-if="data.count > 0" label="接收教师">
          <el-select
            v-model="teacherId"
            :disabled="!data.teachers.length"
            aria-label="接收教师"
            placeholder="从本班已分配教师选择"
          >
            <el-option
              v-for="teacher in data.teachers"
              :key="teacher.id"
              :value="teacher.id"
              :label="teacher.display_name"
            />
          </el-select>
        </el-form-item>
        <p v-if="data.count && !data.teachers.length" class="muted">
          本班还未分配教师，请先前往 <router-link to="/teachers">教师管理</router-link>。
        </p>
      </template>
      <div class="handover-actions">
        <el-button :disabled="busy" @click="open = false">取消</el-button>
        <el-button
          type="primary"
          native-type="submit"
          :disabled="loading || !teacherId || !data?.count"
          :loading="busy"
          >确认移交</el-button
        >
      </div>
    </el-form>
  </el-dialog>
</template>

<style scoped>
.handover-actions {
  display: flex;
  justify-content: flex-end;
}
</style>
