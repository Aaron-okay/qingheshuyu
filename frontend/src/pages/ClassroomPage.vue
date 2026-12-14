<script setup lang="ts">
import SeatTheater from '../components/SeatTheater.vue';
import { Expand, Minimize2, Image as ImageIcon } from 'lucide-vue-next';
import { onMounted, onBeforeUnmount, computed, nextTick, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
  ExternalLink,
  ArrowRight,
  PencilLine,
  ClipboardList,
  Flag,
  History,
} from 'lucide-vue-next';
import { ElMessage } from 'element-plus';
import { ApiError, request, runAction } from '../api';
import { appState } from '../store';
import type { ProjectionStatus } from '../projectionTypes';
import { dateTime, randomUuid, statusLabel } from '../utils';
import type { LessonDetail, LayoutItem, DrawResult, Participant, Behavior } from '../types';
import PageHeading from '../components/PageHeading.vue';
import SeatCanvas from '../components/SeatCanvas.vue';
import ReviewDialog from '../components/ReviewDialog.vue';
import EmptyState from '../components/EmptyState.vue';
import {
  behaviorTemplates,
  correctionTemplates,
  knowledgePointTemplates,
} from '../classroomTemplates';
interface PendingDraw {
  count: number;
  idempotencyKey: string;
}
interface DrawNoteHistoryEntry {
  id: string;
  revision: number;
  marked: boolean;
  note: string | null;
  event_type: 'marked' | 'unmarked' | 'updated' | 'imported';
  occurred_at: string;
  actor_name: string | null;
}
function restorePendingDraw(currentLessonId: string): PendingDraw | null {
  try {
    const saved = JSON.parse(
      sessionStorage.getItem(`classroom.pendingDraw:${currentLessonId}`) || 'null',
    );
    return saved &&
      Number.isInteger(saved.count) &&
      saved.count >= 1 &&
      saved.count <= 100 &&
      typeof saved.idempotencyKey === 'string' &&
      saved.idempotencyKey.length <= 160
      ? saved
      : null;
  } catch {
    return null;
  }
}
const route = useRoute(),
  router = useRouter(),
  lessonId = computed(() => String(route.params.lessonId)),
  detail = ref<LessonDetail | null>(null),
  busy = ref(false),
  count = ref<number | undefined>(3),
  reviewOpen = ref(false),
  answerOpen = ref(false),
  behaviorOpen = ref(false),
  drawOpen = ref(false),
  pendingDraw = ref<PendingDraw | null>(restorePendingDraw(lessonId.value)),
  drawRetryPending = ref(!!pendingDraw.value),
  drawHistoryOpen = ref(false),
  drawNoteOpen = ref(false),
  drawNoteSaving = ref(false),
  noteConflict = ref(false),
  noteConflictConfirmed = ref(false),
  noteRevisionReady = ref(true),
  conflictingResult = ref<DrawResult | null>(null),
  selectedResults = ref<DrawResult[]>([]),
  highlightedSeat = ref(''),
  classroomCanvas = ref<HTMLElement>(),
  drawNoteHistoryOpen = ref(false),
  drawNoteHistoryLoading = ref(false),
  drawNoteHistoryError = ref(''),
  drawNoteHistory = ref<DrawNoteHistoryEntry[]>([]);
let detailRequest = 0;
let historyRequest = 0;
let handledLocation = '';
const drawNoteForm = reactive({
  resultId: '',
  name: '',
  marked: false,
  note: '',
  revision: 0,
});
const answerForm = reactive({
  lessonStudentId: '',
  drawResultId: '',
  behaviorId: '',
  prompt: '',
  response: '',
  knowledgePoint: '',
  result: 'correct',
  followupContent: '',
});
const behaviorForm = reactive({
  lessonStudentId: '',
  type: 'talking',
  description: '',
});
const active = computed(() => detail.value?.lesson.status === 'in_progress');
const canProject = computed(
  () =>
    active.value &&
    (appState.user?.role === 'admin' ||
      detail.value?.lesson.teacher_id === String(appState.user?.id)),
);
const projection = ref<ProjectionStatus>({ active: false, publishedRoundId: null });
const projectionBusy = ref(false);
const projectionLink = ref('');
const latestRoundId = computed(() => detail.value?.draws[0]?.round_id);
let projectionRequest = 0;
type Person = {
  id: string;
  seat_id: string;
  revision: number;
  raised_at: string | null;
  wait_seconds: number;
  helping: number;
  done: number;
  age: number | null;
  exam: string | null;
  saved_age: number | null;
};
type Live = { people: Person[]; faults: { item_key: string; device_code: string }[] };
const live = ref<Live>(),
  syncFailed = ref(false),
  acting = ref(false),
  lastSync = ref(''),
  view = ref('课堂');
const swapA = ref(''),
  swapB = ref('');
const byId = computed(() => new Map(live.value?.people.map((p) => [p.id, p])));
const students = computed(() => detail.value?.students || []);
const currentSeats = computed(() =>
  students.value.map((p) => ({
    ...p,
    seat:
      students.value.find((q) => q.id === (byId.value.get(p.id)?.seat_id ?? p.id))?.seat ?? null,
  })),
);
const queue = computed(() =>
  (live.value?.people || [])
    .filter((p) => p.raised_at)
    .sort((a, b) => b.wait_seconds - a.wait_seconds),
);
const present = (p: Person) => p.age != null && p.age < 45;
const station = (id: string) => {
  const p = currentSeats.value.find((s) => s.id === id);
  return [p?.seat?.seat_label, p?.name].filter(Boolean).join(' · ');
};
let generation = 0,
  loadingLive = false;
