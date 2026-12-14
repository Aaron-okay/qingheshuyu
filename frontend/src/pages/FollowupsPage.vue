<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { request, runAction } from '../api';
import { statusLabel, dateTime, dateString } from '../utils';
import type { Followup } from '../types';
import PageHeading from '../components/PageHeading.vue';
const tasks = ref<Followup[]>([]),
  filter = ref(''),
  selected = ref<Followup | null>(null),
  dialogOpen = ref(false),
  busy = ref(false),
  logs = ref<
    {
      action: string;
      note: string | null;
      occurred_at: string;
      actor_name: string;
    }[]
  >([]);
const form = reactive({ status: 'todo', content: '', note: '', dueAt: '' }),
  filtered = computed(() =>
    tasks.value.filter((task) => !filter.value || task.status === filter.value),
  );
const choices = computed(() =>
  !selected.value
    ? []
    : selected.value.status === 'pending_confirmation'
      ? ['todo', 'cancelled', 'exempted']
      : selected.value.status === 'todo'
        ? ['submitted', 'completed', 'cancelled', 'exempted']
        : selected.value.status === 'submitted'
          ? ['completed', 'todo', 'cancelled', 'exempted']
          : ['todo'],
);
async function load() {
  await runAction(async () => {
    tasks.value = await request<Followup[]>('/followups');
  });
}
onMounted(load);
async function open(task: Followup) {
  selected.value = task;
  Object.assign(form, {
    status: task.status === 'submitted' ? 'completed' : 'todo',
    content: task.content,
    note: '',
    dueAt: task.due_at || '',
  });
  dialogOpen.value = true;
  await runAction(async () => {
    logs.value = await request<typeof logs.value>(`/followups/${task.id}/logs`);
  });
}
async function save() {
  if (!selected.value) return;
  busy.value = true;
  await runAction(async () => {
    await request(`/followups/${selected.value!.id}/transition`, 'POST', {
      ...form,
      version: selected.value!.version,
      dueAt: form.dueAt ? new Date(form.dueAt).toISOString() : null,
    });
    dialogOpen.value = false;
    await load();
  }, '跟进任务已更新');
  busy.value = false;
}
</script>
<template>
  <PageHeading title="课后跟进" subtitle="答错生成待确认订正任务，确认、完成或豁免均保留记录。" />
  <div class="metric-grid three">
    <div
      class="metric"
      v-for="status in ['pending_confirmation', 'todo', 'submitted']"
      :key="status"
    >
      <span>{{ statusLabel(status) }}</span
      ><strong>{{ tasks.filter((task) => task.status === status).length }}</strong
      ><small>{{
        {
          pending_confirmation: '由老师确认后执行',
          todo: '跟进学习与课堂改善',
          submitted: '核实完成情况',
        }[status]
      }}</small>
    </div>
  </div>
  <section class="panel">
    <div class="panel-heading">
      <h2>跟进任务</h2>
      <el-select v-model="filter" clearable placeholder="全部状态"
        ><el-option
          v-for="status in [
            'pending_confirmation',
            'todo',
            'submitted',
            'completed',
            'cancelled',
            'exempted',
          ]"
          :key="status"
          :value="status"
          :label="statusLabel(status)"
      /></el-select>
    </div>
    <el-table :data="filtered" empty-text="暂无跟进任务"
      ><el-table-column label="学生" width="110" prop="name" /><el-table-column
        label="班级"
        width="150"
        prop="class_name"
      /><el-table-column label="任务内容" min-width="250" prop="content" /><el-table-column
        label="状态"
        width="130"
        ><template #default="scope"
          ><span class="status-tag" :class="scope.row.status">{{
            statusLabel(scope.row.status)
          }}</span></template
        ></el-table-column
      ><el-table-column label="截止日期" width="140"
        ><template #default="scope">{{
          scope.row.due_at ? dateString(new Date(scope.row.due_at)) : '未设置'
        }}</template></el-table-column
      ><el-table-column label="操作" width="100"
        ><template #default="scope"
          ><el-button link type="primary" @click="open(scope.row)">处理任务</el-button></template
        ></el-table-column
      ></el-table
    >
    <div class="table-footer">{{ filtered.length }} 项任务</div>
  </section>
  <el-dialog v-model="dialogOpen" title="跟进任务详情" width="700"
    ><template v-if="selected"
      ><h3>{{ selected.name }} · {{ selected.class_name }}</h3>
      <div class="notice">
        <strong>来源题目</strong>
        <p>{{ selected.prompt_snapshot || '无题目来源' }}</p>
        <template v-if="selected.behavior_description"
          ><strong>关联课堂事件</strong>
          <p>{{ selected.behavior_description }}</p></template
        >
      </div>
      <el-form label-position="top"
        ><el-form-item label="任务内容"
          ><el-input v-model="form.content" type="textarea" :rows="3" maxlength="2000"
        /></el-form-item>
        <div class="form-pair">
          <el-form-item label="处理结果"
            ><el-select v-model="form.status"
              ><el-option
                v-for="status in choices"
                :key="status"
                :value="status"
                :label="statusLabel(status)" /></el-select></el-form-item
          ><el-form-item label="截止时间"
            ><el-date-picker v-model="form.dueAt" type="datetime"
          /></el-form-item>
        </div>
        <el-form-item label="处理说明（取消 / 豁免必填）"
          ><el-input v-model="form.note" type="textarea" :rows="2" maxlength="2000" /></el-form-item
      ></el-form>
      <h2 class="dialog-section-title">处理历史</h2>
      <div v-for="(log, index) in logs" :key="index" class="history-row">
        <small>{{ dateTime(log.occurred_at) }} · {{ log.actor_name }}</small>
        <p>
          {{
            log.note ||
            {
              confirmed: '已确认任务',
              submitted: '已提交',
              reviewed: '复核完成',
              reopened: '重新开启',
              cancelled: '已取消',
              exempted: '已豁免',
            }[log.action] ||
            log.action
          }}
        </p>
      </div></template
    ><template #footer
      ><el-button @click="dialogOpen = false">返回</el-button
      ><el-button type="primary" :loading="busy" :disabled="!form.content.trim()" @click="save"
        >保存处理结果</el-button
      ></template
    ></el-dialog
  >
</template>
