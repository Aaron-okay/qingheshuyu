<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { paperFocus } from '../assessment/studyPlan';
import { Plus, Shuffle, Trash2 } from 'lucide-vue-next';
import { request, SessionExpiredError } from '../api';
import type { BankQuestion } from '../assessment/managementTypes';
import type { SmartPaperQuota, SmartPaperRule } from '../assessment/smartPaperQuota';

const props = defineProps<{
  grades: string[];
  courseId: string;
  shared: boolean;
  mine?: boolean;
}>();
type PickedQuestion = { question: BankQuestion; points: number };
type BankCount = {
  knowledge?: string;
  chapter: string;
  type: SmartPaperRule['type'];
  difficulty: number;
  count: number;
};
type DraftRule = Omit<SmartPaperRule, 'count' | 'points'> & {
  key: number;
  count?: number;
  points?: number;
};
const emit = defineEmits<{ generated: [PickedQuestion[], SmartPaperQuota]; invalidate: [] }>();
const types = { single: '单选题', judgment: '判断题', ordering: '排序题' };
let ruleKey = 3;
const rules = ref<DraftRule[]>([
  { key: 1, chapter: '', type: 'single', count: 5, points: 4 },
  { key: 2, chapter: '', type: 'judgment', count: 5, points: 2 },
]);
const targets = reactive<{ count?: number; points?: number }>({ count: 10, points: 30 });
const grade = ref('');
const stock = ref<BankCount[]>([]),
  knowledge = ref(''),
  scopeChapter = ref('');
const inventory = computed(() =>
  stock.value.filter(
    (i) =>
      (!knowledge.value || i.knowledge === knowledge.value) &&
      (!scopeChapter.value || i.chapter === scopeChapter.value),
  ),
);
const levels = ['不限', '1 · 入门', '2 · 基础', '3 · 标准', '4 · 提高', '5 · 挑战'];
const level = computed(() => {
  const values = new Set(rules.value.map((r) => r.difficulty || 0));
  return values.size === 1 ? rules.value[0].difficulty || 0 : -1;
});
function chooseLevel(value: number) {
  for (const rule of rules.value) rule.difficulty = value;
}
const autoStock = computed(() =>
  inventory.value.filter((i) => !level.value || i.difficulty === level.value),
);
const countLevel = (v: number) =>
  inventory.value.reduce((n, i) => n + (!v || i.difficulty === v ? i.count : 0), 0);
const choices = computed(() =>
  Array.from(new Set(stock.value.map((i) => i.knowledge).filter((k): k is string => !!k))).sort(
    (a, b) => a.localeCompare(b, 'zh-CN'),
  ),
);
const matched = computed(
  () =>
    paperFocus.value &&
    stock.value.some(
      (i) =>
        (!level.value || i.difficulty === level.value) &&
        i.knowledge === paperFocus.value!.knowledge &&
        (!paperFocus.value!.chapter || i.chapter === paperFocus.value!.chapter),
    ),
);
function suggest(useFocus: boolean) {
  if (useFocus && paperFocus.value) {
    if (!matched.value) return;
    knowledge.value = paperFocus.value.knowledge;
    scopeChapter.value = paperFocus.value.chapter;
  }
  const kinds = Object.keys(types) as SmartPaperRule['type'][];
  const remain = kinds.map((type) =>
    autoStock.value.filter((i) => i.type === type).reduce((n, i) => n + i.count, 0),
  );
  const counts = kinds.map(() => 0);
  const size = Math.min(
    10,
    remain.reduce((n, x) => n + x, 0),
  );
  if (!size) return;
  for (let i = 0, done = 0; done < size; i = (i + 1) % kinds.length) {
    if (counts[i] < remain[i]) {
      counts[i]++;
      done++;
    }
  }
  rules.value = kinds.flatMap((type, i) =>
    counts[i]
      ? [
          {
            key: ruleKey++,
            type,
            chapter: scopeChapter.value,
            count: counts[i],
            points: 10,
            difficulty: level.value || undefined,
          },
        ]
      : [],
  );
  useTotals();
}
const loading = ref(true);
const busy = ref(false);
const generated = ref(false);
const error = ref('');
const inventoryError = ref('');
const total = computed(() => rules.value.reduce((sum, rule) => sum + (rule.count || 0), 0));
const sumPoints = computed(() =>
  rules.value.reduce((sum, rule) => sum + (rule.count || 0) * (rule.points || 0), 0),
);
const banks = computed(() =>
  Array.from(new Set(inventory.value.map((item) => item.chapter)))
    .filter(Boolean)
    .sort((left, right) => left.localeCompare(right, 'zh-CN')),
);
const integers = (value: number | undefined, maximum: number) =>
  value !== undefined && Number.isInteger(value) && value > 0 && value <= maximum;
