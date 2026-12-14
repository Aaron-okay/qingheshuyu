<script setup lang="ts">
import { reactive, ref, watch } from 'vue';
import { request, runAction } from '../api';
import { appState } from '../store';
import type { Account, SchoolClass } from '../types';

const props = defineProps<{
  editingAccount?: Account;
  classes?: SchoolClass[];
  requireAssignment?: boolean;
}>();
const open = defineModel<boolean>({ required: true });
const emit = defineEmits<{ saved: [] }>();
const busy = ref(false);
const form = reactive({
  username: '',
  displayName: '',
  password: '',
  status: 'active',
  canManageSupport: false,
  classIds: [] as string[],
  courseIds: [] as string[],
});
watch(
  open,
  (visible) => {
    if (!visible) return;
    const teacher = props.editingAccount;
    Object.assign(form, {
      username: teacher?.username ?? '',
      displayName: teacher?.display_name ?? '',
      password: '',
      status: teacher?.status ?? 'active',
      canManageSupport: teacher?.can_manage_support === 1,
      classIds: [...(teacher?.classIds ?? [])],
      courseIds: [...(teacher?.courseIds ?? [])],
    });
  },
  { immediate: true },
);

async function save() {
  if (
    busy.value ||
    !form.username.trim() ||
    !form.displayName.trim() ||
    (!props.editingAccount && form.password.trim().length < 10) ||
    (props.requireAssignment && (!form.classIds.length || !form.courseIds.length))
  )
    return;
  const teacher = props.editingAccount;
  busy.value = true;
  try {
    const saved = await runAction(
      () =>
        request(teacher ? `/accounts/${teacher.id}` : '/accounts', teacher ? 'PUT' : 'POST', form),
      teacher ? '教师资料已保存' : '教师账号已开通',
    );
    if (saved) {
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
    :title="editingAccount ? '编辑教师' : '添加教师'"
    width="530"
    :close-on-click-modal="false"
    :close-on-press-escape="!busy"
    :show-close="!busy"
    @closed="form.password = ''"
  >
    <el-form label-position="top" :disabled="busy" @submit.prevent="save">
      <el-form-item label="登录账号"
        ><el-input
          v-model="form.username"
          :disabled="!!editingAccount"
          maxlength="80"
          aria-label="登录账号"
      /></el-form-item>
      <el-form-item label="姓名"
        ><el-input v-model="form.displayName" maxlength="80" aria-label="姓名"
      /></el-form-item>
      <el-form-item v-if="!editingAccount" label="初始密码">
        <el-input
          v-model="form.password"
          type="password"
          aria-label="初始密码"
          show-password
          autocomplete="new-password"
          placeholder="至少 10 个字符；首次登录必须修改"
        />
      </el-form-item>
      <el-form-item label="负责班级">
        <el-select
          v-model="form.classIds"
          multiple
          filterable
          placeholder="选择负责班级"
          aria-label="负责班级"
        >
          <el-option
            v-for="schoolClass in classes ?? appState.catalogs.classes"
            :key="schoolClass.id"
            :value="schoolClass.id"
            :label="schoolClass.name"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="任教学科">
        <el-select
          v-model="form.courseIds"
          multiple
          filterable
          placeholder="选择一个或多个学科"
          aria-label="任教学科"
          no-data-text="请先到「学科管理」添加学科"
        >
          <el-option
            v-for="course in appState.catalogs.courses"
            :key="course.id"
            :value="course.id"
            :label="course.name"
          />
        </el-select>
        <small class="muted"
          >可多选。授权后，教师可将题目归入这些学科，并使用对应的共享题库。</small
        >
      </el-form-item>
      <el-form-item label="管理负责班级的关怀档案"
        ><el-switch v-model="form.canManageSupport"
      /></el-form-item>
      <el-form-item v-if="editingAccount" label="账号状态">
        <el-radio-group v-model="form.status"
          ><el-radio value="active">启用</el-radio
          ><el-radio value="disabled">停用</el-radio></el-radio-group
        >
      </el-form-item>
      <div class="teacher-account-actions">
        <el-button :disabled="busy" @click="open = false">取消</el-button>
        <el-button
          type="primary"
          native-type="submit"
          :loading="busy"
          :disabled="
            !form.username.trim() ||
            !form.displayName.trim() ||
            (!editingAccount && form.password.trim().length < 10) ||
            (requireAssignment && (!form.classIds.length || !form.courseIds.length))
          "
          >保存</el-button
        >
      </div>
    </el-form>
  </el-dialog>
</template>

<style scoped>
.teacher-account-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
.teacher-account-actions .el-button + .el-button {
  margin-left: 0;
}
</style>
