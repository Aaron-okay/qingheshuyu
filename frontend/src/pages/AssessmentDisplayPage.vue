<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue';
import {
  BarChart3,
  ChevronLeft,
  ChevronRight,
  FileText,
  Maximize,
  Timer,
  Trophy,
  Users,
} from 'lucide-vue-next';
import { useRoute } from 'vue-router';
import { APP_BRAND_ICON, APP_BRAND_NAME, APP_BRAND_WORDMARK } from '../brand';
import ScoreReveal from './ScoreReveal.vue';
import WallBook from './WallBook.vue';
import './assessment-display.css';

interface Entry {
  key: string;
  name: string;
  rank: number;
  score: number;
  shared: boolean;
}
interface Snapshot {
  masked: boolean;
  pending: number;
  progress?: { name: string; gain: number };
  title: string;
  mode: 'practice' | 'exam';
  className: string;
  maximumScore: number;
  phase: 'waiting' | 'running' | 'closed';
  opensAt: string;
  closesAt: string;
  serverNow: string;
  scoresOpen: boolean;
  counts: {
    total: number;
    signedOut: number;
    ready: number;
    working: number;
    completed: number;
    closed: number;
    everSubmitted: number;
    graded: number;
  };
  grades: {
    below: number;
    passed: number;
    excellent: number;
    full: number;
    passThreshold: number;
    excellentThreshold: number;
  };
  rows: Entry[];
  recent: { name: string; score: number | null }[];
}

const route = useRoute();
const board = ref<HTMLElement>();
const rankList = ref<HTMLElement>();
const gradedCounter = ref<HTMLElement>();
const previousSubmission = ref<number>();
const snapshot = shallowRef<Snapshot>();
const error = ref('');
const ended = ref(false);
const now = ref(Date.now());
const changes = shallowRef(new Map<string, number>());
const arrivals = shallowRef(new Set<string>());
const page = ref(0);
const pinnedCount = 3;
const pageSize = 4;
const rotationInterval = 5000;
const standings = computed(() => snapshot.value?.rows ?? []);
const pages = computed(() =>
  Math.max(1, Math.ceil((standings.value.length - pinnedCount) / pageSize)),
);
const roomMode = computed(() => route.path === '/projection/room/scores');
const deviceKey = 'qh.score.room.v1';
const pairing = ref('');
const standby = ref('');
let generation = '';
let wasActive = false;
async function pair(signal: AbortSignal) {
  const csrf = await fetch('/api/auth/csrf', { cache: 'no-store', signal });
  const { token } = await csrf.json();
  const response = await fetch('/api/display/room/code', {
    method: 'POST',
    headers: { 'X-CSRF-TOKEN': token },
    signal,
  });
  if (!response.ok) throw new Error();
  const ticket = await response.json();
  if (signal.aborted) return;
  pairingExpires.value = Date.now() + 180000;
  pairingClock.value = Date.now();
  localStorage.setItem(deviceKey + '.expires', String(pairingExpires.value));
  localStorage.setItem(deviceKey, ticket.token);
  retries.value = 0;
  localStorage.setItem(deviceKey + '.code', ticket.code);
  pairing.value = ticket.code;
  standby.value = 'pair';
  error.value = '';
}
const summary = computed(
  () =>
    snapshot.value?.phase === 'closed' && snapshot.value.scoresOpen && standings.value.length > 0,
);
// No names or results are persisted. Reopening a hidden tab must not replay the reveal.
const revealed = ref(false);
let shown = false;
let revealTimer: ReturnType<typeof setTimeout> | undefined;
function cancelReveal() {
  clearTimeout(revealTimer);
  revealed.value = false;
}
const finalReady = computed(() => summary.value && snapshot.value?.pending === 0);
const completed = computed(() => snapshot.value?.phase === 'closed');
const pairingExpires = ref(0);
const pairingClock = ref(Date.now());
const pairingSeconds = computed(() =>
  Math.max(0, Math.ceil((pairingExpires.value - pairingClock.value) / 1000)),
);
const pairTime = computed(
  () =>
    Math.floor(pairingSeconds.value / 60) +
    ':' +
    String(pairingSeconds.value % 60).padStart(2, '0'),
);
const retries = ref(0);
const fullscreenNote = ref('');
let noteTimer: ReturnType<typeof setTimeout> | undefined;

function reconnect() {
  if (disposed || ended.value || document.hidden || request) return;
  clearTimeout(timer);
  void refresh();
}
function offline() {
  if (ended.value) return;
  clearTimeout(timer);
  request?.abort();
  request = undefined;
  clearScreen();
  standby.value = '';
  error.value = '网络已断开，等待恢复';
  timer = setTimeout(reconnect, 3000);
}
function syncDevice(event: StorageEvent) {
  if (!roomMode.value || (event.key !== null && event.key !== deviceKey)) return;
  request?.abort();
  request = undefined;
  cancelReveal();
  clearScreen();
  standby.value = '';
  wasActive = false;
  reconnect();
}

