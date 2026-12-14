<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue';
import { ArrowUpRight, NotebookPen } from 'lucide-vue-next';
import { ElMessageBox } from 'element-plus';
import { ApiError, request } from '../api';
import type { StudentNoteItem } from '../assessment/studentNotes';

const items = ref<StudentNoteItem[]>([]);
const keyword = ref('');
const page = ref(1);
const hasMore = ref(false);
const busy = ref(false);
const removing = ref(false);
const error = ref('');
const examRestricted = ref(false);
let sequence = 0;
let searchTimer: ReturnType<typeof setTimeout> | undefined;
const date = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeZone: 'Asia/Shanghai' });

async function load() {
  const latest = ++sequence;
  busy.value = true;
  error.value = '';
  examRestricted.value = false;
  try {
    const params = new URLSearchParams({ page: String(page.value), keyword: keyword.value.trim() });
    const result = await request<{ items: StudentNoteItem[]; hasMore: boolean }>(
      `/student-assessment/notes?${params}`,
    );
    if (latest !== sequence) return;
    items.value = result.items;
    hasMore.value = result.hasMore;
  } catch (cause) {
    if (latest !== sequence) return;
    items.value = [];
    hasMore.value = false;
    error.value = cause instanceof Error ? cause.message : '笔记读取失败';
    examRestricted.value =
      cause instanceof ApiError && cause.status === 403 && error.value.startsWith('考试进行中');
  } finally {
    if (latest === sequence) busy.value = false;
  }
}
function changePage(next: number) {
  page.value = next;
  void load();
}
async function remove(item: StudentNoteItem) {
  if (removing.value) return;
  removing.value = true;
  try {
    await ElMessageBox.confirm('删除后无法恢复，确定删除这条笔记？', '删除笔记', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning',
    });
    await request(`/student-assessment/notes/${item.id}`, 'DELETE');
    if (items.value.length === 1 && page.value > 1) page.value--;
    await load();
  } catch (cause) {
    if (cause instanceof Error) error.value = cause.message;
  } finally {
    removing.value = false;
  }
}

watch(keyword, () => {
  page.value = 1;
  clearTimeout(searchTimer);
  searchTimer = setTimeout(() => void load(), 220);
});
void load();
onUnmounted(() => {
  sequence++;
  clearTimeout(searchTimer);
});
</script>

<template>
  <section class="student-notes" aria-label="学生笔记" :aria-busy="busy">
    <header>
      <p>
        <NotebookPen :size="17" aria-hidden="true" /> 在开放的答卷解析里记下思路，随时回来复习。
      </p>
      <input
        v-model="keyword"
        type="search"
        maxlength="100"
        aria-label="搜索笔记"
        placeholder="搜索笔记、题干或章节"
      />
    </header>
    <p v-if="busy" class="notes-message" role="status">正在读取笔记…</p>
    <p v-else-if="error" class="notes-message" role="alert">
      {{ error }}
      <router-link v-if="examRestricted" to="/student" class="student-text-action"
        >返回任务</router-link
      >
      <button v-else type="button" @click="load">重试</button>
    </p>
    <p v-else-if="!items.length" class="notes-message">
      {{
        keyword
          ? '没有找到符合条件的笔记。'
          : '你还没有笔记。回到答卷，打开题目下方的「笔记」即可添加。'
      }}
    </p>
    <ul v-if="!busy && items.length">
      <li v-for="item in items" :key="item.id">
        <div class="note-main">
          <h2>{{ item.prompt || '图片题' }}</h2>
          <p>
            {{ item.source_title }}<template v-if="item.chapter"> · {{ item.chapter }}</template> ·
            {{ date.format(new Date(item.updated_at)) }}
          </p>
          <div class="saved-note-text">{{ item.content }}</div>
        </div>
        <div class="note-actions">
          <router-link
            :to="{
              path: `/student/review/${item.attempt_id}`,
              query: { question: item.question_key, from: 'notes' },
            }"
          >
            回看原题 <ArrowUpRight :size="15" />
          </router-link>
          <button type="button" :disabled="removing" @click="remove(item)">删除笔记</button>
        </div>
      </li>
    </ul>
    <nav v-if="page > 1 || hasMore" aria-label="笔记分页">
      <button type="button" :disabled="busy || page === 1" @click="changePage(page - 1)">
        上一页
      </button>
      <span>第 {{ page }} 页</span>
      <button type="button" :disabled="busy || !hasMore" @click="changePage(page + 1)">
        下一页
      </button>
    </nav>
  </section>
</template>

<style scoped>
.student-notes {
  padding: 20px 24px;
  border: 1px solid #e5eaf2;
  border-radius: 15px;
  background: white;
}
.student-notes header,
.student-notes li,
.student-notes nav,
.note-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}
.student-notes header p {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #52637b;
  font-size: 14px;
}
.student-notes header svg {
  color: #417cea;
}
input,
button {
  min-height: 34px;
  padding: 6px 10px;
  border: 1px solid #dce4ee;
  border-radius: 7px;
  background: white;
  color: #374a68;
  font: inherit;
}
input {
  width: min(260px, 100%);
}
button {
  cursor: pointer;
}
button:disabled {
  opacity: 0.56;
  cursor: default;
}
.notes-message {
  margin: 16px 0 0;
  padding: 24px;
  border-radius: 8px;
  text-align: center;
  background: #f5f7fc;
  color: #52637b;
}
ul {
  margin: 14px 0 0;
  padding: 0;
  list-style: none;
}
.student-notes li {
  align-items: flex-start;
  border-top: 1px solid #eef1f7;
  padding: 15px 0;
}
.note-main {
  min-width: 0;
  flex: 1;
}
.note-main h2 {
  margin: 0;
  color: #243449;
  font-size: 15px;
  overflow-wrap: anywhere;
}
.note-main p {
  margin: 7px 0 10px;
  color: #637189;
  font-size: 12px;
}
.saved-note-text {
  padding: 12px 15px;
  border: 1px solid #f0f3fa;
  border-radius: 8px;
  background: #f7f9fc;
  font-size: 14px;
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.note-actions {
  flex: none;
  font-size: 13px;
}
.note-actions a {
  display: inline-flex;
  gap: 4px;
  align-items: center;
  color: #3b5fbb;
}
.student-notes nav {
  justify-content: flex-end;
  font-size: 13px;
}
@media (max-width: 760px) {
  .student-notes header,
  .student-notes li {
    flex-direction: column;
    align-items: flex-start;
  }
}
</style>
