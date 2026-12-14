<script setup lang="ts">
import { ref, watch } from 'vue';
import { NotebookPen, Tag } from 'lucide-vue-next';
import { request } from '../api';
import type { QuestionNote } from '../assessment/studentNotes';

const props = defineProps<{
  attemptId: string;
  questionKey: string;
  number: number;
  note?: QuestionNote;
  knowledge?: string | null;
}>();
const emit = defineEmits<{ saved: [note: QuestionNote] }>();
const content = ref(props.note?.content ?? '');
const editing = ref(false);
const saving = ref(false);
const error = ref('');
watch(
  () => props.note?.content,
  (value) => {
    if (!editing.value) content.value = value ?? '';
  },
);
function cancel() {
  content.value = props.note?.content ?? '';
  editing.value = false;
  error.value = '';
}
async function save() {
  if (saving.value || !content.value.trim()) return;
  saving.value = true;
  error.value = '';
  try {
    const result = await request<QuestionNote>(
      `/student-assessment/attempts/${props.attemptId}/notes/${encodeURIComponent(props.questionKey)}`,
      'PUT',
      { content: content.value, revision: props.note?.revision ?? 0 },
    );
    emit('saved', result);
    content.value = result.content;
    editing.value = false;
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '笔记保存失败';
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <section v-if="knowledge" class="review-note-section">
    <h3><Tag :size="14" aria-hidden="true" />考点</h3>
    <p class="review-note-knowledge">{{ knowledge }}</p>
  </section>
  <section class="review-note-section" :aria-label="`第 ${number} 题笔记`">
    <h3><NotebookPen :size="14" aria-hidden="true" />笔记</h3>
    <form class="review-note-editor" @submit.prevent="save">
      <textarea
        v-model="content"
        rows="2"
        maxlength="4000"
        :aria-label="`第 ${number} 题笔记内容`"
        :placeholder="editing ? '请输入笔记内容...' : '添加笔记'"
        :readonly="saving"
        @focus="editing = true"
      />
      <div v-if="editing" class="review-note-footer">
        <span v-if="error" role="alert">{{ error }}</span>
        <button type="button" :disabled="saving" @click="cancel">取消</button>
        <button
          type="submit"
          class="save-note"
          :disabled="saving || !content.trim() || content.trim() === note?.content"
        >
          {{ saving ? '保存中…' : '保存' }}
        </button>
      </div>
    </form>
  </section>
</template>

<style scoped>
.review-note-section {
  margin: 20px 0 0;
}
h3 {
  display: flex;
  align-items: center;
  gap: 9px;
  margin: 0 0 14px;
  color: var(--answer-ink, #1b2126);
  font-size: 16px;
  line-height: 20px;
  font-weight: 600;
}
h3 svg {
  color: #5183ed;
}
.review-note-knowledge {
  font-size: 14px;
  margin: 0;
}
.review-note-editor {
  padding: 14px 10px 14px 20px;
  border-radius: 8px;
  border: 1px solid var(--answer-note-border, #f0f3fa);
  background: var(--answer-note-background, #f7f9fc);
}
textarea {
  display: block;
  box-sizing: border-box;
  width: 100%;
  min-height: 60px;
  padding: 0 10px 0 0;
  border: 0;
  resize: vertical;
  background: transparent;
  color: var(--answer-ink, #111);
  font: inherit;
  font-size: 15px;
  line-height: 1.55;
}
textarea::placeholder {
  color: var(--answer-note-placeholder, #a5adbd);
}
textarea:focus-visible {
  outline: 1px solid #9bbaff;
  outline-offset: 3px;
}
.review-note-footer {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  gap: 8px;
  padding: 7px 6px 0 0;
}
.review-note-footer span {
  margin-right: auto;
  color: #b53838;
  font-size: 13px;
}
.review-note-footer button {
  min-height: 29px;
  padding: 3px 13px;
  border: 0;
  border-radius: 5px;
  color: #68748d;
  background: transparent;
  font-size: 13px;
  cursor: pointer;
}
.review-note-footer .save-note {
  color: #fff;
  background: #3d7eff;
}
.review-note-footer button:disabled {
  opacity: 0.55;
  cursor: default;
}
</style>