const rates = computed(() => {
  const g = snapshot.value?.grades;
  const n = standings.value.length;
  const percent = (a: number) => ((100 * a) / n).toFixed(1).replace(/\.0$/, '') + '%';
  return n && g
    ? {
        pass: percent(n - g.below),
        excellent: percent(g.full + g.excellent),
        avg: (standings.value.reduce((a, r) => a + r.score, 0) / n).toFixed(1),
      }
    : { pass: '—', excellent: '—', avg: '—' };
});
const focusPage = ref<number>();
let focusEnd = 0,
  focusNext = 0,
  feedAt = 0;
const waiting: string[] = [];
const changesUntil = new Map<string, number>();
const news = ref<{ name: string; text: string }[]>([]);
const hero = ref('');
let heroEnd = 0;
const shownPage = computed(() => focusPage.value ?? page.value);
function highlight(
  prev: Snapshot | undefined,
  next: Snapshot,
  deltas: Map<string, number>,
  newcomers: Set<string>,
) {
  if (!next.scoresOpen) {
    news.value = [];
    waiting.length = 0;
    changes.value = new Map();
    arrivals.value = new Set();
    return;
  }
  if (!prev?.scoresOpen) return;
  const t = performance.now();
  const old = new Map(prev.rows.map((row) => [row.key, row.score]));
  const gains = next.rows.filter((r) => r.score > (old.get(r.key) ?? -Infinity));
  for (const row of gains) {
    const before = old.get(row.key);
    const crossed = (pct: number) =>
      before !== undefined &&
      before * 100 < next.maximumScore * pct &&
      row.score * 100 >= next.maximumScore * pct;
    const text =
      row.score === next.maximumScore
        ? '满分达成'
        : crossed(next.grades.excellentThreshold)
          ? '晋级优秀'
          : crossed(next.grades.passThreshold)
            ? '首次及格'
            : before !== undefined
              ? '个人纪录 ↑ ' + (row.score - before) + ' 分'
              : '首次出分 · ' + row.score + ' 分';
    if (!news.value.length) feedAt = t + 4000;
    news.value.push({ name: row.name, text });
    if (next.rows.indexOf(row) >= pinnedCount && !waiting.includes(row.key)) waiting.push(row.key);
  }
  if (news.value.length > 12) news.value.splice(1, news.value.length - 12);
  const moved = new Map(changes.value),
    fresh = new Set(arrivals.value);
  for (const [key, value] of deltas) {
    moved.set(key, value);
    fresh.delete(key);
    changesUntil.set(key, t + 8000);
  }
  for (const key of newcomers) {
    fresh.add(key);
    changesUntil.set(key, t + 8000);
  }
  changes.value = moved;
  arrivals.value = fresh;
  const first = gains
    .filter((r) => (deltas.get(r.key) ?? 0) > 0)
    .sort(
      (a, b) =>
        Number(b.rank <= 3) - Number(a.rank <= 3) ||
        (deltas.get(b.key) ?? 0) - (deltas.get(a.key) ?? 0),
    )[0];
  if (first) {
    hero.value = first.key;
    heroEnd = t + 1900;
    if (next.rows.indexOf(first) >= pinnedCount) {
      waiting.splice(waiting.indexOf(first.key), 1);
      waiting.unshift(first.key);
    }
  }
  if (focusPage.value !== undefined && focusPage.value >= pages.value) focusPage.value = undefined;
  if (t < focusNext || focusPage.value !== undefined) return;
  while (waiting.length) {
    const key = waiting.shift();
    const idx = next.rows.findIndex((r) => r.key === key);
    if (idx < pinnedCount) continue;
    const target = Math.floor((idx - pinnedCount) / pageSize);
    if (target !== page.value) {
      focusPage.value = target;
      focusEnd = t + 4000;
      focusNext = t + 9500;
      rotatesAt = Math.max(rotatesAt, t + 5000);
    }
    break;
  }
}
function tickEffects() {
  const t = performance.now();
  if (t > heroEnd) hero.value = '';
  if (t > focusEnd) focusPage.value = undefined;
  if (news.value.length && t >= feedAt) {
    news.value.shift();
    feedAt = t + 4000;
  }
  for (const [key, until] of changesUntil) {
    if (t < until) continue;
    changesUntil.delete(key);
    const c = new Map(changes.value),
      a = new Set(arrivals.value);
    c.delete(key);
    a.delete(key);
    changes.value = c;
    arrivals.value = a;
  }
}
const rotatingRows = computed(() => {
  const start = pinnedCount + shownPage.value * pageSize;
  return standings.value.slice(start, start + pageSize);
});
const rows = computed(() => [...standings.value.slice(0, pinnedCount), ...rotatingRows.value]);
const rankRange = computed(() => {
  const first = rotatingRows.value[0]?.rank;
  const last = rotatingRows.value.at(-1)?.rank;
  return first === last ? `第 ${first} 名` : `第 ${first}–${last} 名`;
});