async function refreshLive() {
  loadingLive = true;
  const seq = ++generation;
  try {
    const result = await request<Live>('/lessons/' + lessonId.value + '/live', 'GET', undefined, {
      signal: AbortSignal.timeout(6500),
    });
    if (seq !== generation) return;
    live.value = result;
    syncFailed.value = false;
    lastSync.value = new Date().toLocaleTimeString('zh-CN', { hour12: false });
  } catch {
    if (seq === generation) syncFailed.value = true;
  } finally {
    if (seq === generation) loadingLive = false;
  }
}
watch(
  [canProject, lessonId],
  ([enabled], _, cleanup) => {
    generation++;
    live.value = undefined;
    lastSync.value = '';
    syncFailed.value = false;
    swapA.value = swapB.value = '';
    if (!enabled) return;
    void refreshLive();
    const timer = window.setInterval(() => {
      if (!document.hidden && !acting.value && !loadingLive) void refreshLive();
    }, 4000);
    cleanup(() => {
      generation++;
      clearInterval(timer);
    });
  },
  { immediate: true },
);
async function interact(action: string, p?: Person) {
  if (acting.value || !live.value) return;
  const id = lessonId.value;
  acting.value = true;
  try {
    await request(
      '/lessons/' + id + '/live' + (p ? '' : '/swap'),
      'PUT',
      p
        ? { id: p.id, revision: p.revision, action }
        : {
            first: swapA.value,
            second: swapB.value,
            firstSeat: byId.value.get(swapA.value)?.seat_id,
            secondSeat: byId.value.get(swapB.value)?.seat_id,
          },
      { signal: AbortSignal.timeout(8000) },
    );
    if (!p) {
      swapA.value = swapB.value = '';
      ElMessage.success('已临时换座，仅对本节课生效');
    }
  } catch (e) {
    ElMessage.warning(e instanceof Error ? e.message : '状态未确认，请核对');
  } finally {
    acting.value = false;
    if (id === lessonId.value && canProject.value) void refreshLive();
  }
}
const selectedNames = computed(() =>
  Object.fromEntries(
    canvasItems.value.map((item) => [seatKey(item), participantForItem(item)?.name || '']),
  ),
);
const items = computed<LayoutItem[]>(() => {
  const students = detail.value?.students || [];
  if (students.every((student) => !student.seat))
    return students.map((student, index) => ({
      id: student.id,
      kind: 'seat',
      label: String(index + 1),
      x: 60 + (index % 6) * 135,
      y: 120 + Math.floor(index / 6) * 90,
      width: 115,
      height: 70,
      rotation: 0,
      usable: 1,
    }));
  return students
    .filter((student) => student.seat)
    .map((student) => ({
      id: student.id,
      kind: 'seat',
      label: student.seat!.seat_label,
      x: Number(student.seat!.x),
      y: Number(student.seat!.y),
      width: Number(student.seat!.width),
      height: Number(student.seat!.height),
      rotation: 0,
      usable: 1,
    }));
});
const canvasWidth = computed(
    () =>
      Number(detail.value?.layoutState?.layout?.width) ||
      Math.max(900, ...items.value.map((item) => item.x + item.width + 50)),
  ),
  canvasHeight = computed(
    () =>
      Number(detail.value?.layoutState?.layout?.height) ||
      Math.max(640, ...items.value.map((item) => item.y + item.height + 40)),
  );