function countAvailable(rule: DraftRule, difficulty = rule.difficulty) {
  return inventory.value
    .filter(
      (item) =>
        (!rule.chapter || item.chapter === rule.chapter) &&
        item.type === rule.type &&
        (!difficulty || item.difficulty === difficulty),
    )
    .reduce((sum, item) => sum + item.count, 0);
}
function effectiveLimit(rule: DraftRule) {
  const count = countAvailable(rule);
  if (rule.chapter) return count;
  // More-specific rows claim their own stock before the unrestricted row.
  const reserved = rules.value
    .filter((other) => other.chapter && other.type === rule.type)
    .reduce((sum, other) => {
      const assigned = Math.min(other.count || 0, countAvailable(other));
      if (!rule.difficulty) return sum + assigned;
      if (other.difficulty) return sum + (other.difficulty === rule.difficulty ? assigned : 0);
      const flexible = countAvailable(other) - countAvailable(other, rule.difficulty);
      return sum + Math.max(0, assigned - flexible);
    }, 0);
  return Math.max(0, count - reserved);
}
const validation = computed(() => {
  if (
    !rules.value.length ||
    !rules.value.every((row) => integers(row.count, 200) && integers(row.points, 100))
  )
    return '请为每条规则填写题量和每题分值。';
  if (
    new Set(rules.value.map((row) => JSON.stringify([row.chapter, row.type]))).size !==
    rules.value.length
  )
    return '同一题库的同一种题型只能设置一条规则。';
  if (!integers(targets.count, 200) || !integers(targets.points, 20000))
    return '请输入有效的试卷总题量和满分。';
  if (total.value !== targets.count || sumPoints.value !== targets.points) {
    const difference = (actual: number, target: number, unit: string) =>
      actual === target
        ? ''
        : `${actual < target ? '还差' : '超出'} ${Math.abs(actual - target)} ${unit}`;
    return (
      [
        difference(total.value, targets.count!, '题'),
        difference(sumPoints.value, targets.points!, '分'),
      ]
        .filter(Boolean)
        .join('、') + '，请核对组卷目标或配额。'
    );
  }
  if (loading.value) return '正在核对题库库存…';
  if (inventoryError.value) return '题量暂时无法核对，请重试。';
  if (rules.value.some((rule) => (rule.count ?? 0) > effectiveLimit(rule)))
    return '部分规则库存不足，请按行提示调整。';
  return '';
});
const bankTotals = computed(() => {
  const groups = new Map<string, number>();
  for (const rule of rules.value)
    groups.set(
      rule.chapter || '不限题库',
      (groups.get(rule.chapter || '不限题库') || 0) + (rule.count || 0),
    );
  return [...groups.entries()];
});
const typeTotals = computed(() =>
  Object.entries(types).flatMap(([type, label]) => {
    const matching = rules.value.filter((rule) => rule.type === type);
    const count = matching.reduce((sum, rule) => sum + (rule.count || 0), 0);
    const points = matching.reduce((sum, rule) => sum + (rule.count || 0) * (rule.points || 0), 0);
    return count ? [`${label} ${count} 题 / ${points} 分`] : [];
  }),
);
const reload = ref(0);
watch(
  [grade, () => props.courseId, () => props.shared, () => props.mine, reload],
  async (_, old, onCleanup) => {
    let stale = false;
    onCleanup(() => {
      stale = true;
    });
    stock.value = [];
    knowledge.value = '';
    scopeChapter.value = '';
    loading.value = true;
    inventoryError.value = '';
    if (
      old &&
      old.length &&
      (old[1] !== props.courseId || old[2] !== props.shared || old[3] !== props.mine)
    )
      for (const rule of rules.value) rule.chapter = '';
    try {
      const filters = new URLSearchParams({
        grade: grade.value,
        courseId: props.courseId,
        shared: String(props.shared),
        mine: String(!!props.mine),
      });
      const rows = await request<BankCount[]>(`/assessment/smart-paper/banks?${filters}`);
      if (!stale) stock.value = rows;
    } catch (cause) {
      if (!stale && !(cause instanceof SessionExpiredError))
        inventoryError.value = '读取题库库存失败';
    } finally {
      if (!stale) loading.value = false;
    }
  },
  { immediate: true },
);
let revision = 0;
watch(
  [
    rules,
    targets,
    grade,
    knowledge,
    scopeChapter,
    () => props.courseId,
    () => props.shared,
    () => props.mine,
  ],
  () => {
    revision++;
    generated.value = false;
    error.value = '';
    emit('invalidate');
  },
  { deep: true },
);
function addRule() {
  rules.value.push({
    key: ruleKey++,
    chapter: '',
    type: 'single',
    count: 1,
    points: 1,
    difficulty: level.value > 0 ? level.value : undefined,
  });
}
function useTotals() {
  targets.count = total.value;
  targets.points = sumPoints.value;
}
async function draw() {
  if (busy.value || validation.value) return;
  const version = revision;
  const quota: SmartPaperQuota = {
    count: targets.count!,
    points: targets.points!,
    rules: rules.value.map(({ chapter, type, count, points, difficulty }) => ({
      chapter,
      type,
      count: count!,
      points: points!,
      difficulty: difficulty || undefined,
    })),
  };
  busy.value = true;
  error.value = '';
  try {
    const picked = await request<PickedQuestion[]>('/assessment/smart-paper', 'POST', {
      grade: grade.value,
      courseId: props.courseId,
      shared: props.shared,
      mine: !!props.mine,
      knowledge: knowledge.value,
      chapter: scopeChapter.value,
      smartPaperQuota: quota,
    });
    if (revision === version) {
      generated.value = true;
      emit('generated', picked, quota);
    }
  } catch (cause) {
    if (revision === version && !(cause instanceof SessionExpiredError))
      error.value = cause instanceof Error ? cause.message : '暂时无法抽题，请重试。';
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <section class="smart-paper" aria-label="智能组卷规则">
    <header class="quota-heading">
      <div>
        <strong>智能组卷配额</strong>
        <p>每行指定题库、题型、数量与每题分值。本卷分值优先，不修改题库原题。</p>
      </div>
    </header>
    <div class="level-rail" role="group" aria-label="整卷难度">
      <strong>整卷难度</strong>
      <button
        v-for="(name, i) in levels"
        type="button"
        :key="name"
        :aria-pressed="level === i"
        :disabled="busy"
        @click="chooseLevel(i)"
      >
        {{ name }}<small>{{ countLevel(i) }} 题</small>
      </button>
      <span v-if="level < 0">已按行混合难度。自动配题前请选择整卷难度。</span>
      <span v-else-if="!loading && !autoStock.length"
        >当前难度没有可用题目，请更换难度或题源。</span
      >
      <span v-else>点击后应用到所有规则，仍可在下方逐行调整。题量按当前题源统计。</span>
    </div>
    <div class="quota-focus">
      <el-select
        v-model="knowledge"
        filterable
        clearable
        placeholder="全部知识点"
        aria-label="限定知识点"
        style="width: 210px"
        @change="scopeChapter = ''"
      >
        <el-option v-for="name in choices" :key="name" :label="name" :value="name" />
      </el-select>
      <span v-if="scopeChapter">限定章节：{{ scopeChapter }}</span>
      <el-button :disabled="!autoStock.length || busy" @click="suggest(false)"
        >按库存均衡配题</el-button
      >
      <el-button v-if="paperFocus" :disabled="!matched || busy" @click="suggest(true)"
        >使用讲评目标 · {{ paperFocus.knowledge }}</el-button
      >
      <small v-if="paperFocus && !matched && !loading"
        >当前题源没有该章节的目标题，请调整难度、科目或年级。</small
      >
      <small>自动配题将替换当前配额，按题型均衡分配，最多 10 题，每题 10 分，可继续调整。</small>
    </div>
    <div class="quota-targets">
      <label
        >试卷总题量<input
          v-model.number="targets.count"
          class="quota-number"
          type="number"
          min="1"
          max="200"
          aria-label="试卷总题量"
      /></label>
      <label
        >试卷满分<input
          v-model.number="targets.points"
          class="quota-number"
          type="number"
          min="1"
          max="20000"
          aria-label="试卷满分"
      /></label>
      <label
        >年级<el-select v-model="grade" placeholder="不限年级" clearable aria-label="智能组卷年级">
          <el-option
            v-for="item in props.grades"
            :key="item"
            :label="item"
            :value="item"
          /> </el-select
      ></label>
      <el-button text @click="useTotals">用当前合计</el-button>
    </div>
    <div class="quota-table">
      <div class="quota-row quota-labels" aria-hidden="true">
        <span>题库（章节）</span><span>题型</span><span>题量</span><span>每题分值</span
        ><span>难度</span><span></span>
      </div>
      <div v-for="(rule, index) in rules" :key="rule.key" class="quota-rule">
        <div class="quota-row">
          <el-select v-model="rule.chapter" filterable :aria-label="`规则 ${index + 1} 题库`">
            <el-option label="不限题库" value="" />
            <el-option
              v-if="rule.chapter && !banks.includes(rule.chapter)"
              :label="rule.chapter"
              :value="rule.chapter"
            />
            <el-option v-for="bank in banks" :key="bank" :label="bank" :value="bank" />
          </el-select>
          <el-select v-model="rule.type" :aria-label="`规则 ${index + 1} 题型`">
            <el-option v-for="(label, type) in types" :key="type" :label="label" :value="type" />
          </el-select>
          <input
            v-model.number="rule.count"
            class="quota-number"
            type="number"
            min="1"
            max="200"
            :aria-label="`规则 ${index + 1} 题量`"
          />
          <input
            v-model.number="rule.points"
            class="quota-number"
            type="number"
            min="1"
            max="100"
            :aria-label="`规则 ${index + 1} 每题分值`"
          />
          <el-select
            v-model="rule.difficulty"
            placeholder="不限"
            :aria-label="`规则 ${index + 1} 难度`"
          >
            <el-option label="不限" :value="0" /><el-option
              v-for="level in 5"
              :key="level"
              :label="`难度 ${level}`"
              :value="level"
            />
          </el-select>
          <el-button
            text
            :icon="Trash2"
            :disabled="rules.length < 2"
            :aria-label="`删除规则 ${index + 1}`"
            @click="rules.splice(index, 1)"
          />
        </div>
        <small
          v-if="!loading && !inventoryError"
          :class="{ shortage: (rule.count || 0) > effectiveLimit(rule) }"
        >
          可用 {{ effectiveLimit(rule) }} 题<span v-if="(rule.count || 0) > effectiveLimit(rule)">
            · 缺 {{ (rule.count || 0) - effectiveLimit(rule) }} 题</span
          >
          <span> · 本行 {{ (rule.count || 0) * (rule.points || 0) }} 分</span>
        </small>
      </div>
    </div>
    <div class="quota-add">
      <el-button :icon="Plus" :disabled="rules.length >= 30" @click="addRule"
        >新增抽题规则</el-button
      >
      <small v-if="bankTotals.length > 1"
        >按题库：{{ bankTotals.map(([bank, amount]) => `${bank} ${amount} 题`).join(' · ') }}</small
      >
      <el-button v-if="inventoryError" link type="primary" @click="reload++">重试库存</el-button>
    </div>
    <footer class="quota-footer">
      <div role="status">
        <strong>合计 {{ total }} 题 / {{ sumPoints }} 分</strong>
        <p v-if="typeTotals.length">{{ typeTotals.join(' · ') }}</p>
        <p>{{ validation || '题量与满分吻合，可以生成试卷。' }}</p>
      </div>
      <el-button
        type="primary"
        :icon="Shuffle"
        :loading="busy"
        :disabled="!!validation"
        @click="draw"
        >{{ generated ? '重新抽题' : '生成试卷' }}</el-button
      >
    </footer>
    <p v-if="error" class="shortage" role="alert">{{ error }}</p>
  </section>
</template>

<style scoped>
.smart-paper {
  display: grid;
  gap: 13px;
  padding: 16px;
  background: var(--el-fill-color-lighter);
  border: 1px solid var(--el-border-color-light);
  border-radius: 14px;
}
.quota-heading p,
.quota-footer p {
  margin: 3px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.quota-targets,
.quota-add,
.quota-footer {
  display: flex;
  align-items: flex-end;
  flex-wrap: wrap;
  gap: 10px;
}
.quota-targets label {
  display: grid;
  gap: 4px;
  color: var(--el-text-color-regular);
  font-size: 13px;
}
.quota-targets label:last-of-type {
  min-width: 135px;
}
.quota-row {
  display: grid;
  grid-template-columns: minmax(120px, 1.7fr) minmax(90px, 1.1fr) 72px 82px 92px 34px;
  gap: 7px;
  align-items: center;
}
.quota-number {
  width: 100%;
  height: 32px;
  min-width: 0;
  padding: 0 8px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--el-border-radius-base);
  background: var(--el-fill-color-blank);
  color: var(--el-text-color-primary);
  font: inherit;
  font-size: 14px;
  font-variant-numeric: tabular-nums;
}
.quota-targets .quota-number {
  width: 118px;
}
.quota-number:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 1px;
}
.quota-labels {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  padding-bottom: 5px;
}
.quota-rule + .quota-rule {
  margin-top: 8px;
}
.quota-rule small,
.quota-add small {
  color: var(--el-text-color-secondary);
}
.shortage,
.quota-rule .shortage {
  color: #9d3f22;
}
.quota-footer {
  align-items: center;
  justify-content: space-between;
  border-top: 1px solid var(--el-border-color-light);
  padding-top: 10px;
}
</style>

<style scoped>
.quota-focus {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin: 10px 0 18px;
}
.quota-focus small {
  color: #526670;
  flex-basis: 100%;
}
.quota-focus :deep(.el-button) {
  margin: 0;
  max-width: 100%;
  height: auto;
  white-space: normal;
  overflow-wrap: anywhere;
}
</style>

<style scoped>
.level-rail {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 14px;
  background: #f2f7f7;
  border-radius: 16px;
  color: #1f4246;
}
.level-rail button {
  flex: 1 0 85px;
  cursor: pointer;
  border: 1px solid #d0e2e1;
  border-radius: 12px;
  background: #fff;
  color: inherit;
  font: inherit;
  padding: 8px;
}
.level-rail button[aria-pressed='true'] {
  background: #155e61;
  color: white;
  border-color: #155e61;
}
.level-rail small {
  display: block;
  margin-top: 3px;
  opacity: 0.88;
  color: inherit;
}
.level-rail span {
  width: 100%;
  font-size: 13px;
}
</style>
