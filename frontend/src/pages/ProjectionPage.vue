<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { Maximize } from 'lucide-vue-next';
import { APP_BRAND_ICON, APP_BRAND_NAME, APP_BRAND_WORDMARK } from '../brand';
import type { ProjectionData } from '../projectionTypes';
import ProjectionSeatMap from '../components/ProjectionSeatMap.vue';

const route = useRoute();
const focus = ref(false),
  left = ref(0);
let until = 0;
function countdown(seconds: number) {
  until = Date.now() + seconds * 1000;
  left.value = seconds;
}
const clock = window.setInterval(
  () => (left.value = Math.max(0, Math.ceil((until - Date.now()) / 1000))),
  500,
);
onBeforeUnmount(() => clearInterval(clock));
const data = ref<ProjectionData>();
const error = ref('');

watch(
  () => String(route.params.token),
  (token, _, cleanup) => {
    let timer: ReturnType<typeof setTimeout> | undefined;
    let controller: AbortController | undefined;
    let stopped = false;
    let ended = false;
    data.value = undefined;
    error.value = '';
    async function poll() {
      if (stopped || ended || controller) return;
      clearTimeout(timer);
      controller = new AbortController();
      const timeout = setTimeout(() => controller?.abort(), 6000);
      try {
        const response = await fetch('/api/display/view', {
          credentials: 'omit',
          cache: 'no-store',
          referrerPolicy: 'no-referrer',
          headers: { 'X-Projection-Token': token },
          signal: controller.signal,
        });
        if (stopped) return;
        if ([401, 403, 404, 410].includes(response.status)) {
          ended = true;
          data.value = undefined;
          error.value = '老师已停止投屏、课堂已结束，或链接已过期。';
          return;
        }
        if (!response.ok) throw new Error('Projection unavailable');
        const projection = (await response.json()) as ProjectionData;
        if (!Array.isArray(projection.seats) || !Array.isArray(projection.selected))
          throw new Error('Invalid projection');
        if (!stopped) {
          data.value = projection;
          error.value = '';
        }
      } catch {
        if (stopped) return;
        data.value = undefined;
        error.value = '连接暂时中断，正在重试。';
      } finally {
        clearTimeout(timeout);
        controller = undefined;
        if (!stopped && !ended) timer = setTimeout(poll, 2000);
      }
    }
    function refreshOnShow() {
      if (!document.hidden) void poll();
    }
    function clearOnHide() {
      data.value = undefined;
      controller?.abort();
    }
    window.addEventListener('pageshow', refreshOnShow);
    window.addEventListener('pagehide', clearOnHide);
    document.addEventListener('visibilitychange', refreshOnShow);
    cleanup(() => {
      stopped = true;
      data.value = undefined;
      clearTimeout(timer);
      controller?.abort();
      window.removeEventListener('pageshow', refreshOnShow);
      window.removeEventListener('pagehide', clearOnHide);
      document.removeEventListener('visibilitychange', refreshOnShow);
    });
    void poll();
  },
  { immediate: true },
);
function fullscreen() {
  void document.documentElement.requestFullscreen().catch(() => undefined);
}
onBeforeUnmount(() => {
  data.value = undefined;
});
</script>