const canvasItems = computed(() =>
  detail.value?.layoutState?.layout
    ? detail.value.layoutState.items
    : [
        {
          itemKey: 'desk',
          kind: 'desk',
          label: detail.value?.lesson.venue === 'classroom' ? '讲台' : '讲台 / 教师机',
          x: 30,
          y: 25,
          width: canvasWidth.value - 60,
          height: 50,
          rotation: 0,
          usable: 1,
        },
        ...items.value,
      ],
);
function seatKey(item: LayoutItem) {
  return item.id || item.itemKey || item.item_key || '';
}
function participantForItem(item: LayoutItem) {
  if (item.kind !== 'seat') return undefined;
  return currentSeats.value.find((student) =>
    detail.value?.layoutState?.layout
      ? student.seat?.seat_label === item.label
      : student.id === item.id,
  );
}
const signals = computed(() => {
  const result: Record<string, { label: string; tone: string }> = {};
  if (!live.value || view.value === '座位') return result;
  for (const item of canvasItems.value) {
    if (item.kind !== 'seat') continue;
    const id = seatKey(item);
    const p = byId.value.get(participantForItem(item)?.id || '');
    const fault = live.value.faults.some(
      (d) =>
        d.item_key === (item.item_key || item.itemKey) ||
        d.device_code === (item.device_code || item.deviceCode),
    );
    if (view.value === '设备') {
      result[id] = fault
        ? { label: '故障', tone: 'warn' }
        : !item.usable
          ? { label: '停用', tone: '' }
          : { label: '可用', tone: 'good' };
      continue;
    }
    if (!p) continue;
    if (view.value === '考试') {
      const tip = p.saved_age === null ? '未存' : Math.max(0, p.saved_age) + '秒前存';
      result[id] =
        p.exam === 'submitted'
          ? { label: '已交卷', tone: 'good' }
          : p.exam === 'in_progress'
            ? { label: present(p) ? tip : '检查连接', tone: present(p) ? 'busy' : 'warn' }
            : { label: '未开始', tone: '' };
    } else
      result[id] = p.raised_at
        ? { label: p.helping ? '协助中' : '举手', tone: p.helping ? 'busy' : 'warn' }
        : p.done
          ? { label: '已完成', tone: 'good' }
          : present(p)
            ? { label: '在线', tone: 'busy' }
            : { label: p.age == null ? '未连接' : '待确认', tone: '' };
  }
  return result;
});
function locate(id: string) {
  const item = canvasItems.value.find((i) => participantForItem(i)?.id === id);
  if (!item) return;
  highlightedSeat.value = seatKey(item);
  const element = Array.from(
    classroomCanvas.value?.querySelectorAll<HTMLElement>('[data-seat-key]') || [],
  ).find((node) => node.dataset.seatKey === highlightedSeat.value);
  element?.scrollIntoView({ block: 'center', behavior: 'smooth' });
}
const markedResultsBySeat = computed(() => {
  const results: Record<string, DrawResult> = {};
  for (const item of canvasItems.value) {
    const participant = participantForItem(item);
    const markedResult = detail.value?.draws.find(
      (result) => result.marked && result.lesson_student_id === participant?.id,
    );
    if (markedResult) results[seatKey(item)] = markedResult;
  }
  return results;
});
const seatReminders = computed(() =>
  Object.fromEntries(
    Object.entries(markedResultsBySeat.value).map(([key, result]) => [key, result.note || '']),
  ),
);
const remaining = computed(() => Math.max(0, Number(detail.value?.drawRemaining) || 0));
const maximumDrawCount = computed(() => Math.min(100, remaining.value));
const drawnStudentCount = computed(
  () => new Set(detail.value?.draws.map((result) => result.lesson_student_id)).size,
);
const canDraw = computed(
  () =>
    active.value &&
    Number.isInteger(count.value) &&
    Number(count.value) >= 1 &&
    Number(count.value) <= maximumDrawCount.value,
);
const canEditDrawNote = computed(() =>
  ['in_progress', 'completed'].includes(detail.value?.lesson.status || ''),
);
const canRetryDraw = computed(() => active.value && drawRetryPending.value && !!pendingDraw.value);
const canSaveDrawNote = computed(
  () =>
    canEditDrawNote.value &&
    drawNoteForm.note.length <= 1000 &&
    noteRevisionReady.value &&
    (!noteConflict.value || noteConflictConfirmed.value),
);
function drawStatusLabel(result: DrawResult) {
  return (
    { selected: '待记录回答', answered: '已记录回答', skipped: '已跳过', voided: '已作废' }[
      result.status
    ] || result.status
  );
}
async function refreshDetail() {
  const requestedLessonId = lessonId.value;
  const requestNumber = ++detailRequest;
  const refreshed = await request<LessonDetail>(`/lessons/${requestedLessonId}`);
  if (requestedLessonId !== lessonId.value || requestNumber !== detailRequest) return;
  detail.value = refreshed;
  const refreshedResults = new Map(detail.value.draws.map((result) => [result.id, result]));
  selectedResults.value = selectedResults.value.map(
    (result) => refreshedResults.get(result.id) || result,
  );
  if (maximumDrawCount.value > 0 && Number(count.value) > maximumDrawCount.value)
    count.value = maximumDrawCount.value;
}
async function load() {
  await runAction(refreshDetail);
  if (canProject.value) {
    const requestedLessonId = lessonId.value;
    const sequence = ++projectionRequest;
    try {
      const status = await request<ProjectionStatus>(`/lessons/${requestedLessonId}/display`);
      if (sequence === projectionRequest && requestedLessonId === lessonId.value)
        projection.value = status;
    } catch {
      /* Classroom records remain available if the projection status is temporarily unavailable. */
    }
  } else {
    ++projectionRequest;
    projection.value = { active: false, publishedRoundId: null };
    projectionLink.value = '';
  }
  await revealRequestedNote();
}
function resetLessonState() {
  ++projectionRequest;
  projection.value = { active: false, publishedRoundId: null };
  projectionLink.value = '';
  projectionBusy.value = false;
  busy.value = drawNoteSaving.value = false;
  detail.value = null;
  selectedResults.value = [];
  highlightedSeat.value = '';
  handledLocation = '';
  reviewOpen.value = answerOpen.value = behaviorOpen.value = drawOpen.value = false;
  drawHistoryOpen.value = drawNoteOpen.value = drawNoteHistoryOpen.value = false;
  conflictingResult.value = null;
  drawNoteHistory.value = [];
  historyRequest++;
  pendingDraw.value = restorePendingDraw(lessonId.value);
  drawRetryPending.value = !!pendingDraw.value;
  count.value = 3;
}
watch(
  () => route.params.lessonId,
  () => {
    resetLessonState();
    void load();
  },
  { immediate: true },
);
watch(
  () => [route.query.drawResultId, route.query.studentId],
  () => {
    handledLocation = '';
    void revealRequestedNote();
  },
);
async function revealRequestedNote() {
  if (!detail.value || detail.value.lesson.id !== lessonId.value) return;
  const resultId = typeof route.query.drawResultId === 'string' ? route.query.drawResultId : '';
  const studentId = typeof route.query.studentId === 'string' ? route.query.studentId : '';
  const locationKey = `${lessonId.value}:${resultId}:${studentId}`;
  if ((!resultId && !studentId) || handledLocation === locationKey) return;
  handledLocation = locationKey;
  const result = detail.value.draws.find((entry) => entry.id === resultId);
  const participantId = result?.lesson_student_id || studentId;
  const seat = canvasItems.value.find((item) => participantForItem(item)?.id === participantId);
  highlightedSeat.value = seat ? seatKey(seat) : '';
  await nextTick();
  if (
    locationKey !==
    `${lessonId.value}:${route.query.drawResultId || ''}:${route.query.studentId || ''}`
  )
    return;
  const element = Array.from(
    classroomCanvas.value?.querySelectorAll<HTMLElement>('[data-seat-key]') || [],
  ).find((entry) => entry.dataset.seatKey === highlightedSeat.value);
  element?.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'smooth' });
  element?.focus({ preventScroll: true });
  if (result) openDrawNote(result);
}
async function start() {
  const requestedLessonId = lessonId.value;
  busy.value = true;
  await runAction(async () => {
    await request(`/lessons/${requestedLessonId}/start`, 'POST');
    if (requestedLessonId !== lessonId.value) return;
    await load();
  }, '课堂已开始');
  if (requestedLessonId === lessonId.value) busy.value = false;
}
function retainPendingDraw(attempt: PendingDraw | null, requestedLessonId = lessonId.value) {
  if (requestedLessonId === lessonId.value) pendingDraw.value = attempt;
  try {
    if (attempt)
      sessionStorage.setItem(`classroom.pendingDraw:${requestedLessonId}`, JSON.stringify(attempt));
    else sessionStorage.removeItem(`classroom.pendingDraw:${requestedLessonId}`);
  } catch {
    // 浏览器禁止会话存储时，当前页面仍保留重试凭据。
  }
}
async function draw() {
  if (busy.value) return;
  if (!canDraw.value && !canRetryDraw.value) {
    ElMessage.warning(
      !active.value
        ? '请先开始课堂'
        : remaining.value === 0
          ? '本节课已没有可抽取的学生'
          : `请选择 1 至 ${maximumDrawCount.value} 名学生`,
    );
    return;
  }
  const attempt = pendingDraw.value || {
    count: Number(count.value),
    idempotencyKey: randomUuid(),
  };
  const requestedLessonId = lessonId.value;
  retainPendingDraw(attempt);
  busy.value = true;
  try {
    const response = await request<{ results: DrawResult[] }>(
      `/lessons/${requestedLessonId}/draw`,
      'POST',
      {
        count: attempt.count,
        mode: 'no_repeat',
        idempotencyKey: attempt.idempotencyKey,
      },
    );
    retainPendingDraw(null, requestedLessonId);
    if (requestedLessonId !== lessonId.value) return;
    drawRetryPending.value = false;
    selectedResults.value = response.results;
    drawOpen.value = true;
    await load();
  } catch (error) {
    const rejected = error instanceof ApiError && error.status < 500 && error.status !== 408;
    if (rejected) retainPendingDraw(null, requestedLessonId);
    if (requestedLessonId !== lessonId.value) return;
    drawRetryPending.value = !rejected;
    ElMessage.error(error instanceof Error ? error.message : '抽取未完成，请稍后重试');
    await load();
  } finally {
    if (requestedLessonId === lessonId.value) busy.value = false;
  }
}
function openDrawNote(result: DrawResult) {
  if (drawNoteSaving.value) return;
  historyRequest++;
  drawNoteHistoryOpen.value = false;
  drawNoteHistory.value = [];
  drawNoteHistoryError.value = '';
  Object.assign(drawNoteForm, {
    resultId: result.id,
    name: result.name,
    marked: result.marked,
    note: result.note || '',
    revision: result.revision,
  });
  noteConflict.value = false;
  noteConflictConfirmed.value = false;
  noteRevisionReady.value = true;
  conflictingResult.value = null;
  drawNoteOpen.value = true;
}
function noteHistoryLabel(entry: DrawNoteHistoryEntry) {
  return {
    marked: '添加课堂标记',
    unmarked: '取消课堂标记',
    updated: '修改备注',
    imported: '已有标注记录',
  }[entry.event_type];
}
async function openNoteHistory() {
  const requestedLessonId = lessonId.value;
  const requestedResultId = drawNoteForm.resultId;
  const requestNumber = ++historyRequest;
  drawNoteHistoryOpen.value = true;
  drawNoteHistoryLoading.value = true;
  drawNoteHistoryError.value = '';
  try {
    const history = await request<DrawNoteHistoryEntry[]>(
      `/lessons/${requestedLessonId}/draw-results/${requestedResultId}/note-history`,
    );
    if (requestNumber === historyRequest && requestedLessonId === lessonId.value)
      drawNoteHistory.value = history;
  } catch (error) {
    if (requestNumber === historyRequest)
      drawNoteHistoryError.value = error instanceof Error ? error.message : '标注历史读取失败';
  } finally {
    if (requestNumber === historyRequest) drawNoteHistoryLoading.value = false;
  }
}
async function refreshNoteConflict() {
  noteRevisionReady.value = false;
  await refreshDetail();
  const latestResult = detail.value?.draws.find((result) => result.id === drawNoteForm.resultId);
  if (!latestResult) throw new Error('此抽答记录已不可编辑，请返回课堂核对');
  conflictingResult.value = latestResult;
  drawNoteForm.revision = latestResult.revision;
  noteConflictConfirmed.value = false;
  noteRevisionReady.value = true;
}
async function reloadConflictingNote() {
  drawNoteSaving.value = true;
  await runAction(refreshNoteConflict);
  drawNoteSaving.value = false;
}
async function saveDrawNote() {
  if (drawNoteSaving.value || !canSaveDrawNote.value) return;
  const requestedLessonId = lessonId.value;
  const requestedResultId = drawNoteForm.resultId;
  drawNoteSaving.value = true;
  try {
    const saved = await request<Pick<DrawResult, 'marked' | 'note' | 'revision'>>(
      `/lessons/${requestedLessonId}/draw-results/${requestedResultId}/note`,
      'PUT',
      {
        marked: drawNoteForm.marked,
        note: drawNoteForm.note,
        revision: drawNoteForm.revision,
      },
    );
    if (requestedLessonId !== lessonId.value || requestedResultId !== drawNoteForm.resultId) return;
    for (const result of [...(detail.value?.draws || []), ...selectedResults.value])
      if (result.id === drawNoteForm.resultId) Object.assign(result, saved);
    if (!saved.marked) highlightedSeat.value = '';
    drawNoteOpen.value = false;
    ElMessage.success('标记和备注已保存');
    await load();
  } catch (error) {
    if (requestedLessonId !== lessonId.value || requestedResultId !== drawNoteForm.resultId) return;
    if (error instanceof ApiError && error.status === 409) {
      noteConflict.value = true;
      noteConflictConfirmed.value = false;
      try {
        // 保留教师正在编辑的内容，让教师核对新版本后决定是否覆盖。
        await refreshNoteConflict();
        ElMessage.warning('记录已被更新。你的编辑已保留，请核对最新内容后再保存');
      } catch (refreshError) {
        ElMessage.error(refreshError instanceof Error ? refreshError.message : '最新记录读取失败');
      }
    } else ElMessage.error(error instanceof Error ? error.message : '保存未完成，请稍后重试');
  } finally {
    if (requestedLessonId === lessonId.value) drawNoteSaving.value = false;
  }
}
function openAnswer(participant?: Participant, result?: DrawResult, behavior?: Behavior) {
  Object.assign(answerForm, {
    lessonStudentId:
      result?.lesson_student_id || participant?.id || behavior?.lesson_student_id || '',
    drawResultId: result?.id || '',
    behaviorId: behavior?.id || '',
    prompt: '',
    response: '',
    knowledgePoint: '',
    result: 'correct',
    followupContent: '',
  });
  drawOpen.value = false;
  answerOpen.value = true;
}
function openSeatReminder(item: LayoutItem) {
  const result = markedResultsBySeat.value[seatKey(item)];
  if (result) openDrawNote(result);
}
function selectItem(item: LayoutItem) {
  highlightedSeat.value = seatKey(item);
  const markedResult = markedResultsBySeat.value[seatKey(item)];
  if (markedResult) {
    openDrawNote(markedResult);
    return;
  }
  const participant = participantForItem(item);
  if (participant && active.value) openAnswer(participant);
}
async function saveAnswer() {
  const requestedLessonId = lessonId.value;
  busy.value = true;
  await runAction(async () => {
    await request(`/lessons/${requestedLessonId}/answers`, 'POST', answerForm);
    if (requestedLessonId !== lessonId.value) return;
    answerOpen.value = false;
    await load();
  }, '回答已保存');
  if (requestedLessonId === lessonId.value) busy.value = false;
}
async function saveBehavior() {
  const requestedLessonId = lessonId.value;
  busy.value = true;
  await runAction(async () => {
    await request(`/lessons/${requestedLessonId}/behaviors`, 'POST', behaviorForm);
    if (requestedLessonId !== lessonId.value) return;
    behaviorOpen.value = false;
    await load();
  }, '课堂事件已保存');
  if (requestedLessonId === lessonId.value) busy.value = false;
}
async function project() {
  if (!canProject.value || projectionBusy.value) return;
  const requestedLessonId = lessonId.value;
  ++projectionRequest;
  const popup = window.open('about:blank', '_blank');
  if (popup) popup.opener = null;
  projectionBusy.value = true;
  try {
    const opened = await runAction(async () => {
      const response = await request<{ token: string }>(
        `/lessons/${requestedLessonId}/display`,
        'POST',
      );
      if (requestedLessonId !== lessonId.value) {
        popup?.close();
        return;
      }
      const url = new URL(window.location.href);
      url.search = '';
      url.hash = `/projection/${response.token}`;
      projection.value = { active: true, publishedRoundId: null };
      projectionLink.value = '';
      if (popup && !popup.closed) popup.location.replace(url.toString());
      else projectionLink.value = url.toString();
    });
    if (!opened) popup?.close();
  } finally {
    if (requestedLessonId === lessonId.value) projectionBusy.value = false;
  }
}
async function revoke() {
  if (projectionBusy.value) return;
  const requestedLessonId = lessonId.value;
  ++projectionRequest;
  projectionBusy.value = true;
  try {
    const saved = await runAction(
      () => request(`/lessons/${requestedLessonId}/display`, 'DELETE'),
      '已停止投屏',
    );
    if (saved && requestedLessonId === lessonId.value) {
      projection.value = { active: false, publishedRoundId: null };
      projectionLink.value = '';
    }
  } finally {
    if (requestedLessonId === lessonId.value) projectionBusy.value = false;
  }
}
async function publishRound(roundId: string | null) {
  if (!canProject.value || projectionBusy.value) return;
  const requestedLessonId = lessonId.value;
  const sequence = ++projectionRequest;
  projectionBusy.value = true;
  try {
    await runAction(
      async () => {
        const status = await request<ProjectionStatus>(
          `/lessons/${requestedLessonId}/display/round`,
          'PUT',
          { roundId },
        );
        if (sequence === projectionRequest && requestedLessonId === lessonId.value)
          projection.value = status;
      },
      roundId ? '本轮抽答已上屏' : '已隐藏抽答名单',
    );
  } finally {
    if (requestedLessonId === lessonId.value) projectionBusy.value = false;
  }
}