const title = computed(() => {
  if (!snapshot.value) return '成绩大屏';
  const mode = snapshot.value.mode === 'exam' ? '考试' : '练习';
  const name = snapshot.value.title.trim();
  return name.endsWith('分数')
    ? name
    : name + (/练习|考试|测试|测验|试卷/.test(name) ? '' : mode) + '分数';
});
const secondsLeft = computed(() => {
  const state = snapshot.value;
  if (!state || state.phase === 'closed') return;
  const deadline = Date.parse(state.phase === 'waiting' ? state.opensAt : state.closesAt);
  if (Number.isFinite(deadline)) return Math.max(0, Math.ceil((deadline - now.value) / 1000));
});
const timeEnded = computed(
  () =>
    snapshot.value?.phase === 'closed' ||
    (snapshot.value?.phase === 'running' && secondsLeft.value === 0),
);
const time = computed(() => {
  if (timeEnded.value) return '已结束';
  const seconds = secondsLeft.value;
  if (seconds === undefined) return '—';
  return `${String(Math.floor(seconds / 60)).padStart(2, '0')}:${String(seconds % 60).padStart(2, '0')}`;
});
const timeUrgent = computed(
  () =>
    snapshot.value?.phase === 'running' &&
    !timeEnded.value &&
    (secondsLeft.value ?? Infinity) <= 60,
);
const closeRace = computed(() => {
  const leaders = standings.value.slice(0, pinnedCount);
  const pairs = leaders.slice(1).map((behind, index) => {
    const leading = leaders[index];
    return {
      leading: leading.key,
      behind: behind.key,
      gap: Number((leading.score - behind.score).toFixed(2)),
    };
  });
  return pairs.filter((pair) => pair.gap >= 0 && pair.gap <= 3).sort((a, b) => a.gap - b.gap)[0];
});
const clockAngle = computed(() => {
  const state = snapshot.value;
  if (!state || state.phase !== 'running') return state?.phase === 'closed' ? -118 : 24;
  const span = Date.parse(state.closesAt) - Date.parse(state.opensAt);
  const remaining = (Date.parse(state.closesAt) - now.value) / span;
  return Number.isFinite(remaining) ? -118 + 236 * Math.max(0, Math.min(1, remaining)) : 24;
});
const groups = computed(() => {
  const c = snapshot.value?.counts;
  return c
    ? [
        { key: 'offline', label: '未登录', value: c.signedOut },
        { key: 'ready', label: '已登录未开始', value: c.ready },
        { key: 'working', label: '作答中', value: c.working },
        { key: 'completed', label: '已交卷', value: c.completed },
        { key: 'closed', label: '结束未交卷', value: c.closed },
      ]
    : [];
});
const bands = computed(() => {
  const g = snapshot.value?.grades;
  return g
    ? [
        { label: '不及格', value: g.below, color: '#f16f79', base: '#782f46' },
        { label: '及格', value: g.passed, color: '#ffa759', base: '#854c2b' },
        { label: '优秀', value: g.excellent, color: '#5a9dfa', base: '#294d89' },
        { label: '满分', value: g.full, color: '#57df9b', base: '#257553' },
      ]
    : [];
});
const maxBand = computed(() => Math.max(1, ...bands.value.map((band) => band.value)));

let timer: ReturnType<typeof setTimeout> | undefined;
let clock: ReturnType<typeof setInterval> | undefined;
let request: AbortController | undefined;
let disposed = false;
let timeOffset = 0;
let rotatesAt = 0;
const animations = new Set<Animation>();

function animate(element: HTMLElement, keyframes: Keyframe[], duration: number, elevation = 0) {
  if (elevation) element.style.zIndex = String(elevation);
  const animation = element.animate(keyframes, { duration, easing: 'linear' });
  animations.add(animation);
  function done() {
    animations.delete(animation);
    if (elevation) element.style.zIndex = '';
  }
  animation.onfinish = done;
  animation.oncancel = done;
}

function setPage(index: number) {
  focusPage.value = undefined;
  page.value = Math.max(0, Math.min(index, pages.value - 1));
  rotatesAt = performance.now() + rotationInterval;
}

function tick() {
  pairingClock.value = Date.now();
  tickEffects();
  now.value = Date.now() + timeOffset;
  if (!document.hidden && pages.value > 1 && !animations.size && performance.now() >= rotatesAt) {
    setPage((page.value + 1) % pages.value);
  }
}

