<script setup lang="ts">
import { computed } from 'vue';
import type { PythonCompletionConfig } from '../assessment/answerModel';

const props = defineProps<{
  config: PythonCompletionConfig;
  response?: string[];
  readonly: boolean;
  showReference: boolean;
}>();
const emit = defineEmits<{ answer: [value: string[]] }>();
const pieces = computed(() => props.config.template.split(/(\{\{\d+}})/g));
function update(index: number, event: Event) {
  const input = event.target as HTMLInputElement | HTMLTextAreaElement;
  const values = props.config.blanks.map((_, position) =>
    position === index ? input.value : (props.response?.[position] ?? ''),
  );
  emit('answer', values);
}
</script>

<template>
  <div class="python-completion">
    <p class="python-label">Python <span>· 代码补全</span></p>
    <pre
      class="python-template"
      aria-label="代码模板"
    ><code><template v-for="(piece, index) in pieces" :key="index"><mark v-if="index % 2">空 {{ piece.slice(2, -2) }}</mark><template v-else>{{ piece }}</template></template></code></pre>
    <p v-if="!readonly" class="python-hint">
      {{
        config.grading === 'auto'
          ? '只填写缺少的代码，不必复制整段。'
          : '可填写多行代码，请保留缩进。交卷后由教师批改。'
      }}
    </p>
    <label v-for="(blank, index) in config.blanks" :key="blank.number" class="python-blank">
      <span
        >空 {{ blank.number }} <small v-if="blank.points">· {{ blank.points }} 分</small></span
      >
      <textarea
        v-if="config.grading === 'manual'"
        :rows="4"
        :value="response?.[index] ?? ''"
        :readonly="readonly"
        maxlength="4000"
        spellcheck="false"
        autocapitalize="off"
        placeholder="填写缺少的代码"
        @input="update(index, $event)"
      />
      <input
        v-else
        type="text"
        :value="response?.[index] ?? ''"
        :readonly="readonly"
        maxlength="4000"
        spellcheck="false"
        autocapitalize="off"
        autocomplete="off"
        placeholder="填写缺少的代码"
        @input="update(index, $event)"
      />
      <template v-if="showReference && blank.accepted?.length">
        <small>{{ config.grading === 'manual' ? '参考写法' : '可接受答案' }}</small>
        <code
          v-for="(accepted, variant) in blank.accepted"
          :key="variant"
          class="python-reference"
          >{{ accepted }}</code
        >
      </template>
    </label>
  </div>
</template>

<style scoped>
.python-completion {
  margin: 20px 0;
  display: grid;
  gap: 10px;
}
.python-label {
  margin: 0;
  color: #284538;
  font-size: 13px;
  font-weight: 700;
}
.python-label span,
.python-hint,
.python-blank small {
  color: #596960;
  font-weight: 400;
  font-size: 13px;
}
.python-hint {
  margin: 0 0 4px;
}
.python-template,
.python-reference {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.python-template {
  margin: 0;
  padding: 16px;
  color: #23352b;
  background: #f4f7f4;
  border: 1px solid #d8e3d9;
  border-radius: 10px;
  line-height: 1.75;
  tab-size: 4;
}
.python-template mark {
  background: #dcebe2;
  color: #254d3b;
  font-weight: 700;
  padding: 1px 5px;
  border-radius: 4px;
}
.python-blank {
  display: grid;
  gap: 6px;
  color: #293e33;
  font-weight: 600;
  font-size: 14px;
}
.python-blank input,
.python-blank textarea {
  border: 1px solid #cbd8d0;
  border-radius: 8px;
  padding: 10px 12px;
  font:
    14px/1.6 Consolas,
    monospace;
  color: #21352b;
  background: #fff;
  tab-size: 4;
}
.python-blank textarea {
  resize: vertical;
}
.python-blank :is(input, textarea):focus-visible {
  outline: 2px solid #3b7d5c;
  outline-offset: 1px;
}
.python-blank :is(input, textarea)[readonly] {
  background: #f7f8f6;
}
.python-reference {
  padding: 5px 10px;
  color: #285844;
  background: #f1f6f2;
  border-radius: 5px;
  font-weight: 400;
}
</style>