const theater = ref<InstanceType<typeof SeatTheater>>(),
  immersive = ref(false),
  bigNames = ref(false);
function leave(e: KeyboardEvent) {
  if (
    e.key === 'Escape' &&
    !document.querySelector('.qh-theater,.el-overlay:not([style*="display: none"])')
  )
    immersive.value = false;
}
onMounted(() => window.addEventListener('keydown', leave));
onBeforeUnmount(() => window.removeEventListener('keydown', leave));
</script>
<template>
  <div
    v-if="detail"
    class="classroom-page qh-lesson"
    :class="{ immersive }"
    :data-mode="bigNames ? '大字' : '精美'"
  >
    <SeatTheater
      ref="theater"
      :items="canvasItems"
      :names="selectedNames"
      :signals="signals"
      :view-key="'lesson:' + detail.lesson.id"
      :title="detail.lesson.class_name + ' · ' + detail.lesson.course_name"
    />
    <PageHeading
      :title="detail.lesson.class_name"
      :subtitle="`${detail.lesson.course_name} · ${detail.lesson.lesson_date}`"
      ><el-button :icon="immersive ? Minimize2 : Expand" @click="immersive = !immersive">{{
        immersive ? '退出沉浸' : '沉浸课堂'
      }}</el-button>
      <el-button v-if="detail.students.length" :icon="ImageIcon" @click="theater?.open()"
        >预览大图</el-button
      >
      <el-button :icon="Flag" @click="router.push('/records?tab=notes')">今日标注</el-button
      ><el-button
        v-if="canProject"
        :icon="ExternalLink"
        :loading="projectionBusy"
        @click="project"
        >{{ projection.active ? '重新打开投屏' : '打开投屏' }}</el-button
      ><el-button v-if="active" type="primary" @click="reviewOpen = true">结束课堂</el-button
      ><el-button
        v-else-if="detail.lesson.status === 'scheduled'"
        type="primary"
        :loading="busy"
        @click="start"
        >开始课堂</el-button
      ><el-button v-else @click="router.push('/records')">查看课堂记录</el-button></PageHeading
    >
    <div class="classroom-status">
      <span class="status-tag" :class="detail.lesson.status">{{
        statusLabel(detail.lesson.status)
      }}</span
      ><span>{{
        detail.students.length
          ? `本节 ${detail.students.length} 位学生`
          : '开始课堂时加载班级名单与座位'
      }}</span
      ><span v-if="detail.lesson.venue === 'classroom'" class="warning-text"
        >本节在普通教室进行</span
      ><template v-if="canProject && projection.active">
        <span class="push-right"
          >投屏中 · {{ projection.publishedRoundId ? '正展示本轮抽答' : '仅显示座位' }}</span
        >
        <el-button link :disabled="projectionBusy" @click="revoke">停止投屏</el-button>
      </template>
    </div>
    <p v-if="projectionLink" class="notice">
      浏览器拦截了新窗口。<a :href="projectionLink" target="_blank" rel="noopener noreferrer"
        >点击打开投屏窗口</a
      >
    </p>
    <div class="classroom-columns">
      <section ref="classroomCanvas" class="panel classroom-canvas">
        <div class="panel-heading">
          <h2>教师座位图</h2>
          <el-button v-if="detail.students.length" size="small" @click="bigNames = !bigNames">{{
            bigNames ? '精美模式' : '大字模式'
          }}</el-button>
          <span class="classroom-room-label"
            >{{ detail.lesson.class_name }} · {{ detail.lesson.room_name || '地点待确认' }}</span
          >
          <span class="small-tag">{{ detail.students.length }} 位学生</span>
        </div>
        <el-button
          v-if="canProject && projection.active && latestRoundId"
          link
          type="primary"
          :disabled="projectionBusy"
          @click="
            publishRound(projection.publishedRoundId === latestRoundId ? null : latestRoundId)
          "
        >
          {{ projection.publishedRoundId === latestRoundId ? '隐藏抽答名单' : '展示本轮抽答' }}
        </el-button>
        <section v-if="canProject" class="live-panel" aria-label="实时机房教学地图">
          <div class="live-row">
            <strong>实时教学地图</strong>
            <button
              v-for="tab in ['座位', '课堂', '考试', '设备']"
              :key="tab"
              :aria-pressed="view === tab"
              @click="view = tab"
            >
              {{ tab }}
            </button>
            <button @click="refreshLive">
              {{ syncFailed ? '连接中断 · 重试' : lastSync || '连接中' }}
            </button>
          </div>
          <template v-if="live">
            <p v-if="syncFailed" role="alert">当前为上次快照，恢复连接后自动刷新。</p>
            <p v-else-if="view === '考试'">
              本节相关考试 · 已交 {{ live.people.filter((p) => p.exam === 'submitted').length }} ·
              作答中 {{ live.people.filter((p) => p.exam === 'in_progress').length }} ·
              最近保存时间仅供排查
            </p>
            <p v-else-if="view === '设备'">
              故障登记 {{ live.faults.length }} 台 · 根据机房维护记录显示，并非硬件探测
            </p>
            <p v-else>
              近 45 秒在线 {{ live.people.filter(present).length }} / {{ live.people.length }} ·
              任务完成 {{ live.people.filter((p) => p.done).length }} · 举手 {{ queue.length }}
            </p>
            <div class="live-list" aria-label="按等待时间排序的求助">
              <div v-for="p in queue" :key="p.id" class="live-row">
                <button @click="locate(p.id)">{{ station(p.id) }}</button>
                <span
                  >{{ p.helping ? '协助中' : '等待' }} · {{ Math.max(0, p.wait_seconds) }} 秒</span
                >
                <button
                  v-if="!p.helping"
                  :disabled="acting || syncFailed"
                  @click="interact('accept', p)"
                >
                  接单
                </button>
                <button :disabled="acting || syncFailed" @click="interact('resolve', p)">
                  已解决
                </button>
              </div>
            </div>
            <details v-if="detail.lesson.plan_id">
              <summary>临时换座 · 同步到本节投屏，不改排座方案</summary>
              <div class="live-row">
                <select v-model="swapA" aria-label="选择第一位学生">
                  <option value="">选择学生</option>
                  <option v-for="p in currentSeats.filter((s) => s.seat)" :key="p.id" :value="p.id">
                    {{ station(p.id) }}
                  </option>
                </select>
                <select v-model="swapB" aria-label="选择第二位学生">
                  <option value="">交换对象</option>
                  <option v-for="p in currentSeats.filter((s) => s.seat)" :key="p.id" :value="p.id">
                    {{ station(p.id) }}
                  </option>
                </select>
                <button
                  :disabled="acting || syncFailed || !swapA || !swapB || swapA === swapB"
                  @click="interact('swap')"
                >
                  确认交换
                </button>
              </div>
            </details>
          </template>
        </section>
        <SeatCanvas
          :signals="signals"
          v-if="detail.students.length"
          :width="canvasWidth"
          :height="canvasHeight"
          :items="canvasItems"
          :pins="[]"
          :names="selectedNames"
          :reminders="seatReminders"
          :selected="highlightedSeat"
          @select="selectItem"
          @reminder="openSeatReminder"
        /><EmptyState
          v-else
          title="课堂准备就绪"
          description="开始后载入已发布座位；点击学生座位可记录回答。"
          ><el-button
            v-if="detail.lesson.status === 'scheduled'"
            type="primary"
            :loading="busy"
            @click="start"
            >开始课堂</el-button
          ></EmptyState
        >
        <div class="canvas-footer">
          <span>点击普通座位记回答，点击标注座位查看备注</span
          ><span>{{
            detail.lesson.venue === 'classroom' ? '普通教室名单视图' : '本节座位快照'
          }}</span>
        </div>
        <p v-if="Object.keys(seatReminders).length" class="classroom-reminder-legend">
          <Flag :size="15" aria-hidden="true" />
          淡紫色座位为本节课堂标注 · 仅教师可见 · 取消标记后恢复原色
        </p>
        <div class="classroom-record-strip">
          <h2>课堂记录</h2>
          <span
            >本节纪律：<strong>{{
              statusLabel(detail.reviews.find((review) => !review.superseded_at)?.result || 'good')
            }}</strong></span
          >
          <small>{{ detail.answers.length }} 次回答 · {{ detail.behaviors.length }} 项事件</small>
          <el-button :icon="PencilLine" :disabled="!active" @click="openAnswer()">记回答</el-button>
          <el-button
            :icon="ClipboardList"
            :disabled="!active"
            @click="
              Object.assign(behaviorForm, {
                lessonStudentId: '',
                type: 'talking',
                description: '',
              });
              behaviorOpen = true;
            "
            >记事件</el-button
          >
        </div>
      </section>
      <aside class="panel classroom-actions">
        <h2>随机抽答</h2>
        <p class="draw-label">这次请几位同学？</p>
        <el-input-number
          v-model="count"
          :min="1"
          :max="Math.max(1, maximumDrawCount)"
          :precision="0"
          :disabled="!active || !remaining || busy || drawRetryPending"
          class="draw-counter"
          aria-label="抽取学生人数"
        />
        <div class="draw-rule"><span>✓ 本节课不重复抽取</span></div>
        <small class="muted">{{
          active ? `还可抽取 ${remaining} 人` : '开始课堂后即可抽取'
        }}</small>
        <p v-if="drawRetryPending && pendingDraw" class="draw-retry-notice" role="alert">
          上一轮 {{ pendingDraw.count }} 人的抽取结果尚未确认。重试会恢复同一轮结果。
        </p>
        <el-button
          type="primary"
          class="full-width draw-button"
          :loading="busy"
          :disabled="!canDraw && !canRetryDraw"
          @click="draw"
          >{{ drawRetryPending ? '重试上一轮' : '开始抽取' }}<ArrowRight :size="27"
        /></el-button>
        <p class="draw-encouragement">让更多同学参与进来。</p>
        <div class="draw-summary">
          <span
            >本节已抽 {{ drawnStudentCount }} 位同学 ·
            {{ new Set(detail.draws.map((result) => result.round_id)).size }} 轮</span
          >
          <el-button
            link
            type="primary"
            :disabled="!detail.draws.length"
            @click="drawHistoryOpen = true"
          >
            查看已抽学生
          </el-button>
        </div>
        <div class="recent-draws">
          <button
            v-for="result in detail.draws.slice(0, 3)"
            :key="result.id"
            :disabled="!canEditDrawNote"
            @click="openDrawNote(result)"
          >
            <span>{{ result.name }}</span
            ><small>{{ result.marked ? '★ 需要关注' : drawStatusLabel(result) }}</small>
          </button>
        </div>
      </aside>
    </div>
    <section v-if="detail.behaviors.length" class="panel below-panel">
      <h2>本节课堂事件</h2>
      <div v-for="behavior in detail.behaviors.slice(0, 5)" :key="behavior.id" class="event-row">
        <span class="status-tag">{{ statusLabel(behavior.type) }}</span
        ><strong>{{ behavior.name || '全班' }}</strong
        ><span>{{ behavior.description }}</span
        ><el-button
          v-if="behavior.lesson_student_id && active"
          link
          type="primary"
          @click="openAnswer(undefined, undefined, behavior)"
          >记录该生回答</el-button
        >
      </div>
    </section>
    <ReviewDialog
      v-model="reviewOpen"
      :lesson-id="lessonId"
      :class-name="detail.lesson.class_name"
      @saved="load"
    /><el-dialog v-model="drawOpen" title="本轮抽答学生" width="820"
      ><div class="draw-result-grid">
        <article v-for="result in selectedResults" :key="result.id">
          <span class="result-avatar">{{ result.name[0] }}</span>
          <h2>{{ result.name }}</h2>
          <p>{{ result.seat_label || '普通教室' }}</p>
          <span v-if="result.marked" class="draw-attention-tag">★ 需要关注</span>
          <p v-if="result.note" class="draw-note-preview">{{ result.note }}</p>
          <small class="muted">{{ drawStatusLabel(result) }}</small>
          <div class="draw-result-actions">
            <el-button
              type="primary"
              :disabled="!active || result.status !== 'selected'"
              @click="openAnswer(undefined, result)"
              >记录回答</el-button
            >
            <el-button :disabled="!canEditDrawNote" @click="openDrawNote(result)"
              >标记 / 备注</el-button
            >
          </div>
        </article>
      </div>
      <template #footer
        ><el-button @click="drawOpen = false">返回课堂</el-button
        ><el-button
          v-if="canProject && !projection.active"
          :disabled="projectionBusy"
          @click="project"
          >先打开投屏</el-button
        ><el-button
          v-else-if="canProject && selectedResults[0]?.round_id === latestRoundId"
          type="primary"
          :disabled="projectionBusy || !latestRoundId"
          @click="
            publishRound(
              projection.publishedRoundId === latestRoundId ? null : (latestRoundId ?? null),
            )
          "
        >
          {{ projection.publishedRoundId === latestRoundId ? '隐藏抽答名单' : '展示本轮抽答' }}
        </el-button></template
      ></el-dialog
    >
    <el-dialog v-model="drawHistoryOpen" title="本节已抽学生" width="950">
      <div class="draw-history-heading">
        <p>共 {{ drawnStudentCount }} 位同学 · 已结束课堂仍可补充标记和备注</p>
        <small class="muted">标记和备注仅在教师端显示。</small>
      </div>
      <el-table :data="detail.draws" max-height="470" class="draw-history-table">
        <el-table-column label="学生" min-width="110">
          <template #default="{ row }"
            ><strong>{{ row.name }}</strong></template
          >
        </el-table-column>
        <el-table-column prop="seat_label" label="座位" width="85">
          <template #default="{ row }">{{ row.seat_label || '名单' }}</template>
        </el-table-column>
        <el-table-column label="回答记录" width="120">
          <template #default="{ row }">{{ drawStatusLabel(row) }}</template>
        </el-table-column>
        <el-table-column label="标记与备注" min-width="260">
          <template #default="{ row }">
            <span v-if="row.marked" class="draw-attention-tag">★ 需要关注</span>
            <span v-if="row.note" class="draw-history-note">{{ row.note }}</span>
            <span v-if="!row.marked && !row.note" class="muted">暂无备注</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="190">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="!canEditDrawNote" @click="openDrawNote(row)"
              >标记 / 备注</el-button
            >
            <el-button
              v-if="active && row.status === 'selected'"
              link
              type="primary"
              @click="
                drawHistoryOpen = false;
                openAnswer(undefined, row);
              "
              >记回答</el-button
            >
          </template>
        </el-table-column>
      </el-table>
      <template #footer><el-button @click="drawHistoryOpen = false">返回课堂</el-button></template>
    </el-dialog>
    <el-dialog
      v-model="drawNoteOpen"
      :title="`${drawNoteForm.name} · 抽答标记与备注`"
      width="620"
      :close-on-click-modal="!drawNoteSaving"
      :close-on-press-escape="!drawNoteSaving"
      :show-close="!drawNoteSaving"
    >
      <p class="muted draw-note-description">
        用于本节抽答的教师记录，标记和备注不会在学生投屏中显示。
      </p>
      <el-form label-position="top" :disabled="drawNoteSaving">
        <el-form-item label="标记"
          ><el-checkbox v-model="drawNoteForm.marked">需要关注</el-checkbox></el-form-item
        >
        <el-form-item label="备注事项（选填）">
          <el-input
            v-model="drawNoteForm.note"
            type="textarea"
            :rows="4"
            maxlength="1000"
            show-word-limit
            placeholder="例如：思路很好，下次鼓励完整表达；课后再讲解操作步骤。"
          />
        </el-form-item>
      </el-form>
      <div v-if="noteConflict" class="draw-note-conflict" role="alert">
        <strong>记录已有新版本，你正在编辑的内容已保留。</strong>
        <template v-if="noteRevisionReady && conflictingResult">
          <p>最新标记：{{ conflictingResult.marked ? '需要关注' : '未标记' }}</p>
          <p class="draw-conflicting-note">最新备注：{{ conflictingResult.note || '无备注' }}</p>
          <el-checkbox v-model="noteConflictConfirmed" :disabled="drawNoteSaving"
            >已核对最新内容，确认用本次编辑更新</el-checkbox
          >
        </template>
        <template v-else>
          <p>请先重新获取最新记录，再核对和保存。</p>
          <el-button :loading="drawNoteSaving" @click="reloadConflictingNote"
            >重新获取最新记录</el-button
          >
        </template>
      </div>
      <template #footer>
        <el-button :icon="History" :disabled="drawNoteSaving" @click="openNoteHistory"
          >查看标注历史</el-button
        >
        <el-button :disabled="drawNoteSaving" @click="drawNoteOpen = false">取消</el-button>
        <el-button
          type="primary"
          :loading="drawNoteSaving"
          :disabled="!canSaveDrawNote"
          @click="saveDrawNote"
          >{{ noteConflict ? '确认并保存' : '保存标记和备注' }}</el-button
        >
      </template>
    </el-dialog>
    <el-dialog
      v-model="drawNoteHistoryOpen"
      :title="`${drawNoteForm.name} · 标注历史`"
      width="640"
      class="draw-note-history-dialog"
    >
      <p class="muted draw-note-description">
        取消标记会解除座位提醒，之前发生的标注和备注仍会保留。
      </p>
      <div v-loading="drawNoteHistoryLoading" class="draw-note-history-content">
        <template v-if="drawNoteHistoryError">
          <p class="warning-text" role="alert">{{ drawNoteHistoryError }}</p>
          <el-button @click="openNoteHistory">重新加载历史</el-button>
        </template>
        <el-timeline v-else-if="drawNoteHistory.length">
          <el-timeline-item
            v-for="entry in drawNoteHistory"
            :key="entry.id"
            :timestamp="dateTime(entry.occurred_at)"
            placement="top"
            :color="entry.marked ? '#8a66b5' : '#94a3b8'"
          >
            <div class="draw-note-history-item">
              <strong>{{ noteHistoryLabel(entry) }}</strong>
              <small class="muted"
                >{{ entry.actor_name || '教师' }} · 第 {{ entry.revision }} 版</small
              >
              <p>{{ entry.note || '未填写备注' }}</p>
              <span class="draw-history-current-state">{{
                entry.marked ? '有课堂标记' : '无课堂标记'
              }}</span>
            </div>
          </el-timeline-item>
        </el-timeline>
        <EmptyState
          v-else-if="!drawNoteHistoryLoading"
          title="还没有标注记录"
          description="保存标记或备注后，可在这里查看变更历史。"
        />
      </div>
      <template #footer
        ><el-button @click="drawNoteHistoryOpen = false">返回备注</el-button></template
      >
    </el-dialog>
    <el-dialog v-model="answerOpen" title="记录学生回答" width="650"
      ><el-form label-position="top"
        ><el-form-item label="学生"
          ><el-select
            v-model="answerForm.lessonStudentId"
            filterable
            :disabled="!!answerForm.drawResultId || !!answerForm.behaviorId"
            ><el-option
              v-for="student in detail.students"
              :key="student.id"
              :value="student.id"
              :label="`${student.name} · ${student.seat?.seat_label || '名单'}`" /></el-select
        ></el-form-item>
        <div v-if="answerForm.behaviorId" class="notice">
          此回答将关联已选择的课堂事件。行为与答题结果仍独立保存。
        </div>
        <el-form-item label="题目简述（必填）"
          ><el-input v-model="answerForm.prompt" type="textarea" :rows="2" maxlength="2000"
        /></el-form-item>
        <div class="quick-template-row">
          <span>常用知识点</span
          ><el-button
            v-for="point in knowledgePointTemplates"
            :key="point"
            size="small"
            @click="answerForm.knowledgePoint = point"
            >{{ point }}</el-button
          >
        </div>
        <div class="form-pair">
          <el-form-item label="结果"
            ><el-select v-model="answerForm.result"
              ><el-option
                v-for="result in ['correct', 'partial', 'incorrect', 'no_answer', 'unclear']"
                :key="result"
                :value="result"
                :label="statusLabel(result)" /></el-select></el-form-item
          ><el-form-item label="知识点"
            ><el-input v-model="answerForm.knowledgePoint" maxlength="120"
          /></el-form-item>
        </div>
        <el-form-item label="回答简述（选填）"
          ><el-input v-model="answerForm.response" maxlength="2000" /></el-form-item
        ><el-form-item
          v-if="['incorrect', 'no_answer'].includes(answerForm.result)"
          label="订正任务（选填，留空使用默认内容）"
          ><div class="quick-template-row">
            <el-button
              v-for="template in correctionTemplates"
              :key="template.label"
              size="small"
              @click="answerForm.followupContent = template.text"
              >{{ template.label }}</el-button
            >
          </div>
          <el-input
            v-model="answerForm.followupContent"
            type="textarea"
            :rows="2"
            maxlength="2000"
          /><small>保存后生成待确认任务，老师确认后再执行。</small></el-form-item
        ></el-form
      ><template #footer
        ><el-button @click="answerOpen = false">取消</el-button
        ><el-button
          type="primary"
          :loading="busy"
          :disabled="!answerForm.lessonStudentId || !answerForm.prompt.trim()"
          @click="saveAnswer"
          >保存回答</el-button
        ></template
      ></el-dialog
    ><el-dialog v-model="behaviorOpen" title="记录课堂事件" width="580"
      ><p class="muted">选择快捷模板后，请核对并补充实际情况。表扬、纪律事件和答题结果独立记录。</p>
      <div class="quick-template-row">
        <el-button
          v-for="template in behaviorTemplates"
          :key="template.label"
          size="small"
          @click="
            behaviorForm.type = template.type;
            behaviorForm.description = template.text;
          "
          >{{ template.label }}</el-button
        >
      </div>
      <el-form label-position="top"
        ><el-form-item label="涉及学生（不选表示全班）"
          ><el-select v-model="behaviorForm.lessonStudentId" filterable clearable
            ><el-option
              v-for="student in detail.students"
              :key="student.id"
              :value="student.id"
              :label="student.name" /></el-select></el-form-item
        ><el-form-item label="类型"
          ><el-select v-model="behaviorForm.type"
            ><el-option
              v-for="type in [
                'talking',
                'disruption',
                'off_task',
                'device_misuse',
                'positive',
                'recovered',
                'other',
              ]"
              :key="type"
              :value="type"
              :label="statusLabel(type)" /></el-select></el-form-item
        ><el-form-item label="客观描述"
          ><el-input
            v-model="behaviorForm.description"
            type="textarea"
            :rows="4"
            maxlength="2000"
            placeholder="记录具体情况与提醒后的变化。" /></el-form-item></el-form
      ><template #footer
        ><el-button @click="behaviorOpen = false">取消</el-button
        ><el-button
          type="primary"
          :loading="busy"
          :disabled="!behaviorForm.description.trim()"
          @click="saveBehavior"
          >保存事件</el-button
        ></template
      ></el-dialog
    >
  </div>
  <EmptyState v-else title="正在载入课堂" />