async function render(next: Snapshot) {
  const previous = snapshot.value;
  const motionAllowed = !window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  const positions = new Map(
    Array.from(rankList.value?.querySelectorAll<HTMLElement>('[data-rank-key]') ?? []).map(
      (element) => [element.dataset.rankKey!, element.offsetTop],
    ),
  );
  const oldRanks = new Map(previous?.rows.map((row) => [row.key, row.rank]));
  const deltas = new Map<string, number>();
  const newcomers = new Set<string>();
  for (const row of next.rows) {
    const old = oldRanks.get(row.key);
    if (old !== undefined && old !== row.rank) deltas.set(row.key, old - row.rank);
    if (previous?.scoresOpen && !oldRanks.has(row.key)) newcomers.add(row.key);
  }

  timeOffset = Date.parse(next.serverNow) - Date.now();
  now.value = Date.now() + timeOffset;
  if (motionAllowed && previous && previous.counts.everSubmitted !== next.counts.everSubmitted) {
    previousSubmission.value = previous.counts.everSubmitted;
  } else if (!motionAllowed) {
    previousSubmission.value = undefined;
  }
  snapshot.value = next;
  if (!next.scoresOpen || next.phase !== 'closed' || next.pending > 0) {
    shown = false;
    cancelReveal();
  }
  if (finalReady.value && !shown) {
    shown = true;
    if (motionAllowed) {
      revealed.value = true;
      revealTimer = setTimeout(cancelReveal, 3000);
    }
    setPage(0);
    rotatesAt += motionAllowed ? 3000 : 0;
  }
  if (completed.value) {
    changes.value = new Map();
    arrivals.value = new Set();
    hero.value = '';
    news.value = [];
    waiting.length = 0;
    focusPage.value = undefined;
  } else highlight(previous, next, deltas, newcomers);
  if ((!previous && !revealed.value) || page.value >= pages.value) setPage(page.value);
  if (!previous || !motionAllowed || completed.value) return;
  await nextTick();
  if (disposed || document.hidden) return;

  if (gradedCounter.value && previous.counts.graded !== next.counts.graded) {
    animate(
      gradedCounter.value,
      [
        {
          transform: 'translateY(.24em) scale(.9)',
          color: '#c0d7f6',
          opacity: 0.72,
          easing: 'cubic-bezier(.2,.8,.3,1)',
        },
        {
          offset: 0.36,
          transform: 'translateY(0) scale(1.15)',
          color: '#83e9f5',
          opacity: 1,
          easing: 'ease-out',
        },
        { transform: 'translateY(0) scale(1)', color: '#fff', opacity: 1 },
      ],
      640,
    );
  }

  const entries = Array.from(
    rankList.value?.querySelectorAll<HTMLElement>('[data-rank-key]') ?? [],
  );
  for (const element of entries) {
    const key = element.dataset.rankKey!;
    const from = positions.get(key);
    const rise = key === hero.value && (deltas.get(key) ?? 0) > 0;
    const offset = from === undefined ? element.offsetHeight : from - element.offsetTop;
    if (rise) {
      const lift = Math.round(element.offsetHeight * 0.42);
      const depth = Math.round(element.offsetWidth * 0.024);
      animate(
        element,
        [
          {
            offset: 0,
            transform: `translate3d(0,${offset}px,0) scale(1)`,
            filter: 'brightness(1)',
            easing: 'cubic-bezier(.2,.65,.3,1)',
          },
          {
            offset: 0.2,
            transform: `translate3d(0,${offset}px,${depth}px) scale(1.035)`,
            filter: 'brightness(1.22)',
            easing: 'cubic-bezier(.28,.6,.27,1)',
          },
          {
            offset: 0.62,
            transform: `translate3d(0,${-lift}px,${depth}px) scale(1.035)`,
            filter: 'brightness(1.18)',
            easing: 'cubic-bezier(.3333,0,.6667,.3333)',
          },
          {
            offset: 0.89,
            transform: 'translate3d(0,0,0) scale(1.013,.975)',
            filter: 'brightness(1.13)',
            easing: 'ease-out',
          },
          { offset: 1, transform: 'translate3d(0,0,0) scale(1)', filter: 'brightness(1)' },
        ],
        1400,
        5,
      );
    } else if (from !== undefined && offset) {
      animate(
        element,
        [
          { transform: `translateY(${offset}px)`, easing: 'ease-out' },
          { transform: 'translateY(0)' },
        ],
        550,
      );
    } else if (from === undefined && (deltas.size || newcomers.size)) {
      animate(
        element,
        [
          { opacity: 0, transform: 'translateY(12px)', easing: 'ease-out' },
          { opacity: 1, transform: 'translateY(0)' },
        ],
        380,
      );
    }
  }
}

function clearScreen() {
  cancelReveal();
  news.value = [];
  hero.value = '';
  changesUntil.clear();
  waiting.length = 0;
  focusPage.value = undefined;
  focusNext = 0;
  page.value = 0;
  snapshot.value = undefined;
  previousSubmission.value = undefined;
  changes.value = new Map();
  arrivals.value = new Set();
  for (const animation of animations) animation.cancel();
  animations.clear();
}

