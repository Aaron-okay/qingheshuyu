<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import {
  Activity,
  ArrowDownToLine,
  ArrowUp,
  Award,
  Crown,
  Medal,
  Pause,
  ShieldCheck,
  TrendingUp,
  Zap,
} from 'lucide-vue-next';
import { ApiError, request } from '../api';
import { createFireworks, type BurstTier } from '../assessment/leaderboardFireworks';
import { useAssessmentLive } from '../assessment/useAssessmentLive';
import type {
  AssessmentLeaderboard,
  AssessmentLeaderboardRow,
} from '../assessment/studentAssessment';

const props = defineProps<{ publicationId: string; refreshSequence: number }>();
const snapshot = ref<AssessmentLeaderboard>();
const loading = ref(false);
const message = ref('');
const status = ref('正在连接');
const gains = ref<Record<string, number>>({});
const activity = ref<{ key: number; name: string; before: number; after: number }[]>([]);
const announcement = ref('');
const rising = ref<string[]>([]);
const personalSurge = ref(false);
const tightening = ref(false);
const personal = ref<HTMLElement>();
const workspace = ref<HTMLElement>();
const windowElement = ref<HTMLElement>();
const canvas = ref<HTMLCanvasElement>();
const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
const rolling = ref(!reducedMotion.matches);
const tableHovered = ref(false);
const scoreFormatter = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 3 });
const medals = [Crown, Medal, Award];
const medalClass = ['gold', 'silver', 'bronze'];
const myself = computed(() => snapshot.value?.rows.find((row) => row.mine));
const rivalsByKey = computed(() => new Map(snapshot.value?.rivals.map((item) => [item.key, item])));
const closeHeadline = computed(() => {
  const neighbors = snapshot.value?.rivals ?? [];
  const same = neighbors.find((item) => item.points === 0);
  if (same) return same.timeDelta === 0 ? '同分并列' : '同分比用时';
  return neighbors.length ? `分差仅 ${Math.min(...neighbors.map(({ points }) => points))} 分` : '';
});
let fetchTimer: ReturnType<typeof setTimeout> | undefined;
let scrollTimer: ReturnType<typeof setInterval> | undefined;
let currentRequest = 0;
let busy = false;
let refreshPending = false;
let accessRevision = 0;
let mounted = false;
let activitySequence = 0;
let effects: ReturnType<typeof createFireworks> | undefined;
let animations: Animation[] = [];
const motionTimers = new Set<ReturnType<typeof setTimeout>>();
const liveConnection = useAssessmentLive(
  () => `/student-assessment/publications/${props.publicationId}/leaderboard/events`,
  'ranking-changed',
  () => void refresh(),
  () => {
    accessRevision++;
    snapshot.value = undefined;
    gains.value = {};
    activity.value = [];
    resetMotion();
    void refresh(true);
  },
);

function formatTime(milliseconds: number | null) {
  if (milliseconds == null) return '暂无记录';
  const minutes = Math.floor(milliseconds / 60000);
  const seconds = scoreFormatter.format((milliseconds % 60000) / 1000);
  return `${minutes ? `${minutes} 分 ` : ''}${seconds} 秒`;
}
function nameFor(key: string) {
  return snapshot.value?.rows.find((row) => row.key === key)?.name ?? '';
}
function blocked(reason: unknown) {
  return reason instanceof ApiError && [401, 403, 404].includes(reason.status);
}
function rivalText(rival: AssessmentLeaderboard['rivals'][number]) {
  if (rival.points) return `${rival.relation === 'before' ? '还差' : '领先'} ${rival.points} 分`;
  if (rival.timeDelta == null) return '同分 · 计时不全';
  if (!rival.timeDelta) return '同分同用时';
  return `你${rival.timeDelta > 0 ? '快' : '慢'} ${formatTime(Math.abs(rival.timeDelta))}`;
}
function delayed(action: () => void, when: number) {
  const handle = setTimeout(() => {
    motionTimers.delete(handle);
    action();
  }, when);
  motionTimers.add(handle);
}
function resetMotion() {
  for (const handle of motionTimers) clearTimeout(handle);
  motionTimers.clear();
  for (const animation of animations) animation.cancel();
  animations = [];
  effects?.clear();
  rising.value = [];
  personalSurge.value = false;
  tightening.value = false;
}
function rowNodes() {
  return Array.from(windowElement.value?.querySelectorAll<HTMLElement>('[data-rank-key]') ?? []);
}
function animateNumber(node: Element | null | undefined, before: number, after: number) {
  if (!node || before === after) return;
  const start = performance.now();
  const generation = currentRequest;
  const tick = (now: number) => {
    if (!mounted || generation !== currentRequest || reducedMotion.matches || !node.isConnected)
      return;
    const fraction = Math.min(1, (now - start) / 650);
    node.textContent = String(Math.round(after + (before - after) * Math.pow(1 - fraction, 3)));
    if (fraction < 1) requestAnimationFrame(tick);
  };
  node.textContent = String(before);
  requestAnimationFrame(tick);
}
function burst(row: HTMLElement, highlight: AssessmentLeaderboardRow, tier: BurstTier) {
  if (!workspace.value || !windowElement.value || !canvas.value) return;
  const layout = workspace.value.getBoundingClientRect();
  const list = windowElement.value.getBoundingClientRect();
  const card = personal.value?.getBoundingClientRect();
  const coords = row.getBoundingClientRect();
  const origin = {
    x: coords.left - layout.left + coords.width * 0.72,
    y: Math.min(list.bottom - 20, Math.max(list.top + 22, coords.top + 14)) - layout.top,
    radius: 67,
  };
  const stream = [
    card
      ? {
          x: card.left - layout.left + card.width * 0.65,
          y: card.top - layout.top + 91,
          radius: Math.min(96, card.width * 0.4),
        }
      : origin,
    origin,
    { x: origin.x - Math.min(140, coords.width * 0.2), y: origin.y - 58, radius: 47 },
  ];
  if (highlight.mine && tier === 'fireworks') personalSurge.value = true;
  effects ??= createFireworks(canvas.value);
  delayed(() => {
    if (!reducedMotion.matches && !document.hidden)
      effects?.emit(tier === 'fireworks' ? stream : [{ ...origin, radius: 32 }], tier);
  }, 220);
}