<template>
  <main class="projection-page clean-projection">
    <header>
      <div class="brand projection-brand">
        <img :src="APP_BRAND_ICON" alt="" class="projection-brand-icon" width="38" height="38" />
        <img
          :src="APP_BRAND_WORDMARK"
          :alt="APP_BRAND_NAME"
          class="projection-brand-wordmark"
          width="262"
          height="60"
        />
        <span>课堂投屏</span>
      </div>
      <div class="projection-tools" v-if="data">
        <button v-if="data.selected.length" @click="focus = !focus">
          {{ focus ? '返回座位' : '聚焦抽答' }}
        </button>
        <button v-if="!left" @click="countdown(60)">思考 1 分钟</button>
        <button v-if="!left" @click="countdown(180)">讨论 3 分钟</button>
        <button v-else @click="countdown(0)">
          剩余 {{ Math.floor(left / 60) }}:{{ String(left % 60).padStart(2, '0') }} · 结束
        </button>
      </div>
      <el-button :icon="Maximize" @click="fullscreen">全屏</el-button>
    </header>
    <section v-if="error" class="empty-state public-projection-empty" role="status">
      <h2>当前未展示座位</h2>
      <p>{{ error }}</p>
    </section>
    <template v-else-if="data">
      <div class="projection-title">
        <h1>{{ data.className }}</h1>
        <p>{{ data.hasSeating ? '座位图' : '本节没有排座，显示课堂名单' }}</p>
      </div>
      <div
        class="public-projection-content"
        :style="focus && data.selected.length ? { gridTemplateColumns: '1fr' } : {}"
        :class="{ 'public-projection-with-draw': data.selected.length }"
      >
        <section
          v-show="!focus || !data.selected.length"
          class="projection-seat-panel"
          aria-label="课堂座位"
        >
          <ProjectionSeatMap
            v-if="data.seats.length"
            :width="data.width"
            :height="data.height"
            :seats="data.seats"
          />
          <p v-else class="empty-state">本节暂无可展示的座位。</p>
        </section>
        <aside
          :class="{ spotlight: focus }"
          v-if="data.selected.length"
          class="public-draw-panel"
          aria-label="本轮抽答"
        >
          <h2>本轮抽答</h2>
          <ol>
            <li v-for="(student, index) in data.selected" :key="index">
              <strong>{{ student.name }}</strong
              ><span v-if="student.seatLabel">{{ student.seatLabel }}</span>
            </li>
          </ol>
        </aside>
      </div>
    </template>
    <p v-else class="empty-state public-projection-empty" role="status">正在连接课堂投屏…</p>
  </main>
</template>

<style scoped>
.clean-projection {
  min-height: 100vh;
  background: #f4f6ef;
  color: #193628;
}
.projection-brand .projection-brand-icon {
  width: 38px;
  height: 38px;
}
.projection-brand .projection-brand-wordmark {
  width: 102px;
  height: auto;
}
.projection-brand span {
  padding-left: 10px;
  border-left: 1px solid #cdd8ca;
  font-size: 14px;
  color: #52685c;
}
.public-projection-empty {
  text-align: center;
  padding: 12vh 20px;
  color: #344b3e;
}
.public-projection-content {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 22px;
  align-items: start;
}
.public-projection-with-draw {
  grid-template-columns: minmax(0, 1fr) minmax(190px, 23%);
}
.public-draw-panel {
  background: #fffdfa;
  border: 1px solid #dce3d8;
  border-radius: 16px;
  padding: 18px;
}
.public-draw-panel h2 {
  margin: 0 0 10px;
}
.public-draw-panel ol {
  margin: 0;
  padding-left: 27px;
  font-size: clamp(16px, 1.65vw, 27px);
}
.public-draw-panel li {
  padding: 7px 0;
  border-bottom: 1px solid #e0e6df;
}
.public-draw-panel li span {
  margin-left: 8px;
  color: #52685c;
  font-size: 0.8em;
}
</style>

<style scoped>
.projection-tools {
  margin-left: auto;
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.projection-tools button {
  font: inherit;
  font-weight: 600;
  color: #185957;
  background: #e3f5f1;
  border: 0;
  border-radius: 24px;
  padding: 8px 18px;
  cursor: pointer;
}
.public-draw-panel.spotlight {
  width: 100%;
  overflow: auto;
  text-align: center;
}
.public-draw-panel.spotlight ol {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
  gap: 22px;
}
.public-draw-panel.spotlight li strong {
  font-size: clamp(32px, 5vw, 88px);
}
@media (max-width: 820px) {
  .projection-tools button {
    font-size: 13px;
    padding: 6px;
  }
}
</style>