async function refresh() {
  if (disposed || ended.value || document.hidden || request) return;
  clearTimeout(timer);
  const current = new AbortController();
  request = current;
  const timeout = setTimeout(() => current.abort(), 6000);
  try {
    const device = roomMode.value;
    const token = device ? localStorage.getItem(deviceKey) : String(route.params.token ?? '');
    if (!token && device) {
      await pair(current.signal);
      return;
    }
    const response = await fetch(
      device
        ? '/api/display/room'
        : `/api/display/scoreboard/${encodeURIComponent(String(route.params.id))}`,
      {
        credentials: 'omit',
        cache: 'no-store',
        referrerPolicy: 'no-referrer',
        headers: { 'X-Projection-Token': token ?? '' },
        signal: current.signal,
      },
    );
    if (disposed || document.hidden || request !== current) return;
    if ([401, 403, 404, 410].includes(response.status)) {
      if (device) {
        clearScreen();
        localStorage.removeItem(deviceKey);
        localStorage.removeItem(deviceKey + '.code');
        standby.value = '';
        pairing.value = '';
        wasActive = false;
        await pair(current.signal);
        return;
      }
      ended.value = true;
      error.value = '';
      clearScreen();
    } else if (!response.ok) {
      throw new Error('Display unavailable');
    } else {
      const payload = await response.json();
      if (disposed || document.hidden || request !== current) return;
      retries.value = 0;
      if (device) {
        error.value = '';
        if (payload.state === 'pair') {
          pairingExpires.value = Number(localStorage.getItem(deviceKey + '.expires') || 0);
          pairingClock.value = Date.now();
        }
        if (payload.generation && generation !== payload.generation) shown = false;
        if (payload.state === 'paused') wasActive = true;
        if (payload.state !== 'active') {
          clearScreen();
          standby.value = payload.state === 'idle' && wasActive ? 'ended' : payload.state;
          pairing.value =
            payload.state === 'pair' ? (localStorage.getItem(deviceKey + '.code') ?? '') : '';
          return;
        }
        if (generation !== payload.generation || payload.data.masked !== snapshot.value?.masked)
          clearScreen();
        generation = payload.generation;
        wasActive = true;
        standby.value = '';
      }
      const next = (device ? payload.data : payload) as Snapshot;
      if (!next.counts || !Array.isArray(next.rows) || !Array.isArray(next.recent))
        throw new Error('Bad display response');
      if (disposed || document.hidden || request !== current) return;
      error.value = '';
      await render(next);
    }
  } catch {
    if (disposed || document.hidden || request !== current) return;
    clearScreen();
    standby.value = '';
    retries.value++;
    error.value = navigator.onLine ? '正在重新连接' : '网络已断开，等待恢复';
  } finally {
    clearTimeout(timeout);
    if (request === current) {
      request = undefined;
      if (!disposed && !ended.value && !document.hidden)
        timer = setTimeout(
          refresh,
          retries.value ? Math.min(10000, 1000 * 2 ** Math.min(retries.value, 4)) : 1900,
        );
    }
  }
}

watch(
  () => route.path,
  () => {
    if (!route.path.startsWith('/projection/')) return;
    shown = false;
    retries.value = 0;
    generation = '';
    standby.value = '';
    wasActive = false;
    clearTimeout(timer);
    request?.abort();
    request = undefined;
    ended.value = false;
    error.value = '';
    clearScreen();
    setPage(0);
    void refresh();
  },
);

function onVisibilityChange() {
  if (document.hidden) {
    clearTimeout(timer);
    request?.abort();
    request = undefined;
    clearScreen();
  } else {
    void refresh();
  }
}
function changePage(event: KeyboardEvent) {
  if (event.altKey || event.ctrlKey || event.metaKey) return;
  if (event.key === 'ArrowLeft') setPage(shownPage.value - 1);
  if (event.key === 'ArrowRight') setPage(shownPage.value + 1);
}
async function fullscreen() {
  try {
    if (document.fullscreenElement) await document.exitFullscreen();
    else await board.value?.requestFullscreen();
  } catch {
    fullscreenNote.value = '浏览器暂无法全屏，可按 F11 全屏。';
    clearTimeout(noteTimer);
    noteTimer = setTimeout(() => (fullscreenNote.value = ''), 4500);
  }
}

onMounted(() => {
  window.addEventListener('online', reconnect);
  window.addEventListener('offline', offline);
  window.addEventListener('storage', syncDevice);
  document.addEventListener('visibilitychange', onVisibilityChange);
  document.addEventListener('keydown', changePage);
  window.addEventListener('pagehide', clearScreen);
  window.addEventListener('pageshow', refresh);
  clock = setInterval(tick, 250);
  void refresh();
});
onBeforeUnmount(() => {
  disposed = true;
  clearTimeout(noteTimer);
  window.removeEventListener('online', reconnect);
  window.removeEventListener('offline', offline);
  window.removeEventListener('storage', syncDevice);
  clearTimeout(timer);
  clearInterval(clock);
  request?.abort();
  clearScreen();
  document.removeEventListener('visibilitychange', onVisibilityChange);
  document.removeEventListener('keydown', changePage);
  window.removeEventListener('pagehide', clearScreen);
  window.removeEventListener('pageshow', refresh);
});
</script>

