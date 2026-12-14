<script setup lang="ts">
import { computed, watch } from 'vue';
import type { PythonCompletionConfig } from '../assessment/answerModel';

const config = defineModel<PythonCompletionConfig>({ required: true });
const props = defineProps<{ disabled: boolean }>();
const placeholders = computed(() =>
  Array.from(config.value.template.matchAll(/\{\{(\d+)}}/g), (match) => match[1]),
);
const isValid = computed(
  () =>
    placeholders.value.length > 0 &&
    placeholders.value.length <= 12 &&
    placeholders.value.every((number, index) => number === String(index + 1)),
);
watch(
  placeholders,
  (matches) => {
    if (!isValid.value) return;
    const existing = new Map(config.value.blanks.map((blank) => [blank.number, blank]));
    config.value.blanks = matches.map(
      (_, index) => existing.get(index + 1) ?? { number: index + 1, points: 5, accepted: [] },
    );
  },
  { immediate: true },
);
function updateVariants(index: number, value: string) {
  const blank = config.value.blanks[index];
  if (!blank) return;
  blank.accepted =
    config.value.grading === 'auto' ? value.split('\n') : value.trim() ? [value] : [];
}
</script>

<template>
  <section class="python-editor" aria-label="Python 补全设置">
    <el-form-item label="代码模板">
      <el-input
        v-model="config.template"
        type="textarea"
        :rows="6"
        maxlength="12000"
        class="python-editor-code"
        :disabled="props.disabled"
        placeholder="例如：for i in range(1, {{1}}):"
      />
      <p class="muted">
        用 <code v-pre>{{ 1 }}、{{ 2 }}</code> 按顺序标出空格，每个编号只用一次，最多 12 空。
      </p>
      <p v-if="config.template.trim() && !isValid" class="python-editor-error" role="status">
        空格编号应从 1 开始，按顺序出现，不能跳号或重复。
      </p>
    </el-form-item>
    <el-form-item label="判分方式">
      <el-radio-group v-model="config.grading" :disabled="props.disabled">
        <el-radio value="auto">按空自动给分</el-radio>
        <el-radio value="manual">教师人工批改</el-radio>
      </el-radio-group>
      <p class="muted">
        {{
          config.grading === 'auto'
            ? '每空可接受多种写法，一行填一种。只忽略首尾空白，不执行代码。'
            : '适合多行代码或多种实现。有作答的学生交卷后，需教师评分。'
        }}
      </p>
    </el-form-item>
    <template v-if="isValid">
      <div
        v-for="(blank, index) in config.blanks"
        :key="blank.number"
        class="python-editor-blank"
        :class="{ 'python-editor-manual': config.grading === 'manual' }"
      >
        <el-form-item
          :label="
            config.grading === 'auto'
              ? `空 ${blank.number} · 可接受答案`
              : `空 ${blank.number} · 参考写法（选填）`
          "
        >
          <el-input
            class="python-editor-code"
            type="textarea"
            :rows="config.grading === 'auto' ? 2 : 3"
            :model-value="blank.accepted?.join('\n') ?? ''"
            :disabled="props.disabled"
            @update:model-value="updateVariants(index, $event)"
          />
        </el-form-item>
        <el-form-item v-if="config.grading === 'auto'" label="分值">
          <el-input-number
            v-model="blank.points"
            :min="1"
            :max="100"
            :precision="0"
            :disabled="props.disabled"
          />
        </el-form-item>
      </div>
    </template>
  </section>
</template>

<style scoped>
.python-editor {
  margin: 14px 0 20px;
  padding: 16px;
  border: 1px solid #d5e2d9;
  border-radius: 12px;
  background: #f5f8f4;
}
.python-editor p {
  flex-basis: 100%;
  line-height: 1.5;
  margin: 6px 0 0;
  font-size: 12px;
}
.python-editor-error {
  color: #9e372a;
}
.python-editor-blank {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 145px;
  gap: 12px;
}
.python-editor-manual {
  grid-template-columns: 1fr;
}
.python-editor-code :deep(textarea) {
  font:
    14px/1.6 Consolas,
    monospace;
  tab-size: 4;
}
</style>
