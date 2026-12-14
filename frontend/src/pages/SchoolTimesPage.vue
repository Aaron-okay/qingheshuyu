<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessageBox } from 'element-plus';
import { CalendarClock, Plus } from 'lucide-vue-next';
import { request, runAction } from '../api';
import { appState, loadCatalogs, selectedTerm, termPeriods } from '../store';
import { dateString } from '../utils';
import PageHeading from '../components/PageHeading.vue';

type PeriodRow = { periodNo: number; label: string; startsAt: string; endsAt: string };
const administrator = computed(() => appState.user?.role === 'admin');
const rows = ref<PeriodRow[]>([]);
const daysOff = ref<Record<string, string>>({});
const date = ref('');
const reason = ref('');
const busy = ref(false);
const dateBusy = ref(false);
const canEdit = computed(() => administrator.value && selectedTerm.value?.status === 'active');
function resetPeriods() {
  rows.value = termPeriods.value.map((row) => ({
    periodNo: row.period_no,
    label: row.label,
    startsAt: row.starts_at.slice(0, 5),
    endsAt: row.ends_at.slice(0, 5),
  }));
}
watch(termPeriods, resetPeriods, { immediate: true });
watch(
  () => appState.termId,
  async (termId) => {
    date.value = '';
    reason.value = '';
    daysOff.value = {};
    if (!administrator.value || !termId) return;
    await runAction(async () => {
      const response = await request<Record<string, string>>(`/terms/${termId}/days-off`);
      if (appState.termId === termId) daysOff.value = response;
    });
  },
  { immediate: true },
);
function addPeriod() {
  const next = Array.from({ length: 16 }, (_, index) => index + 1).find(
    (value) => !rows.value.some((row) => row.periodNo === value),
  );
  if (next) rows.value.push({ periodNo: next, label: `第 ${next} 节`, startsAt: '', endsAt: '' });
}
function removeDraft(periodNo: number) {
  rows.value = rows.value.filter((row) => row.periodNo !== periodNo);
}
const ready = computed(
  () =>
    canEdit.value &&
    rows.value.length &&
    rows.value.every((row) => row.label.trim() && row.startsAt && row.endsAt),
);
async function savePeriods() {
  if (!ready.value || busy.value) return;
  busy.value = true;
  try {
    await runAction(async () => {
      await request(`/terms/${appState.termId}/periods`, 'PUT', rows.value);
      await loadCatalogs();
    }, '作息已更新；已排课次未自动移动');
  } finally {
    busy.value = false;
  }
}
async function changeDayOff(value: string, isClosed: boolean) {
  if (dateBusy.value || !value || (isClosed && !reason.value.trim())) return;
  const termId = appState.termId;
  dateBusy.value = true;
  try {
    try {
      await ElMessageBox.confirm(
        isClosed
          ? `${value} 将统一停课，当天时间未到的课次会取消，历史不变。`
          : `恢复 ${value} 可排课。已取消的课次不会自动恢复，需由教师重新安排。`,
        isClosed ? '确认设置停课日' : '确认恢复排课',
        {
          type: 'warning',
          confirmButtonText: isClosed ? '确认停课' : '恢复排课',
          cancelButtonText: '取消',
        },
      );
    } catch {
      return;
    }
    await runAction(
      async () => {
        const result = await request<{ dates: Record<string, string>; cancelled: number }>(
          `/terms/${termId}/days-off/${value}`,
          'PUT',
          {
            dayOff: isClosed,
            ...(isClosed ? { reason: reason.value.trim() } : {}),
          },
        );
        if (termId === appState.termId) {
          daysOff.value = result.dates;
          date.value = '';
          reason.value = '';
        }
      },
      isClosed ? '全校停课日已保存' : '该日期已恢复排课',
    );
  } finally {
    dateBusy.value = false;
  }
}
</script>

