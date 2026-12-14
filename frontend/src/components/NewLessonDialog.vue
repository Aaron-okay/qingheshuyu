<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { appState, termClasses } from '../store';
import { request, runAction } from '../api';
defineProps<{ modelValue: boolean }>();
const emit = defineEmits<{
  'update:modelValue': [value: boolean];
  created: [];
}>();
const router = useRouter(),
  busy = ref(false),
  form = reactive({ classId: '', courseId: '', roomId: '' });
const ready = computed(() => !!form.classId && !!form.courseId && !!form.roomId);
watch(
  termClasses,
  (classes) => {
    if (!classes.some((schoolClass) => schoolClass.id === form.classId))
      form.classId = classes[0]?.id || '';
  },
  { immediate: true },
);
async function create() {
  busy.value = true;
  await runAction(async () => {
    const lesson = await request<{ id: string }>('/lessons', 'POST', form);
    emit('created');
    emit('update:modelValue', false);
    await router.push(`/classroom/${lesson.id}`);
  });
  busy.value = false;
}
</script>
<template>
  <el-dialog
    :model-value="modelValue"
    title="临时开课"
    width="520"
    @update:model-value="emit('update:modelValue', $event)"
    ><el-form label-position="top"
      ><el-form-item label="班级"
        ><el-select v-model="form.classId"
          ><el-option
            v-for="schoolClass in termClasses"
            :key="schoolClass.id"
            :value="schoolClass.id"
            :label="schoolClass.name" /></el-select></el-form-item
      ><el-form-item label="课程"
        ><el-select v-model="form.courseId"
          ><el-option
            v-for="course in appState.catalogs.courses"
            :key="course.id"
            :value="course.id"
            :label="course.name" /></el-select></el-form-item
      ><el-form-item label="上课地点"
        ><el-select v-model="form.roomId"
          ><el-option
            v-for="room in appState.catalogs.rooms"
            :key="room.id"
            :value="room.id"
            :label="room.name" /></el-select></el-form-item
    ></el-form>
    <p class="muted">先建立课次，再进入课堂。若有待执行的纪律地点调整，开始课堂时会自动检查。</p>
    <template #footer
      ><el-button @click="emit('update:modelValue', false)">取消</el-button
      ><el-button type="primary" :disabled="!ready" :loading="busy" @click="create"
        >建立课次</el-button
      ></template
    ></el-dialog
  >
</template>
