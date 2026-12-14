<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue';
import { ArrowUpRight, Lock, Star } from 'lucide-vue-next';
import { ApiError, request } from '../api';
import { questionTypeLabels, type AnswerQuestion } from '../assessment/answerModel';

interface Favorite {
  id: string;
  sourceTitle: string;
  createdAt: string;
  viewable: boolean;
  attemptId: string | null;
  questionKey: string | null;
  prompt: string | null;
  chapter: string | null;
  type: AnswerQuestion['type'] | null;
}

const chapter = ref('');
const type = ref('');
const page = ref(1);
const items = ref<Favorite[]>([]);
const loading = ref(false);
const hasMore = ref(false);
const error = ref('');
const examRestricted = ref(false);
const removing = ref('');
let requestNumber = 0;
let refreshTimer: ReturnType<typeof setTimeout> | undefined;

async function load() {
  const current = ++requestNumber;
  loading.value = true;
  error.value = '';
  examRestricted.value = false;
  try {
    const query = new URLSearchParams({
      page: String(page.value),
      chapter: chapter.value.trim(),
      type: type.value,
    });
    const result = await request<{ items: Favorite[]; hasMore: boolean }>(
      `/student-assessment/favorites?${query}`,
    );
    if (current !== requestNumber) return;
    items.value = result.items;
    hasMore.value = result.hasMore;
  } catch (cause) {
    if (current === requestNumber) {
      items.value = [];
      hasMore.value = false;
      error.value = cause instanceof Error ? cause.message : '收藏读取失败';
      examRestricted.value =
        cause instanceof ApiError && cause.status === 403 && error.value.startsWith('考试进行中');
    }
  } finally {
    if (current === requestNumber) loading.value = false;
  }
}
function changePage(next: number) {
  page.value = next;
  void load();
}
async function remove(id: string) {
  if (removing.value) return;
  removing.value = id;
  error.value = '';
  try {
    await request(`/student-assessment/favorites/${id}`, 'DELETE');
    if (items.value.length === 1 && page.value > 1) page.value--;
    await load();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '取消收藏失败';
  } finally {
    removing.value = '';
  }
}
const dateFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
});

watch([chapter, type], () => {
  page.value = 1;
  clearTimeout(refreshTimer);
  refreshTimer = setTimeout(() => void load(), 220);
});
void load();
onUnmounted(() => {
  ++requestNumber;
  clearTimeout(refreshTimer);
});
</script>

<template>
  <section class="favorites-panel" aria-label="收藏夹" :aria-busy="loading">
    <div class="favorites-toolbar">
      <p><Star :size="17" aria-hidden="true" /> 作答时点星收藏，课后回来复习。</p>
      <div class="favorites-filters">
        <label>章节<input v-model="chapter" maxlength="100" placeholder="搜索章节名称" /></label>
        <label
          >题型<select v-model="type">
            <option value="">全部题型</option>
            <option v-for="(label, key) in questionTypeLabels" :value="key" :key="key">
              {{ label }}
            </option>
          </select></label
        >
      </div>
    </div>
    <p v-if="loading" class="favorites-message" role="status">正在读取收藏…</p>
    <p v-else-if="error" class="favorites-message" role="alert">
      {{ error }}
      <router-link v-if="examRestricted" to="/student" class="student-text-action"
        >返回任务</router-link
      >
      <button v-else type="button" @click="load">重试</button>
    </p>
    <p v-else-if="!items.length" class="favorites-message">
      {{
        chapter || type
          ? '没有符合筛选条件的收藏。'
          : '还没有收藏。遇到值得复习的题，在题目右上角点亮星标。'
      }}
    </p>
    <ul v-if="!loading && !error && items.length" class="favorite-list">
      <li v-for="item in items" :key="item.id">
        <div>
          <strong>{{ item.viewable ? item.prompt || '图片题' : '待开放的收藏题' }}</strong>
          <p>
            {{ item.sourceTitle }}<template v-if="item.chapter"> · {{ item.chapter }}</template>
            <template v-if="item.type"> · {{ questionTypeLabels[item.type] }}</template>
            · {{ dateFormatter.format(new Date(item.createdAt)) }}
          </p>
        </div>
        <div class="favorite-actions">
          <router-link
            v-if="item.viewable"
            :to="{
              path: `/student/review/${item.attemptId}`,
              query: { question: item.questionKey, from: 'favorites' },
            }"
          >
            查看原题 <ArrowUpRight :size="15" />
          </router-link>
          <span v-else><Lock :size="14" /> 答卷未开放回看</span>
          <button type="button" :disabled="!!removing" @click="remove(item.id)">
            {{ removing === item.id ? '正在移除…' : '取消收藏' }}
          </button>
        </div>
      </li>
    </ul>
    <nav v-if="page > 1 || hasMore" class="favorite-pages" aria-label="收藏分页">
      <button type="button" :disabled="page === 1 || loading" @click="changePage(page - 1)">
        上一页
      </button>
      <span>第 {{ page }} 页</span>
      <button type="button" :disabled="!hasMore || loading" @click="changePage(page + 1)">
        下一页
      </button>
    </nav>
  </section>
</template>

<style scoped>
.favorites-panel {
  background: white;
  border: 1px solid #e5eaf2;
  border-radius: 15px;
  padding: 20px 24px;
}
.favorites-toolbar,
.favorite-list li,
.favorite-actions,
.favorite-pages,
.favorites-filters {
  display: flex;
  align-items: center;
  gap: 16px;
}
.favorites-toolbar,
.favorite-list li {
  justify-content: space-between;
}
.favorites-toolbar p {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  color: #52637b;
  font-size: 14px;
}
.favorites-toolbar svg {
  color: #b67d19;
}
.favorites-filters label {
  display: grid;
  gap: 4px;
  color: #53617a;
  font-size: 12px;
}
.favorites-filters input,
.favorites-filters select,
button {
  min-height: 34px;
  padding: 5px 10px;
  border: 1px solid #dce4ee;
  border-radius: 7px;
  background: #fff;
  color: #374a68;
  font: inherit;
}
button {
  cursor: pointer;
}
button:disabled {
  opacity: 0.56;
  cursor: default;
}
.favorites-message {
  margin: 16px 0 0;
  padding: 24px;
  background: #f5f7fc;
  border-radius: 8px;
  color: #52637b;
  text-align: center;
}
.favorite-list {
  margin: 14px 0 0;
  padding: 0;
  list-style: none;
}
.favorite-list li {
  border-top: 1px solid #eef1f7;
  padding: 15px 0;
}
.favorite-list strong {
  display: block;
  overflow-wrap: anywhere;
  color: #243449;
}
.favorite-list p {
  margin: 7px 0 0;
  color: #637189;
  font-size: 12px;
}
.favorite-actions {
  flex: none;
  font-size: 13px;
}
.favorite-actions a,
.favorite-actions span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.favorite-actions a {
  color: #3b5fbb;
}
.favorite-actions span {
  color: #64738b;
}
.favorite-pages {
  justify-content: flex-end;
  font-size: 13px;
}
@media (max-width: 760px) {
  .favorites-toolbar,
  .favorite-list li {
    flex-direction: column;
    align-items: flex-start;
  }
}
</style>