async function present(value: AssessmentLeaderboard, generation: number) {
  const previous = snapshot.value;
  const previousByKey = new Map(previous?.rows.map((row) => [row.key, row]));
  const previousPositions = new Map(
    rowNodes().map((node) => [node.dataset.rankKey, node.getBoundingClientRect().top]),
  );
  const arrivals = previous
    ? value.rows.filter(
        (row) =>
          (previousByKey.get(row.key)?.position ?? row.position) > row.position &&
          // Disappearing participants or corrected grades are not treated as new achievements.
          (previousByKey.get(row.key)?.score ?? row.score) <= row.score,
      )
    : [];
  const enlarged = { ...gains.value };
  for (const row of value.rows) {
    const old = previousByKey.get(row.key);
    if (old && old.position < row.position) delete enlarged[row.key];
  }
  for (const row of arrivals) {
    const old = previousByKey.get(row.key)!;
    enlarged[row.key] = old.position - row.position;
    activity.value = [
      { key: ++activitySequence, name: row.name, before: old.position, after: row.position },
      ...activity.value,
    ].slice(0, 3);
  }
  const oldRace = JSON.stringify(previous?.rivals ?? []);
  const newRace = JSON.stringify(value.rivals);
  if (arrivals.length)
    announcement.value = arrivals
      .map((row) => `${row.name} 上升 ${enlarged[row.key]} 名`)
      .join('，');
  gains.value = enlarged;
  snapshot.value = value;
  status.value = arrivals.length ? '刚刚更新 · 名次有变化' : '榜单已更新';
  if (!previous || reducedMotion.matches) return;
  await nextTick();
  if (!mounted || generation !== currentRequest) return;
  resetMotion();
  tightening.value = value.rivals.length > 0 && oldRace !== newRace;
  rising.value = arrivals.map((row) => row.key);
  const highlight =
    arrivals.find((row) => row.mine) ??
    arrivals.slice().sort((a, b) => enlarged[b.key] - enlarged[a.key])[0];
  for (const row of rowNodes()) {
    if (generation !== currentRequest || !row.dataset.rankKey) continue;
    const previousTop = previousPositions.get(row.dataset.rankKey);
    const offset = previousTop == null ? 0 : previousTop - row.getBoundingClientRect().top;
    const item = value.rows.find(({ key }) => key === row.dataset.rankKey)!;
    const old = previousByKey.get(item.key);
    if (highlight?.key === item.key) {
      burst(
        row,
        item,
        enlarged[item.key] >= 3 || (item.position <= 3 && old!.position > 3)
          ? 'fireworks'
          : 'sparks',
      );
    }
    if (typeof row.animate === 'function' && offset && Math.abs(offset) <= 9 * row.offsetHeight) {
      animations.push(
        row.animate([{ transform: `translateY(${offset}px)` }, { transform: 'translateY(0)' }], {
          duration: highlight?.key === item.key ? 820 : 600,
          easing: 'cubic-bezier(.2,.74,.23,1)',
        }),
      );
    }
    if (old && old.score !== item.score)
      animateNumber(row.querySelector('.rank-score strong'), old.score, item.score);
    if (item.mine && old)
      animateNumber(
        personal.value?.querySelector('.own-standing strong'),
        old.position,
        item.position,
      );
  }
  delayed(() => {
    rising.value = [];
    personalSurge.value = false;
  }, 1320);
  delayed(() => {
    tightening.value = false;
  }, 2600);
}