<template>
  <main ref="board" class="assessment-wall">
    <div class="wall-canvas">
      <div class="wall-frame" aria-hidden="true" />
      <header class="wall-header">
        <div class="wall-brand" :aria-label="APP_BRAND_NAME">
          <img :src="APP_BRAND_ICON" alt="" />
          <img :src="APP_BRAND_WORDMARK" :alt="APP_BRAND_NAME" />
        </div>
        <div class="wall-heading">
          <h1 :title="title">{{ title }}</h1>
          <span v-if="snapshot">{{ snapshot.className }}</span>
        </div>
        <span v-if="snapshot" class="wall-live"><i />实时连接</span>
        <span class="wall-projection">教室投屏</span>
        <button class="wall-button" type="button" @click="fullscreen"><Maximize /> 全屏</button>
      </header>

      <ScoreReveal
        v-if="revealed && snapshot && finalReady"
        :average="rates.avg"
        :best="standings[0].score"
        :count="standings.length"
        :mode="snapshot.mode"
        :full="snapshot.grades.full"
        :pass="rates.pass"
        :excellent="rates.excellent"
      />
      <section v-if="snapshot && summary" class="wall-metrics wall-summary">
        <div>
          <span
            >本场已结束<strong>{{
              snapshot.pending ? '待批阅 ' + snapshot.pending + ' 份' : '成绩总结'
            }}</strong></span
          >
        </div>
        <div>
          <span
            >{{ snapshot.pending ? '已出分平均分' : '班级平均分'
            }}<strong>{{ rates.avg }}</strong></span
          >
        </div>
        <div>
          <span
            >{{ snapshot.pending ? '当前最高分' : '最高分'
            }}<strong>{{ standings[0]?.score }}</strong></span
          >
        </div>
        <div>
          <span
            >满分人数<strong>{{ snapshot.grades.full }}</strong></span
          >
        </div>
        <div>
          <span
            >已出分<strong>{{ standings.length }} 人</strong></span
          >
        </div>
      </section>
      <section v-else-if="snapshot" class="wall-metrics" aria-label="测评总览">
        <div>
          <Users /><span
            >应参加<strong>{{ snapshot.counts.total }}</strong></span
          >
        </div>
        <div>
          <Timer /><span
            >作答中<strong>{{ snapshot.counts.working }}</strong
            ><small class="wall-metric-badge wall-metric-badge-warm">{{
              timeEnded ? '已结束' : snapshot.phase === 'waiting' ? '待开始' : '进行中'
            }}</small></span
          >
        </div>
        <div>
          <FileText />
          <span
            >累计交卷
            <strong
              class="wall-count wall-count-flip"
              :class="{ 'wall-count-flipping': previousSubmission !== undefined }"
            >
              <span
                class="wall-count-current"
                @animationend.self="previousSubmission = undefined"
                >{{ snapshot.counts.everSubmitted }}</span
              >
              <span
                v-if="previousSubmission !== undefined"
                class="wall-count-previous"
                aria-hidden="true"
                >{{ previousSubmission }}</span
              >
            </strong>
            <small class="wall-metric-badge">已完成</small>
          </span>
        </div>
        <div>
          <BarChart3 /><span
            >已出分<strong ref="gradedCounter" class="wall-count">{{
              snapshot.counts.graded
            }}</strong
            ><small class="wall-metric-badge">已出分</small></span
          >
        </div>
        <div
          class="wall-time"
          :data-stage="
            timeUrgent
              ? (secondsLeft ?? 0) <= 10
                ? 'last'
                : (secondsLeft ?? 0) <= 30
                  ? 'quick'
                  : 'urgent'
              : snapshot.phase === 'running' && (secondsLeft ?? Infinity) <= 300
                ? 'warm'
                : undefined
          "
          :class="{ 'wall-time-ended': timeEnded, 'wall-time-urgent': timeUrgent }"
        >
          <span
            >{{ snapshot.phase === 'waiting' ? '距开放' : '剩余时间'
            }}<strong :key="timeUrgent && (secondsLeft ?? 0) <= 10 ? time : 0">{{
              time
            }}</strong></span
          >
          <i
            class="wall-time-dial"
            aria-hidden="true"
            :style="{ '--wall-needle': `${clockAngle}deg` }"
          />
        </div>
      </section>

      <div v-if="snapshot" class="wall-content">
        <aside class="wall-side" aria-label="测评状态与成绩分布">
          <section class="wall-panel wall-overview" v-if="summary">
            <div class="wall-section-title">
              <h2>{{ snapshot.pending ? '阶段统计' : '班级总结' }}</h2>
              <span>全班 {{ snapshot.counts.total }} 人</span>
            </div>
            <div class="wall-summary-stats">
              <div>
                及格率<strong>{{ rates.pass }}</strong>
              </div>
              <div>
                优秀率<strong>{{ rates.excellent }}</strong>
              </div>
            </div>
            <p>
              {{
                snapshot.pending
                  ? '还有 ' + snapshot.pending + ' 份答卷待批阅'
                  : '已交卷 ' + snapshot.counts.everSubmitted + ' 人'
              }}
              · 按已出分人数计算
            </p>
          </section>
          <section v-else class="wall-panel wall-status">
            <div class="wall-section-title">
              <h2>作答状态</h2>
              <span>全班 {{ snapshot.counts.total }} 人</span>
            </div>
            <div class="wall-stack" aria-hidden="true">
              <i
                v-for="group in groups"
                :key="group.key"
                :data-status="group.key"
                :style="{ flexGrow: group.value }"
              />
            </div>
            <ul>
              <li v-for="group in groups" :key="group.key">
                <i :data-status="group.key" /><span>{{ group.label }}</span
                ><strong>{{ group.value }}</strong>
              </li>
            </ul>
          </section>

          <section class="wall-panel wall-grades">
            <div class="wall-section-title">
              <h2>成绩分布</h2>
              <span>已出分 {{ snapshot.counts.graded }} 人 · 满分 {{ snapshot.maximumScore }}</span>
            </div>
            <template v-if="snapshot.scoresOpen">
              <div class="wall-chart">
                <div
                  v-for="band in bands"
                  :key="band.label"
                  class="wall-column"
                  :style="{ '--band-color': band.color, '--band-base': band.base }"
                >
                  <div class="wall-bar-space">
                    <div
                      class="wall-bar"
                      :class="{ 'wall-bar-empty': band.value === 0 }"
                      :style="{ height: `${(band.value / maxBand) * 100}%` }"
                    >
                      <strong :key="band.value">{{ band.value }}</strong
                      ><i v-if="band.label === '满分' && band.value" :key="'shine' + band.value" />
                    </div>
                  </div>
                  <span>{{ band.label }}</span>
                </div>
              </div>
              <p class="wall-thresholds" v-if="summary">
                及格线 {{ snapshot.grades.passThreshold }}%　　优秀线
                {{ snapshot.grades.excellentThreshold }}%
              </p>
              <p v-else class="wall-thresholds">
                及格率 <b>{{ rates.pass }}</b
                >　　优秀率 <b>{{ rates.excellent }}</b>
              </p>
            </template>
            <p v-else class="wall-empty">成绩开放后显示分布</p>
          </section>

          <section class="wall-panel wall-recent">
            <div class="wall-section-title">
              <h2>
                {{
                  summary
                    ? snapshot.progress && !snapshot.pending
                      ? '进步之星'
                      : '本场亮点'
                    : '课堂动态'
                }}
              </h2>
              <span>{{
                summary
                  ? snapshot.progress && finalReady
                    ? '首次成绩 → 个人最高分'
                    : '按个人最高分统计'
                  : '实时更新'
              }}</span>
            </div>
            <ul v-if="summary">
              <li v-if="snapshot.progress && finalReady" class="wall-progress">
                <span>{{ snapshot.masked ? '最大进步幅度' : snapshot.progress.name }}</span
                ><strong>提升 {{ snapshot.progress.gain }} 分</strong>
              </li>
              <li>
                <span>达到优秀及以上</span
                ><strong>{{ snapshot.grades.excellent + snapshot.grades.full }} 人</strong>
              </li>
              <li v-if="!snapshot.progress || !finalReady">
                <span>达到及格及以上</span
                ><strong>{{ standings.length - snapshot.grades.below }} 人</strong>
              </li>
            </ul>
            <ul v-else-if="news.length || snapshot.recent.length">
              <li v-if="news.length" class="wall-news" :key="news[0].name + news[0].text">
                <span>{{ news[0].name }}</span
                ><strong>{{ news[0].text }}</strong>
              </li>
              <li v-for="(student, index) in snapshot.recent" :key="index">
                <span>{{ student.name }}</span>
                <strong v-if="student.score !== null"
                  >{{ student.score }} / {{ snapshot.maximumScore }}</strong
                >
                <span v-else class="wall-pending">待批阅</span>
              </li>
            </ul>
            <p v-else class="wall-empty">
              {{ snapshot.scoresOpen ? '暂无交卷记录' : '成绩尚未开放' }}
            </p>
          </section>
        </aside>

        <section class="wall-panel wall-rank">
          <div class="wall-section-title">
            <div>
              <h2>{{ finalReady ? '班级最终排名' : completed ? '班级成绩' : '班级实时排名' }}</h2>
              <p>
                {{
                  completed && snapshot.scoresOpen && snapshot.pending
                    ? '批阅中 · 暂非最终排名'
                    : '已出分 ' + snapshot.counts.graded + ' 人 · 按最高分排序'
                }}
              </p>
            </div>
            <span v-if="finalReady" class="wall-final-label"><Trophy />本场已结束</span
            ><span v-else class="wall-rank-live"><i />实时刷新 <BarChart3 /></span>
          </div>
          <div class="wall-rank-labels" aria-hidden="true">
            <span>名次</span><span>学生</span><span>得分</span
            ><span>{{ completed ? '等级' : '变化' }}</span>
          </div>
          <div class="wall-rank-board">
            <ol ref="rankList" class="wall-rank-list">
              <li
                v-for="row in rows"
                :key="row.key"
                :value="row.rank"
                :data-rank-key="row.key"
                :data-place="row.rank"
                :data-movement="
                  (changes.get(row.key) ?? 0) > 0 ? 'up' : changes.has(row.key) ? 'down' : undefined
                "
                :data-close-race="
                  completed
                    ? undefined
                    : closeRace?.leading === row.key
                      ? 'leading'
                      : closeRace?.behind === row.key
                        ? 'chasing'
                        : undefined
                "
                class="wall-rank-row"
                :class="{ 'wall-hero': hero === row.key }"
                :data-gap="closeRace?.gap"
              >
                <div class="wall-medal-slot">
                  <Trophy v-if="row.rank === 1" class="wall-trophy" aria-hidden="true" />
                  <span class="wall-medal" :aria-label="`第 ${row.rank} 名`">{{
                    row.rank <= 3 ? row.rank : String(row.rank).padStart(2, '0')
                  }}</span>
                </div>
                <div class="wall-student-cell">
                  <strong class="wall-student" :title="row.name"
                    >{{ row.name }}<small v-if="row.shared">并列</small></strong
                  >
                  <span v-if="!completed && closeRace?.behind === row.key" class="wall-race-note">
                    {{ closeRace.gap === 0 ? '两人同分' : `仅差 ${closeRace.gap} 分` }}
                  </span>
                </div>
                <strong class="wall-score"
                  >{{ row.score }} <small>/ {{ snapshot.maximumScore }}</small></strong
                >
                <span v-if="completed" class="wall-final-band">{{
                  row.score === snapshot.maximumScore
                    ? '满分'
                    : row.score * 100 >= snapshot.maximumScore * snapshot.grades.excellentThreshold
                      ? '优秀'
                      : row.score * 100 >= snapshot.maximumScore * snapshot.grades.passThreshold
                        ? '及格'
                        : '—'
                }}</span>
                <span
                  v-else-if="changes.get(row.key)"
                  :class="(changes.get(row.key) ?? 0) > 0 ? 'wall-rise' : 'wall-drop'"
                >
                  <b aria-hidden="true">{{ (changes.get(row.key) ?? 0) > 0 ? '↑' : '↓' }}</b>
                  {{ row.rank === 1 ? '登顶' : (changes.get(row.key) ?? 0) > 0 ? '上升' : '下降' }}
                  {{ Math.abs(changes.get(row.key) ?? 0) }}
                </span>
                <span v-else-if="arrivals.has(row.key)" class="wall-new">新入榜</span>
                <span v-else-if="row.rank === 1" class="wall-stable">保持</span>
                <span v-else class="wall-no-change" aria-label="名次保持">—</span>
              </li>
            </ol>
          </div>
          <p v-if="!rows.length" class="wall-empty">
            {{
              snapshot.scoresOpen
                ? completed
                  ? snapshot.pending
                    ? '本场已结束，还有 ' + snapshot.pending + ' 份答卷待批阅'
                    : '本场已结束，暂无已出分答卷'
                  : '等待首份已判分答卷'
                : '按本场测评设置，成绩尚未开放'
            }}
          </p>
          <footer v-if="pages > 1" class="wall-rank-footer">
            <div class="wall-pages">
              <button
                type="button"
                class="wall-button"
                :disabled="shownPage === 0"
                aria-label="上一页"
                @click="setPage(shownPage - 1)"
              >
                <ChevronLeft />
              </button>
              <span>{{ rankRange }} / 共 {{ standings.length }} 人</span>
              <button
                type="button"
                class="wall-button"
                :disabled="shownPage + 1 >= pages"
                aria-label="下一页"
                @click="setPage(shownPage + 1)"
              >
                <ChevronRight />
              </button>
            </div>
          </footer>
        </section>
      </div>
      <section v-else class="wall-farewell" role="status">
        <div>
          <small>教室投屏</small>
          <template v-if="error"
            ><h2>{{ error }}</h2>
            <p>成绩已暂时隐藏，连接恢复后将自动显示。</p>
            <button class="wall-button wall-reconnect" @click="reconnect">
              立即重试
            </button></template
          >
          <template v-else-if="ended || standby === 'ended'">
            <h2>本次投屏已结束</h2>
            <p v-if="roomMode">感谢大家的投入。下一场投屏开始后，<br />这里会自动显示新的任务。</p>
            <p v-else>如需继续展示，请老师重新生成投屏链接，<br />再在这台设备上打开新链接。</p>
          </template>
          <template v-else-if="standby === 'pair'"
            ><h2>绑定机房大屏</h2>
            <strong>{{ pairing }}</strong>
            <p>
              请老师在「成绩大屏 → 固定机房」输入配对码。<br />{{
                pairingSeconds > 0
                  ? '配对码将在 ' + pairTime + ' 后更新'
                  : '配对码每 3 分钟自动更新。'
              }}
            </p>
          </template>
          <template v-else-if="standby === 'paused'"
            ><h2>投屏已暂停</h2>
            <p>请听老师讲解，稍后将自动恢复展示。</p></template
          >
          <template v-else-if="standby === 'idle'"
            ><h2>大屏已就绪</h2>
            <p>请老师在「成绩大屏」选择本机房，开始投屏。</p></template
          >
          <h2 v-else>正在连接大屏…</h2>
        </div>
        <WallBook />
      </section>
      <p v-if="fullscreenNote" class="wall-inline-notice" role="status">{{ fullscreenNote }}</p>
    </div>
  </main>
</template>