<template>
  <PageHeading
    title="作息设置"
    subtitle="管理员统一维护全校节次和停课日。教师按这里的时间安排自己的课表。"
  />
  <template v-if="administrator">
    <section class="panel school-times-card">
      <div class="panel-heading">
        <div>
          <h2><CalendarClock :size="19" /> 学期作息</h2>
          <p class="muted">{{ selectedTerm?.name || '请先创建学期' }}</p>
        </div>
        <el-button :icon="Plus" :disabled="!canEdit || rows.length >= 16 || busy" @click="addPeriod"
          >添加节次</el-button
        >
      </div>
      <p class="notice">
        修改作息不会自动移动已排课次。需要改用新时间时，请通知教师重新导入未来的课次。
      </p>
      <el-form :disabled="!canEdit || busy" @submit.prevent="savePeriods">
        <el-table :data="rows" row-key="periodNo" empty-text="当前学期没有节次，先点击「添加节次」">
          <el-table-column prop="periodNo" label="序号" width="80" />
          <el-table-column label="节次名称" min-width="205"
            ><template #default="{ row }"
              ><el-input
                v-model="row.label"
                maxlength="40"
                :aria-label="`第 ${row.periodNo} 节名称`" /></template
          ></el-table-column>
          <el-table-column label="上课" width="160"
            ><template #default="{ row }"
              ><el-input
                v-model="row.startsAt"
                type="time"
                :aria-label="`第 ${row.periodNo} 节上课时间`" /></template
          ></el-table-column>
          <el-table-column label="下课" width="160"
            ><template #default="{ row }"
              ><el-input
                v-model="row.endsAt"
                type="time"
                :aria-label="`第 ${row.periodNo} 节下课时间`" /></template
          ></el-table-column>
          <el-table-column label="操作" width="100"
            ><template #default="{ row }"
              ><el-button
                v-if="!termPeriods.some((period) => period.period_no === row.periodNo)"
                link
                @click="removeDraft(row.periodNo)"
                >移除</el-button
              ><span v-else class="muted">已设置</span></template
            ></el-table-column
          >
        </el-table>
        <div class="school-times-footer">
          <el-button :disabled="busy" @click="resetPeriods">撤销未保存修改</el-button
          ><el-button type="primary" native-type="submit" :disabled="!ready" :loading="busy"
            >保存作息</el-button
          >
        </div>
      </el-form>
    </section>
    <section class="panel below-panel school-times-card">
      <h2>全校停课日</h2>
      <p class="muted">有节假日或全校活动时，可统一停课。新增排课会避开停课日。</p>
      <el-form
        class="school-day-inputs"
        :disabled="!canEdit || dateBusy"
        @submit.prevent="changeDayOff(date, true)"
      >
        <el-date-picker
          v-model="date"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="选择日期"
          aria-label="停课日期"
        />
        <el-input
          v-model="reason"
          maxlength="100"
          placeholder="停课原因，如全校活动"
          aria-label="停课原因"
        />
        <el-button
          type="primary"
          native-type="submit"
          :disabled="!date || !reason.trim()"
          :loading="dateBusy"
          >设置停课日</el-button
        >
      </el-form>
      <ul v-if="Object.keys(daysOff).length" class="school-days">
        <li v-for="(note, day) in daysOff" :key="day">
          <strong>{{ day }}</strong
          ><span>{{ note }}</span>
          <el-button
            v-if="day >= dateString()"
            link
            :disabled="!canEdit || dateBusy"
            @click="changeDayOff(day, false)"
            >恢复排课</el-button
          >
        </li>
      </ul>
      <p v-else class="muted">当前学期没有停课日。</p>
    </section>
  </template>
  <section v-else class="panel notice">
    作息由管理员统一设置。请在 <router-link to="/timetable">我的课表</router-link> 查看节次时间。
  </section>
</template>

<style scoped>
.school-times-card h2 {
  display: flex;
  gap: 7px;
  align-items: center;
  margin: 0;
}
.school-times-card .panel-heading p {
  margin: 4px 0 0;
}
.school-times-footer,
.school-day-inputs {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 16px;
}
.school-times-footer {
  justify-content: flex-end;
}
.school-day-inputs .el-input {
  width: 280px;
}
.school-days {
  list-style: none;
  padding: 0;
  margin: 14px 0 0;
}
.school-days li {
  display: grid;
  grid-template-columns: 110px 1fr auto;
  align-items: center;
  gap: 12px;
  padding: 10px 2px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
</style>