function schedule() {
  if (fetchTimer) clearTimeout(fetchTimer);
  if (mounted)
    fetchTimer = setTimeout(
      () => void refresh(),
      (liveConnection.value === 'live' ? 30_000 : 3700) + Math.round(Math.random() * 800),
    );
}
async function refresh(force = false) {
  if (!mounted) return;
  if (busy) {
    refreshPending = true;
    return;
  }
  if (document.hidden && !force) {
    schedule();
    return;
  }
  busy = true;
  loading.value = !snapshot.value;
  const generation = ++currentRequest;
  const revision = accessRevision;
  try {
    const value = await request<AssessmentLeaderboard>(
      `/student-assessment/publications/${props.publicationId}/leaderboard`,
    );
    if (!mounted || generation !== currentRequest || revision !== accessRevision) return;
    message.value = '';
    await present(value, generation);
  } catch (reason) {
    if (!mounted || generation !== currentRequest || revision !== accessRevision) return;
    status.value = '等待重新连接';
    if (blocked(reason)) {
      snapshot.value = undefined;
      gains.value = {};
      activity.value = [];
      resetMotion();
    }
    message.value = reason instanceof Error ? reason.message : '暂时无法读取榜单';
  } finally {
    if (generation === currentRequest) {
      busy = false;
      loading.value = false;
      if (refreshPending) {
        refreshPending = false;
        void refresh();
      } else schedule();
    }
  }
}
function preferenceChanged() {
  if (reducedMotion.matches) {
    rolling.value = false;
    resetMotion();
  }
}
onMounted(() => {
  mounted = true;
  reducedMotion.addEventListener('change', preferenceChanged);
  void refresh(true);
  scrollTimer = setInterval(() => {
    const viewport = windowElement.value;
    if (
      !viewport ||
      !rolling.value ||
      tableHovered.value ||
      rising.value.length ||
      document.hidden ||
      viewport.contains(document.activeElement)
    )
      return;
    const bottom = viewport.scrollHeight - viewport.clientHeight;
    if (bottom < 1) return;
    viewport.scrollTo({
      top: viewport.scrollTop >= bottom - 2 ? 0 : Math.min(bottom, viewport.scrollTop + 47),
      behavior: reducedMotion.matches ? 'instant' : 'smooth',
    });
  }, 3600);
});
watch(
  () => props.refreshSequence,
  () => void refresh(true),
);
onBeforeUnmount(() => {
  mounted = false;
  currentRequest++;
  clearTimeout(fetchTimer);
  clearInterval(scrollTimer);
  reducedMotion.removeEventListener('change', preferenceChanged);
  resetMotion();
});
</script>