</template>

<style scoped>
.classroom-reminder-legend {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 16px;
  color: #76549f;
  font-size: 12px;
  line-height: 1.6;
}
.draw-note-history-content {
  min-height: 160px;
  max-height: 440px;
  padding: 8px 12px 0 0;
  overflow: auto;
}
.draw-note-history-item {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 12px 15px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--surface);
}
.draw-note-history-item p {
  margin: 6px 0;
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.draw-history-current-state {
  color: #76549f;
  font-size: 12px;
}
.draw-rule {
  margin: 14px 0 8px;
  color: var(--brand);
  font-weight: 600;
}
.draw-retry-notice {
  margin: 10px 0 0;
  padding: 10px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 8px;
  color: var(--ink);
  font-size: 12px;
  line-height: 1.6;
}
.draw-summary {
  display: flex;
  align-items: flex-start;
  flex-direction: column;
  gap: 4px;
}
.draw-attention-tag {
  display: inline-block;
  padding: 3px 9px;
  border-radius: 8px;
  background: var(--brand-soft);
  color: var(--brand);
  font-size: 12px;
  font-weight: 600;
}
.draw-result-actions {
  display: flex;
  justify-content: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 14px;
}
.draw-result-actions .el-button + .el-button {
  margin-left: 0;
}
.draw-note-preview,
.draw-history-note {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.draw-note-preview {
  margin: 10px 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--muted);
}
.draw-history-heading {
  margin-bottom: 20px;
}
.draw-history-heading p {
  margin: 0 0 6px;
}
.draw-history-note {
  margin-top: 4px;
  font-size: 13px;
  line-height: 1.5;
}
.draw-note-description {
  margin: 0 0 20px;
  line-height: 1.6;
}
.draw-note-conflict {
  padding: 16px;
  background: var(--brand-soft);
  border: 1px solid var(--border);
  border-radius: 12px;
  line-height: 1.6;
}
.draw-note-conflict p {
  margin: 8px 0;
}
.draw-conflicting-note {
  max-height: 130px;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
</style>

<style scoped>
.live-panel {
  background: color-mix(in srgb, var(--el-color-primary) 7%, white);
  color: #284557;
  padding: 12px 16px;
  margin: 10px 0 18px;
  border-radius: 16px;
  font-size: 14px;
  line-height: 1.6;
  min-width: 0;
}
.live-row {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}
.live-row strong,
.live-list span {
  margin-right: auto;
}
.live-row button,
.live-row select {
  cursor: pointer;
  color: inherit;
  font: inherit;
  background: white;
  border: 1px solid #d2e2e5;
  border-radius: 10px;
  padding: 4px 11px;
}
.live-row button:disabled {
  opacity: 0.55;
  cursor: default;
}
.live-row button[aria-pressed='true'],
.live-row button:hover:not(:disabled) {
  background: #195f67;
  color: white;
}
.live-panel p {
  margin: 8px 0;
}
.live-panel summary {
  cursor: pointer;
  font-size: 13px;
}
.live-list {
  max-height: 160px;
  overflow: auto;
}
.live-list .live-row {
  background: #fff3da;
  padding: 6px 10px;
  border-radius: 12px;
  margin-bottom: 6px;
  color: #743c09;
}
.live-panel details .live-row {
  margin-top: 8px;
}
@media (max-width: 1366px) {
  .classroom-columns:has(.live-panel) {
    grid-template-columns: minmax(0, 1fr);
    align-items: start;
  }
  .live-row button {
    padding: 4px 8px;
  }
}
</style>