<template>
  <div class="board-root">
    <p v-if="loading" class="student-inline-empty" role="status">正在读取榜单…</p>
    <p v-if="message" class="student-inline-empty" role="status">{{ message }}</p>
    <template v-if="snapshot && myself">
      <div class="board-context">
        <span>{{ snapshot.title }} · {{ snapshot.className }}</span>
        <span class="board-scope"><ShieldCheck :size="15" />仅本班已交卷学生可见</span>
      </div>
      <div ref="workspace" class="layout">
        <canvas id="celebration-canvas" ref="canvas" aria-hidden="true" />
        <section class="panel leaderboard" aria-labelledby="live-board-heading">
          <header class="panel-head">
            <div>
              <h2 id="live-board-heading">
                实时排名 <span>{{ snapshot.rows.length }} 人已交卷</span>
              </h2>
              <p>仅统计本次发布；每人保留最高分，同分用时短者在前。</p>
            </div>
            <div class="live"><i />自动更新</div>
          </header>
          <div class="table-head rank-grid" aria-hidden="true">
            <span>名次</span><span>姓名</span><span>分数</span>
          </div>
          <div
            ref="windowElement"
            class="rank-window"
            role="region"
            aria-label="可滚动的班级排名"
            tabindex="0"
            @pointerenter="tableHovered = true"
            @pointerleave="tableHovered = false"
          >
            <div role="table" aria-label="班级名次、姓名与分数">
              <div
                v-for="row in snapshot.rows"
                :key="row.key"
                class="rank-row rank-grid"
                role="row"
                :data-rank-key="row.key"
                :data-rank="row.position"
                :class="[
                  { 'is-me': row.mine, 'is-rising': rising.includes(row.key) },
                  rivalsByKey.get(row.key) ? 'rival-' + rivalsByKey.get(row.key)?.relation : '',
                ]"
              >
                <div class="rank-position" role="cell">
                  <span
                    v-if="row.position <= 3"
                    class="rank-medal"
                    :class="medalClass[row.position - 1]"
                    aria-hidden="true"
                    ><component :is="medals[row.position - 1]" :size="16"
                  /></span>
                  <span
                    class="rank-number"
                    :title="row.shared ? '并列第 ' + row.position + ' 名' : undefined"
                    >{{ row.position
                    }}<small v-if="row.shared" class="screen-reader">（并列）</small></span
                  >
                </div>
                <div class="rank-name" role="cell">
                  <span class="student-name" :title="row.name">{{ row.name }}</span
                  ><span v-if="row.mine" class="you">你</span>
                  <span v-if="gains[row.key]" class="gain" :aria-label="`上升 ${gains[row.key]} 名`"
                    ><ArrowUp :size="13" />{{ gains[row.key] }}</span
                  >
                  <span v-if="rivalsByKey.has(row.key)" class="close-gap">{{
                    rivalsByKey.get(row.key)?.points
                      ? `差 ${rivalsByKey.get(row.key)?.points} 分`
                      : '同分'
                  }}</span>
                </div>
                <div class="rank-score" role="cell">
                  <strong>{{ row.score }}</strong
                  ><small>分</small>
                </div>
              </div>
            </div>
          </div>
          <div class="table-footer">
            <span
              ><Activity :size="15" />{{ status }} ·
              {{ liveConnection === 'live' ? '实时同步' : '定时刷新' }}</span
            >
            <button
              v-if="snapshot.rows.length > 7"
              type="button"
              class="minor"
              :aria-pressed="rolling"
              @click="rolling = !rolling"
            >
              <Pause v-if="rolling" :size="15" /><ArrowDownToLine v-else :size="15" />
              {{ rolling ? '暂停滚动' : '开启滚动' }}
            </button>
          </div>
        </section>
        <div class="side">
          <section ref="personal" class="panel personal" :class="{ surge: personalSurge }">
            <span class="personal-icon"><TrendingUp :size="22" /></span>
            <h2>我的名次</h2>
            <p class="own-standing">
              {{ myself.shared ? '并列第' : '第' }} <strong>{{ myself.position }}</strong> 名
            </p>
            <div v-if="gains[myself.key]" class="movement">
              <ArrowUp :size="16" />上升 {{ gains[myself.key] }} 名
            </div>
            <p v-else class="waiting">有新成绩时会更新</p>
            <dl class="personal-metrics">
              <div>
                <dt>本次计入</dt>
                <dd>
                  <b>{{ myself.score }}</b
                  ><span> / {{ snapshot.maximumScore }} 分</span>
                </dd>
              </div>
              <div>
                <dt>作答用时</dt>
                <dd>{{ formatTime(snapshot.ownTime) }}</dd>
              </div>
            </dl>
          </section>
          <section
            v-if="snapshot.rivals.length"
            class="panel rivalry"
            :class="{ 'is-tightening': tightening }"
          >
            <div class="rivalry-head">
              <span class="rivalry-signal"><Zap :size="15" /></span>
              <h2>追赶区</h2>
              <strong>{{ closeHeadline }}</strong>
            </div>
            <ul>
              <li v-for="rival in snapshot.rivals" :key="rival.key">
                <span
                  >{{ rival.relation === 'before' ? '前一名' : '后一名' }} ·
                  <strong>{{ nameFor(rival.key) }}</strong></span
                >
                <small>{{ rivalText(rival) }}</small>
              </li>
            </ul>
          </section>
          <section class="panel activity">
            <div class="activity-head">
              <h2>榜单动态</h2>
              <Activity :size="17" />
            </div>
            <p v-if="!activity.length">收到新成绩时，榜单会自动更新。</p>
            <ol v-else aria-label="最近的名次变化">
              <li v-for="event in activity" :key="event.key">
                <span
                  ><strong>{{ event.name }}</strong> 上升 {{ event.before - event.after }} 名</span
                ><small>第 {{ event.before }} 名 → 第 {{ event.after }} 名</small>
              </li>
            </ol>
          </section>
        </div>
      </div>
    </template>
    <p class="screen-reader" role="status" aria-live="polite">{{ announcement }}</p>
  </div>
</template>

<style scoped src="../assessment/assessmentLeaderboard.css"></style>
