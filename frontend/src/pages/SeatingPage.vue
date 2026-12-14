<script setup lang="ts">
import SeatTheater from '../components/SeatTheater.vue';
import {
  Armchair,
  Image as ImageIcon,
  Cloud,
  Upload,
  PanelRight,
  Hand,
  ScanLine,
  MousePointer2,
} from 'lucide-vue-next';
import { useSeatCloud, type Workspace } from '../seatCloud';
import { buildRules, type Rule } from '../seatRules';
import { Sparkles, Settings2, FileDown } from 'lucide-vue-next';
import { ElMessage, ElMessageBox } from 'element-plus';
import { onMounted, onBeforeUnmount, computed, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
  Undo2,
  Redo2,
  Maximize2,
  Minimize2,
  LockKeyhole,
  Shuffle,
  ArrowDownWideNarrow,
  PanelsTopLeft,
  PencilRuler,
} from 'lucide-vue-next';
import { appState, termClasses } from '../store';
import { request, runAction } from '../api';
import { dateString, statusLabel } from '../utils';
import type {
  Seating,
  LayoutItem,
  LayoutPreview,
  Lesson,
  LessonDetail,
  DrawResult,
} from '../types';
import PageHeading from '../components/PageHeading.vue';
import SeatCanvasViewport from '../components/SeatCanvasViewport.vue';
import EmptyState from '../components/EmptyState.vue';
import LayoutTemplateDialog from '../components/LayoutTemplateDialog.vue';
import SeatSearch from '../components/SeatSearch.vue';
import { layoutItemKey, seatAvailable } from '../layoutOperations';

const preview = ref<InstanceType<typeof SeatTheater>>();
const seatMode = ref(localStorage.getItem('qh-seat-display') || '精美');
watch(seatMode, (m) => localStorage.setItem('qh-seat-display', m));
const optionsOpen = ref(false),
  roomOpen = ref(false);
const pop = ref<{ x: number; y: number; item: LayoutItem } | null>(null);
const selection = computed(() =>
  area.value.length ? area.value : [selectedSeat.value].filter((k) => !!place(k)),
);
const lockedSelection = computed(
  () => selection.value.length > 0 && selection.value.every((k) => locks.value.includes(k)),
);
function toggleGroupLock() {
  const ids = selection.value;
  commit(
    snapshot().pairs,
    lockedSelection.value
      ? locks.value.filter((i) => !ids.includes(i))
      : Array.from(new Set([...locks.value, ...ids])),
  );
}
function removeAt(id: string) {
  if (!locks.value.includes(id)) commit(snapshot().pairs.filter((p) => p[1] !== id));
}
function big(e: MouseEvent) {
  if (
    !(e.target as HTMLElement).closest('button,.layout-object,.canvas-view-tools') &&
    !canvasView.value?.selectionTool
  )
    preview.value?.open();
}
const route = useRoute();
const router = useRouter();
const templateDialog = ref(false);
const canvasView = ref<InstanceType<typeof SeatCanvasViewport>>(),
  pendingStudent = ref(''),
  faultOpen = ref(false);
const faultForm = reactive({
  itemKey: '',
  revision: 0,
  status: 'fault',
  type: 'network',
  reason: '',
});
const faultTypes = [
  { value: 'mouse', label: '鼠标' },
  { value: 'keyboard', label: '键盘' },
  { value: 'network', label: '网络' },
  { value: 'display', label: '显示器' },
  { value: 'computer', label: '主机' },
  { value: 'other', label: '其他' },
];
const faultHistory = ref<
  {
    id: string;
    status: string;
    fault_type: string | null;
    reason: string | null;
    occurred_at: string;
    actor_name: string;
  }[]
>([]);
const classId = ref(''),
  roomId = ref(''),
  busy = ref(false),
  selectedSeat = ref(''),
  changed = ref(false),
  seating = ref<Seating>({
    layout: null,
    items: [],
    plan: null,
    assignments: [],
  });
const annotationDate = ref(dateString()),
  annotationLessons = ref<Lesson[]>([]),
  annotationLessonId = ref(''),
  annotationDetail = ref<LessonDetail | null>(null),
  annotationLoading = ref(false),
  annotationError = ref(''),
  annotationOpen = ref(false),
  inspectedAnnotation = ref<DrawResult | null>(null),
  annotationSaving = ref(false);
let annotationListSequence = 0,
  annotationDetailSequence = 0;
let faultHistorySequence = 0;
watch(
  () => [faultOpen.value, faultForm.itemKey, roomId.value],
  async () => {
    const sequence = ++faultHistorySequence;
    faultHistory.value = [];
    if (!faultOpen.value || !faultForm.itemKey) return;
    await runAction(async () => {
      const history = await request<typeof faultHistory.value>(
        `/rooms/${roomId.value}/devices/${encodeURIComponent(faultForm.itemKey)}/history`,
      );
      if (sequence === faultHistorySequence) faultHistory.value = history;
    });
  },
);
const labs = computed(() => appState.catalogs.rooms.filter((room) => room.kind === 'lab'));
const editorRoute = computed(() => ({
  path: '/layout',
  query: { roomId: roomId.value, classId: classId.value },
}));
const names = computed(() =>
  Object.fromEntries(
    seating.value.assignments.map((assignment) => [assignment.layout_item_id, assignment.name]),
  ),
);
const orderedAssignments = computed(() => {
  const rosterOrder = new Map(
    (seating.value.students || []).map((student, index) => [student.id, index]),
  );
  return [...seating.value.assignments].sort(
    (first, second) =>
      (rosterOrder.get(first.student_id) ?? Number.MAX_SAFE_INTEGER) -
      (rosterOrder.get(second.student_id) ?? Number.MAX_SAFE_INTEGER),
  );
});
const numbers = computed(() =>
  Object.fromEntries(
    seating.value.assignments.map((assignment) => [
      assignment.layout_item_id,
      assignment.student_no,
    ]),
  ),
);
const annotatedSeats = computed(() => {
  const markedStudents = new Map<string, DrawResult>();
  for (const result of annotationDetail.value?.draws || []) {
    if (!result.marked) continue;
    const student = annotationDetail.value?.students.find(
      (student) => student.id === result.lesson_student_id,
    );
    if (student) markedStudents.set(student.student_id, result);
  }
  return Object.fromEntries(
    seating.value.assignments.flatMap((assignment) => {
      const result = markedStudents.get(assignment.student_id);
      return result ? [[assignment.layout_item_id, result]] : [];
    }),
  ) as Record<string, DrawResult>;
});
const seatReminders = computed(() =>
  Object.fromEntries(
    Object.entries(annotatedSeats.value).map(([seatId, result]) => [seatId, result.note || '']),
  ),
);
function inspectAnnotation(item: LayoutItem) {
  const result = annotatedSeats.value[item.id || ''];
  if (!result || annotationSaving.value) return;
  inspectedAnnotation.value = result;
  annotationOpen.value = true;
}
function editAnnotation() {
  if (!annotationLessonId.value || !inspectedAnnotation.value) return;
  void router.push({
    path: `/classroom/${annotationLessonId.value}`,
    query: {
      drawResultId: inspectedAnnotation.value.id,
      studentId: inspectedAnnotation.value.lesson_student_id,
    },
  });
}
async function loadAnnotationDetail() {
  const sequence = ++annotationDetailSequence;
  const lessonId = annotationLessonId.value;
  annotationDetail.value = null;
  annotationError.value = '';
  if (!lessonId) {
    annotationLoading.value = false;
    return;
  }
  annotationLoading.value = true;
  try {
    const detail = await request<LessonDetail>(`/lessons/${lessonId}`);
    if (sequence !== annotationDetailSequence || lessonId !== annotationLessonId.value) return;
    annotationDetail.value = detail;
    if (inspectedAnnotation.value)
      inspectedAnnotation.value =
        detail.draws.find((result) => result.id === inspectedAnnotation.value?.id) || null;
  } catch (error) {
    if (sequence === annotationDetailSequence)
      annotationError.value = error instanceof Error ? error.message : '课堂标注读取失败';
  } finally {
    if (sequence === annotationDetailSequence) annotationLoading.value = false;
  }
}
async function loadAnnotationLessons(selectDefault = false) {
  const sequence = ++annotationListSequence;
  const currentClassId = classId.value;
  if (!currentClassId || !annotationDate.value) return;
  annotationError.value = '';
  try {
    const lessons = await request<Lesson[]>(
      `/lessons?start=${annotationDate.value}&end=${annotationDate.value}`,
    );
    if (sequence !== annotationListSequence || currentClassId !== classId.value) return;
    annotationLessons.value = lessons.filter(
      (lesson) =>
        lesson.class_id === currentClassId && ['in_progress', 'completed'].includes(lesson.status),
    );
    if (
      selectDefault ||
      !annotationLessons.value.some((lesson) => lesson.id === annotationLessonId.value)
    ) {
      const preferred =
        annotationLessons.value.find((lesson) => lesson.status === 'in_progress') ||
        annotationLessons.value[annotationLessons.value.length - 1];
      annotationLessonId.value = selectDefault ? preferred?.id || '' : '';
    }
    await loadAnnotationDetail();
  } catch (error) {
    if (sequence === annotationListSequence)
      annotationError.value = error instanceof Error ? error.message : '课堂标注列表读取失败';
  }
}
async function cancelAnnotation() {
  if (!inspectedAnnotation.value || !annotationLessonId.value || annotationSaving.value) return;
  const lessonId = annotationLessonId.value;
  const result = inspectedAnnotation.value;
  annotationSaving.value = true;
  const saved = await runAction(async () => {
    await request(`/lessons/${lessonId}/draw-results/${result.id}/note`, 'PUT', {
      marked: false,
      note: result.note,
      revision: result.revision,
    });
    if (annotationLessonId.value === lessonId) await loadAnnotationDetail();
  }, '标记已取消，历史记录继续保留');
  if (!saved && annotationLessonId.value === lessonId) await loadAnnotationDetail();
  annotationSaving.value = false;
}
const pendingStudents = computed(() =>
  (seating.value.students || []).filter(
    (student) =>
      !seating.value.assignments.some(
        (assignment) =>
          assignment.student_id === student.id &&
          seating.value.items.some(
            (item) => item.id === assignment.layout_item_id && seatAvailable(item),
          ),
      ),
  ),
);
function searchItem(item: LayoutItem) {
  selectedSeat.value = item.id || '';
  void canvasView.value?.focusItem(layoutItemKey(item));
}
function openFault() {
  const item =
    seating.value.items.find((item) => item.id === selectedSeat.value && item.kind === 'seat') ||
    seating.value.items.find((item) => item.kind === 'seat');
  if (!item) return;
  Object.assign(faultForm, {
    itemKey: item.item_key || item.itemKey,
    revision: item.device_revision || 0,
    status: item.fault_status === 'fault' ? 'normal' : 'fault',
    type: item.fault_type || 'network',
    reason: '',
  });
  faultOpen.value = true;
}
function chooseFaultDevice() {
  const item = seating.value.items.find(
    (item) => (item.item_key || item.itemKey) === faultForm.itemKey,
  );
  if (item)
    Object.assign(faultForm, {
      revision: item.device_revision || 0,
      status: item.fault_status === 'fault' ? 'normal' : 'fault',
      type: item.fault_type || 'network',
      reason: '',
    });
}
async function saveFault() {
  busy.value = true;
  try {
    await runAction(async () => {
      await request(
        `/rooms/${roomId.value}/devices/${encodeURIComponent(faultForm.itemKey)}/fault`,
        'PUT',
        faultForm,
      );
      faultOpen.value = false;
      await load();
    }, '机位状态已保存，故障机位会跳过排座');
  } finally {
    busy.value = false;
  }
}
watch(
  termClasses,
  (classes) => {
    if (classes.some((schoolClass) => schoolClass.id === classId.value)) return;
    classId.value =
      classes.find((schoolClass) => schoolClass.id === route.query.classId)?.id ||
      classes[0]?.id ||
      '';
  },
  { immediate: true },
);
watch(
  labs,
  (rooms) => {
    if (rooms.some((room) => room.id === roomId.value)) return;
    roomId.value = rooms.find((room) => room.id === route.query.roomId)?.id || rooms[0]?.id || '';
  },
  { immediate: true },
);
let loadSequence = 0;
async function load() {
  const sequence = ++loadSequence;
  cloud.detach();
  pop.value = null;
  loaded.value = false;
  seating.value = { layout: null, items: [], assignments: [], plan: null };
  panel.value = false;
  selectedSeat.value = '';
  pendingStudent.value = '';
  changed.value = false;
  if (!classId.value || !roomId.value) {
    seating.value = { layout: null, items: [], plan: null, assignments: [] };
    return;
  }
  await runAction(async () => {
    const result = await request<Seating>(
      `/classes/${classId.value}/seating?roomId=${roomId.value}`,
    );
    if (sequence === loadSequence) {
      seating.value = result;
      initDesk();
    }
  });
}

watch(
  [classId, roomId, annotationDate],
  () => {
    annotationListSequence++;
    annotationDetailSequence++;
    annotationLessons.value = [];
    annotationDetail.value = null;
    annotationLessonId.value = '';
    annotationOpen.value = false;
    inspectedAnnotation.value = null;
    void loadAnnotationLessons(true);
  },
  { immediate: true },
);
watch(annotationLessonId, () => {
  annotationOpen.value = false;
  inspectedAnnotation.value = null;
  void loadAnnotationDetail();
});
async function applyLayout(preview: LayoutPreview) {
  busy.value = true;
  try {
    await runAction(async () => {
      await request(`/classes/${classId.value}/seating/apply-template`, 'POST', {
        roomId: roomId.value,
        templateKey: preview.templateKey,
        rows: preview.rows,
        columns: preview.columns,
        mode: 'ordered',
      });
      templateDialog.value = false;
      await load();
    }, '布局已保存，已保留原有可用机位上的学生，其他学生已安排到空位。请检查并发布');
  } finally {
    busy.value = false;
  }
}
async function arrange(mode: 'ordered' | 'random' | 'manual') {
  if (!seating.value.layout || busy.value || pendingStudents.value.length) return false;
  busy.value = true;
  let saved = false;
  await runAction(async () => {
    if (base.pairs.length) {
      const title = '变更前 v' + (seating.value.plan?.version || 0);
      archive(title, base);
    }
    if (!(await cloud.sync())) throw new Error('请先完成排座设置同步，再保存座位');
    if (conflicts.value.length) throw new Error('请先处理排座规则冲突');
    const answer = await request<{ id: string }>(`/classes/${classId.value}/seating`, 'POST', {
      layoutId: seating.value.layout!.id,
      mode,
      assignments: seating.value.assignments.map((assignment) => ({
        studentId: assignment.student_id,
        seatId: assignment.layout_item_id,
      })),
    });

    await load();
    saved = loaded.value && String(seating.value.plan?.id) === String(answer.id);
    if (!saved) throw new Error('方案版本已变化，请重新核对');

    remember();
  }, '座位草稿已保存');
  busy.value = false;
  return saved;
}
type Pair = [string, string];
type Snap = { pairs: Pair[]; locks: string[] };
type Variant = { auto?: boolean; name: string; snap: Snap };
const locks = ref<string[]>([]),
  area = ref<string[]>([]),
  past = ref<Snap[]>([]),
  future = ref<Snap[]>([]);
const variants = ref<Variant[]>([]),
  chosen = ref(''),
  planName = ref(''),
  panel = ref(false),
  expanded = ref(false),
  hideList = ref(false);
const direction = ref('列优先'),
  corner = ref('左上'),
  filter = ref(''),
  recovered = ref(false);
const loaded = ref(false);
const roster = computed(() => seating.value.students || []);
const places = computed(() => seating.value.items.filter((i) => i.id && seatAvailable(i)));
const bySeat = (id: string) => seating.value.assignments.find((a) => a.layout_item_id === id);
const place = (id: string) => places.value.find((i) => i.id === id);
const key = computed(() =>
  ['qh-seat-v1', appState.user?.id, classId.value, roomId.value, seating.value.layout?.id].join(
    ':',
  ),
);
const snapshot = (): Snap => ({
  pairs: seating.value.assignments.map((a) => [a.student_id, a.layout_item_id]),
  locks: [...locks.value],
});
const rulesOpen = ref(false),
  rules = ref<Rule[]>([]),
  ruleKind = ref<Rule['kind']>('分开'),
  a = ref(''),
  b = ref('');
const engine = computed(() =>
  buildRules(
    places.value,
    rules.value,
    roster.value.map((s) => s.id),
  ),
);
const conflicts = computed(() => engine.value.conflicts(snapshot().pairs));
const problemSeats = computed(() =>
  snapshot()
    .pairs.filter(([s]) => conflicts.value.some((r) => r.a === s || r.b === s))
    .map((p) => p[1]),
);
const studentName = (id: string) => roster.value.find((s) => s.id === id)?.name || '已离班';
const relative = computed(() => ['同桌', '分开'].includes(ruleKind.value));
function describe(r: Rule) {
  return (
    studentName(r.a) +
    (r.b
      ? ' 与 ' + studentName(r.b) + (r.kind === '同桌' ? ' 必须相邻' : ' 不相邻')
      : r.kind === '前排'
        ? ' 坐前两排'
        : ' 限定在 ' + r.zone.length + ' 个机位内')
  );
}
function addRule() {
  if (!a.value || (relative.value && (!b.value || a.value === b.value)))
    return ElMessage.warning('请选择对应学生，双人规则需要两位不同的学生');
  if (ruleKind.value === '指定区域' && !area.value.length)
    return ElMessage.warning('先在座位图上按 Ctrl 多选机位');
  const r = {
    kind: ruleKind.value,
    a: a.value,
    b: relative.value ? b.value : '',
    zone: ruleKind.value === '指定区域' ? [...area.value] : [],
  };
  if (
    rules.value.some(
      (k) => k.kind === r.kind && ((k.a === r.a && k.b === r.b) || (k.a === r.b && k.b === r.a)),
    )
  )
    return ElMessage.warning('已添加相同规则');
  if (
    r.b &&
    rules.value.some(
      (k) => k.kind !== r.kind && ((k.a === r.a && k.b === r.b) || (k.a === r.b && k.b === r.a)),
    )
  )
    return ElMessage.warning('同一对学生不能同时要求相邻和分开');
  rules.value.push(r);
  remember();
  a.value = '';
  b.value = '';
}
function smart(fill = false, rotate = false) {
  const result = engine.value.solve(orderedSeats(), locks.value, snapshot().pairs, fill, rotate);
  if (typeof result === 'string') return ElMessage.warning(result);
  commit(result);
  rulesOpen.value = false;
  ElMessage.success('已生成预览，确认后再发布');
}
function archive(tag: string, snap = snapshot()) {
  if (!loaded.value || !seating.value.layout || !snap.pairs.length) return;
  const name = '历史 · ' + tag + ' ' + new Date().toLocaleString('zh-CN', { hour12: false });
  if (variants.value.some((v) => v.name === name)) return;
  variants.value.unshift({ name, snap, auto: true });
  let n = 0;
  variants.value = variants.value.filter((v) => !v.auto || ++n <= 15);
  remember();
}
const labelAt = (pairs: Pair[], id: string) =>
  place(pairs.find((p) => p[0] === id)?.[1] || '')?.label || '待安排';
const roomTitle = computed(() =>
  [
    termClasses.value.find((c) => c.id === classId.value)?.name,
    labs.value.find((r) => r.id === roomId.value)?.name,
  ]
    .filter(Boolean)
    .join(' · '),
);

let base: Snap = { pairs: [], locks: [] };

function acceptCloud(data: Workspace) {
  variants.value = data.variants;
  rules.value = data.rules.filter(
    (r) =>
      roster.value.some((s) => s.id === r.a) && (!r.b || roster.value.some((s) => s.id === r.b)),
  );
  locks.value = data.locks.filter((id) => !!place(id));
  base.locks = [...locks.value];
  if (chosen.value && !variants.value.some((v) => v.name === chosen.value)) chosen.value = '';
}
const cloud = useSeatCloud(acceptCloud);
const migration = cloud.migration;
onMounted(() => {
  if (appState.user) void cloud.migrate(appState.user.id);
});
const {
  message: syncMessage,
  conflict: syncConflict,
  offline: syncOffline,
  detail: syncDetail,
} = cloud;
function remember() {
  if (!loaded.value || !seating.value.layout || !appState.user) return;
  cloud.change({
    plan: seating.value.plan?.id || '',
    draft: changed.value ? snapshot() : null,
    locks: locks.value,
    variants: variants.value,
    rules: rules.value,
  });
}
function clean(pairs: Pair[]) {
  const used = new Set<string>(),
    people = new Set<string>();
  return pairs.flatMap(([sid, id]) => {
    const s = roster.value.find((r) => r.id === sid);
    if (!s || !place(id) || used.has(id) || people.has(sid)) return [];
    used.add(id);
    people.add(sid);
    return [{ student_id: sid, layout_item_id: id, name: s.name, student_no: s.student_no }];
  });
}
function resetChoice() {
  selectedSeat.value = '';
  pendingStudent.value = '';
}
function restore(s: Snap) {
  seating.value.assignments = clean(s.pairs);
  locks.value = s.locks.filter((id) => !!place(id));
  resetChoice();
  changed.value = JSON.stringify(snapshot().pairs) !== JSON.stringify(base.pairs);
  remember();
}
function initDesk() {
  past.value = [];
  future.value = [];
  area.value = [];
  locks.value = [];
  variants.value = [];
  rules.value = [];
  rulesOpen.value = false;
  a.value = '';
  b.value = '';
  chosen.value = '';
  recovered.value = false;
  filter.value = '';
  loaded.value = true;
  const orig = snapshot();
  seating.value.assignments = clean(orig.pairs);
  base = snapshot();
  if (!seating.value.layout) return;

  if (!appState.user) return;
  const data = cloud.open(
    key.value,
    '/classes/' +
      classId.value +
      '/seating/workspace/' +
      roomId.value +
      '/' +
      seating.value.layout.id +
      '?account=' +
      appState.user.id,
  );
  acceptCloud(data);
  if (data.plan === (seating.value.plan?.id || '') && data.draft) {
    past.value = [snapshot()];
    seating.value.assignments = clean(data.draft.pairs);
    changed.value = JSON.stringify(snapshot().pairs) !== JSON.stringify(base.pairs);
    recovered.value = true;
  }
  void cloud.sync();
}
function commit(pairs: Pair[], pins = locks.value) {
  if (busy.value || !loaded.value) return;
  const before = snapshot();
  if (JSON.stringify(before) === JSON.stringify({ pairs, locks: pins })) return;
  past.value = [...past.value.slice(-49), before];
  future.value = [];
  recovered.value = false;
  restore({ pairs, locks: pins });
}
function historyStep(redo = false) {
  if (busy.value) return;
  const from = redo ? future : past,
    to = redo ? past : future;
  const s = from.value.pop();
  if (!s) return;
  to.value.push(snapshot());
  restore(s);
  recovered.value = false;
}
function hotkey(e: KeyboardEvent) {
  if (
    (e.target as HTMLElement)?.closest('input,textarea,[contenteditable=true]') ||
    faultOpen.value ||
    annotationOpen.value ||
    templateDialog.value ||
    rulesOpen.value ||
    panel.value
  )
    return;
  if (e.key === 'Escape' && pop.value) {
    pop.value = null;
    return;
  }
  if (optionsOpen.value || roomOpen.value || preview.value?.shown) return;
  if (e.key === 'Escape') {
    expanded.value = false;
    resetChoice();
    area.value = [];
  }
  if (e.key.toLowerCase() === 'l' && selection.value.length) {
    toggleGroupLock();
    return;
  }
  if (!(e.ctrlKey || e.metaKey) || !['z', 'y'].includes(e.key.toLowerCase())) return;
  e.preventDefault();
  historyStep(e.shiftKey || e.key.toLowerCase() === 'y');
}
onMounted(() => window.addEventListener('keydown', hotkey));
onBeforeUnmount(() => window.removeEventListener('keydown', hotkey));
function toggle(id: string) {
  if (!place(id)) return;
  commit(
    snapshot().pairs,
    locks.value.includes(id) ? locks.value.filter((k) => k !== id) : [...locks.value, id],
  );
}
function assign(sid: string, id: string) {
  if (!place(id)) return;
  const pairs = snapshot().pairs,
    src = pairs.find((p) => p[0] === sid),
    dest = pairs.find((p) => p[1] === id);
  if (locks.value.includes(id) || (src && locks.value.includes(src[1])))
    return ElMessage.warning('请先解锁机位');
  if (dest && !src) return ElMessage.warning('请为待安排学生选择空位');
  if (dest && src) dest[1] = src[1];
  if (src) src[1] = id;
  else pairs.push([sid, id]);
  commit(pairs);
  resetChoice();
}
function select(item: LayoutItem) {
  const id = item.id;
  if (!id || !place(id) || busy.value) return;
  if (pendingStudent.value) {
    assign(pendingStudent.value, id);
    return;
  }
  const prev = selectedSeat.value;
  if (!prev) {
    selectedSeat.value = id;
    return;
  }
  resetChoice();
  if (prev === id) return;
  const a = bySeat(prev),
    b = bySeat(id);
  if (a) assign(a.student_id, id);
  else if (b) assign(b.student_id, prev);
}
function orderedSeats() {
  const column = direction.value === '列优先',
    snake = direction.value === '蛇形';
  const x = (s: LayoutItem) => Number(s.x) * (corner.value.startsWith('右') ? -1 : 1);
  const y = (s: LayoutItem) => Number(s.y) * (corner.value.endsWith('下') ? -1 : 1);
  const major = column ? x : y,
    minor = column ? y : x;
  const lines = new Map<number, string[]>();
  for (const i of [...places.value].sort((a, b) => major(a) - major(b) || minor(a) - minor(b))) {
    const k = major(i);
    if (!lines.has(k)) lines.set(k, []);
    lines.get(k)!.push(i.id!);
  }
  return Array.from(lines.values()).flatMap((row, i) => (snake && i % 2 ? row.reverse() : row));
}
function generate(mode: string) {
  optionsOpen.value = false;
  if (mode === '补空位') return smart(true);
  const ids = orderedSeats().filter((id) => !locks.value.includes(id));
  const pairs = snapshot().pairs;
  if (mode === '局部随机' || mode === '轮换') {
    const targets = ids.filter(
      (id) => (!area.value.length || area.value.includes(id)) && bySeat(id),
    );
    if (targets.length < 2 || (mode === '局部随机' && !area.value.length))
      return ElMessage.warning('按住 Ctrl 选中至少两个未锁定的学生座位');
    const students = targets.map((id) => bySeat(id)!.student_id);
    if (mode === '轮换') students.unshift(students.pop()!);
    else shuffle(students);
    commit(
      pairs.map(([sid, id]) => [targets.includes(id) ? students[targets.indexOf(id)] : sid, id]),
    );
    return;
  }
  const keep = mode === '补空位' ? pairs : pairs.filter((p) => locks.value.includes(p[1]));
  const free = ids.filter((id) => !keep.some((p) => p[1] === id));
  const people = roster.value.filter((s) => !keep.some((p) => p[0] === s.id));
  if (free.length < people.length)
    return ElMessage.warning(
      '还缺 ' + (people.length - free.length) + ' 个可用机位，请检查故障或预留空位',
    );
  if (mode === '随机') shuffle(people);
  commit([...keep, ...people.map((s, i): Pair => [s.id, free[i]])]);
}
function shuffle<T>(list: T[]) {
  for (let i = list.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [list[i], list[j]] = [list[j], list[i]];
  }
}
function saveVariant() {
  const name = planName.value.trim();
  if (!name || variants.value.some((v) => v.name === name))
    return ElMessage.warning('请填写不重复的方案名称');
  variants.value.push({ name, snap: snapshot() });
  chosen.value = name;
  planName.value = '';
  remember();
}
const variant = computed(() => variants.value.find((v) => v.name === chosen.value));
const diff = computed(() =>
  roster.value.filter(
    (s) =>
      variant.value?.snap.pairs.find((p) => p[0] === s.id)?.[1] !==
      seating.value.assignments.find((a) => a.student_id === s.id)?.layout_item_id,
  ),
);
function useVariant() {
  const v = variant.value;
  if (!v) return;
  const pairs = clean(v.snap.pairs);
  if (pairs.length !== v.snap.pairs.length)
    return ElMessage.warning('机位或名单已变化，不能完整恢复此方案');
  commit(
    v.snap.pairs,
    v.snap.locks.filter((id) => place(id)),
  );
  panel.value = false;
}
const ghost = ref({ text: '', x: 0, y: 0 });
let cleanup: (() => void) | undefined;
onBeforeUnmount(() => cleanup?.());
function press(e: PointerEvent, student = '') {
  const t = e.target as HTMLElement;
  if (!student && canvasView.value?.selectionTool) return;
  if (e.button !== 0 || busy.value || t.closest('.seat-reminder-control,.hand-tool')) return;
  const el = t.closest<HTMLElement>('[data-seat-key]'),
    id = el?.dataset.seatKey || '';
  if (!student && !place(id)) return;
  if (!student) e.preventDefault();
  e.stopPropagation();
  if (!student && (e.ctrlKey || e.metaKey || e.shiftKey)) {
    area.value = area.value.includes(id) ? area.value.filter((k) => k !== id) : [...area.value, id];
    resetChoice();
    return;
  }
  const sid = student || bySeat(id)?.student_id;
  const start = key.value;
  let dragging = false,
    hover: HTMLElement | null = null;
  cleanup?.();
  const move = (p: PointerEvent) => {
    if (
      p.pointerId !== e.pointerId ||
      !sid ||
      (Math.hypot(p.clientX - e.clientX, p.clientY - e.clientY) < 6 && !dragging)
    )
      return;
    dragging = true;
    ghost.value = {
      text: roster.value.find((r) => r.id === sid)?.name || '',
      x: p.clientX,
      y: p.clientY,
    };
    hover?.classList.remove('seat-hover');
    hover =
      document
        .elementFromPoint(p.clientX, p.clientY)
        ?.closest<HTMLElement>('.seat-desk [data-seat-key]') || null;
    hover?.classList.add('seat-hover');
  };
  const up = (p: PointerEvent) => {
    if (p.pointerId !== e.pointerId) return;
    cleanup?.();
    if (start !== key.value || busy.value) return;
    if (!dragging) {
      if (student) {
        resetChoice();
        const seat = seating.value.assignments.find((a) => a.student_id === student);
        if (seat && place(seat.layout_item_id)) searchItem(place(seat.layout_item_id)!);
        else pendingStudent.value = student;
      } else if (place(id)) select(place(id)!);
      return;
    }
    const target = document.elementFromPoint(p.clientX, p.clientY);
    const dest = target?.closest<HTMLElement>('.seat-desk [data-seat-key]')?.dataset.seatKey;
    if (dest && sid) assign(sid, dest);
    else if (target?.closest('.seat-roster') && !student && !locks.value.includes(id))
      commit(snapshot().pairs.filter((a) => a[1] !== id));
  };
  const cancel = () => cleanup?.();
  cleanup = () => {
    hover?.classList.remove('seat-hover');
    ghost.value.text = '';
    window.removeEventListener('pointermove', move);
    window.removeEventListener('pointerup', up);
    window.removeEventListener('pointercancel', cancel);
    window.removeEventListener('blur', cancel);
    cleanup = undefined;
  };
  window.addEventListener('pointermove', move);
  window.addEventListener('pointerup', up);
  window.addEventListener('pointercancel', cancel);
  window.addEventListener('blur', cancel);
}
function menu(e: MouseEvent) {
  const id = (e.target as HTMLElement).closest<HTMLElement>('[data-seat-key]')?.dataset.seatKey;
  const item = seating.value.items.find((i) => i.id === id && i.kind === 'seat');
  if (id && item && !busy.value) {
    e.preventDefault();
    pop.value = {
      item,
      x: Math.max(4, Math.min(e.clientX, innerWidth - 215)),
      y: Math.max(4, Math.min(e.clientY, innerHeight - 306)),
    };
  }
}
async function deleteVariant() {
  const v = variant.value;
  if (!v) return;
  if (
    !(await ElMessageBox.confirm(
      '从当前账号的所有设备删除方案「' + v.name + '」？',
      '删除备选方案',
    ).then(
      () => true,
      () => false,
    ))
  )
    return;
  variants.value = variants.value.filter((item) => item !== v);
  chosen.value = '';
  remember();
}
function printPlan() {
  panel.value = false;
  setTimeout(() => window.print(), 350);
}
async function exportCsv(excel = false) {
  const rows = [
    ['班内序号', '姓名', '机位', '电脑编号'],
    ...roster.value.map((s) => {
      const seat = place(
        seating.value.assignments.find((a) => a.student_id === s.id)?.layout_item_id || '',
      );
      return [
        s.class_number,
        s.name,
        seat?.label || '待安排',
        seat?.device_code || seat?.deviceCode || '',
      ];
    }),
  ];
  if (excel) {
    const { sheet } = await import('../seatSheet');
    const link = document.createElement('a');
    link.href = URL.createObjectURL(await sheet(rows));
    link.download = roomTitle.value + '座位名单.xlsx';
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 3000);
    return;
  }
  const csv = rows
    .map((r) =>
      r
        .map((x) => {
          let t = String(x ?? '');
          if (/^\s*[=+@-]/.test(t)) t = "'" + t;
          return '"' + t.replaceAll('"', '""') + '"';
        })
        .join(','),
    )
    .join('\r\n');
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob(['\ufeff', csv], { type: 'text/csv;charset=utf-8' }));
  a.download = '座位名单.csv';
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}

async function publish() {
  if (conflicts.value.length) {
    rulesOpen.value = true;
    return;
  }
  if (busy.value || !loaded.value) return;
  if (!pendingStudents.value.length) {
    const confirmed = await ElMessageBox.confirm(
      '将为 ' + roster.value.length + ' 位学生发布座位，仅新课堂使用本次方案，已开课的座位不变。',
      '确认发布',
      { confirmButtonText: '确认发布', cancelButtonText: '继续调整' },
    ).then(
      () => true,
      () => false,
    );
    if (!confirmed) return;
  }
  if (pendingStudents.value.length) {
    await runAction(async () => {
      throw new Error('请先为所有待安排学生选择可用机位');
    });
    return;
  }
  if (changed.value) {
    if (!(await arrange('manual'))) return;
  }
  if (!seating.value.plan) return;
  busy.value = true;
  await runAction(async () => {
    if (!(await cloud.sync()) || conflicts.value.length)
      throw new Error('请先完成同步并处理规则冲突');
    const issuingVersion = seating.value.plan!.version;
    await request(`/seating/${seating.value.plan!.id}/publish`, 'POST');
    archive('发布 v' + issuingVersion);
    await cloud.sync();
    await load();
  }, '座位方案已发布');
  busy.value = false;
}
watch([classId, roomId], load, { immediate: true });
</script>
<template>
  <div class="seat-desk qh-desk" :data-mode="seatMode" :class="{ expanded, hideList }">
    <div class="qh-editor-head">
      <h1><Armchair :size="24" />座位编排</h1>
      <el-select v-model="classId" aria-label="班级" :disabled="busy || templateDialog"
        ><el-option v-for="c in termClasses" :key="c.id" :label="c.name" :value="c.id"
      /></el-select>
      <el-select v-model="roomId" aria-label="机房" :disabled="busy || templateDialog"
        ><el-option v-for="r in labs" :key="r.id" :label="r.name" :value="r.id"
      /></el-select>
      <button
        v-if="seating.layout"
        class="qh-sync"
        :class="{ failed: syncOffline }"
        @click="cloud.sync()"
        title="同步当前账号的排座设置"
      >
        <Cloud :size="17" />{{ syncMessage }}
      </button>
      <div class="qh-head-actions">
        <el-button
          v-if="changed"
          :disabled="!!pendingStudents.length"
          :loading="busy"
          @click="arrange('manual')"
          >保存云端草稿</el-button
        >
        <el-button
          type="primary"
          plain
          :icon="ImageIcon"
          :disabled="!seating.layout"
          @click="preview?.open()"
          >预览大图</el-button
        >
        <el-button
          type="primary"
          :icon="Upload"
          :disabled="
            !!pendingStudents.length ||
            (!seating.plan && !changed) ||
            (seating.plan?.status === 'published' && !changed)
          "
          :loading="busy"
          @click="publish"
          >发布方案</el-button
        >
      </div>
    </div>
    <SeatTheater
      v-if="seating.layout"
      ref="preview"
      :title="roomTitle"
      :items="seating.items"
      :pins="locks"
      :names="names"
      :numbers="numbers"
      :view-key="key"
    />

    <small v-if="migration" class="muted" role="status">{{ migration }}</small>
    <div v-if="syncConflict" class="sync-warning" role="alert">
      <b>其他设备有不同的排座设置</b>
      <p>{{ syncDetail }}</p>
      <el-button @click="cloud.resolve('cloud')">备份本机并使用云端</el-button
      ><el-button type="primary" @click="cloud.resolve('merge')">合并两端数据</el-button>
    </div>
    <div class="qh-editbar">
      <el-button
        :disabled="!seating.layout || busy"
        :icon="Sparkles"
        type="primary"
        plain
        @click="smart()"
        >智能重排</el-button
      >
      <el-button :disabled="!seating.layout || busy" :icon="Settings2" @click="rulesOpen = true"
        >排座规则 {{ rules.length || '' }}</el-button
      >
      <el-button
        :disabled="!seating.layout || busy"
        :icon="ArrowDownWideNarrow"
        @click="optionsOpen = true"
        >更多编排</el-button
      >
      <el-button :disabled="!seating.layout || busy" :icon="FileDown" @click="panel = true"
        >方案与导出</el-button
      >
      <el-button @click="roomOpen = true" :icon="PanelsTopLeft">机房与标注</el-button>
      <div class="qh-right">
        <button :title="hideList ? '显示名单' : '收起名单'" @click="hideList = !hideList">
          <PanelRight :size="16" />{{ hideList ? '显示名单' : '收起名单' }}
        </button>
        <button @click="expanded = !expanded">
          <Minimize2 v-if="expanded" :size="16" /><Maximize2 v-else :size="16" />{{
            expanded ? '退出专注' : '专注模式'
          }}
        </button>
      </div>
    </div>
    <el-drawer v-model="optionsOpen" append-to-body size="min(410px,95vw)" title="编排方式">
      <p>按班内序号排列，自动跳过故障和锁定机位。所有调整先预览，再发布。</p>

      <div class="desk-tools">
        <el-select v-model="direction" aria-label="方向" style="width: 110px"
          ><el-option v-for="o in ['列优先', '行优先', '蛇形']" :key="o" :value="o"
        /></el-select>
        <el-select v-model="corner" aria-label="起点" style="width: 94px"
          ><el-option v-for="o in ['左上', '右上', '左下', '右下']" :key="o" :value="o"
        /></el-select>
        <el-button type="primary" plain :icon="ArrowDownWideNarrow" @click="generate('顺序')"
          >按班号排座</el-button
        >
        <el-button :icon="Shuffle" @click="generate('随机')">全班随机</el-button>
        <el-button @click="generate('补空位')" :disabled="!pendingStudents.length"
          >自动补位</el-button
        >
        <el-button @click="generate('轮换')">{{ area.length ? '选区' : '全班' }}轮换</el-button>
        <el-button v-if="area.length" @click="generate('局部随机')">局部随机</el-button>
        <el-button v-if="area.length" @click="area = []">清除选区 ({{ area.length }})</el-button>
        <el-button :icon="LockKeyhole" :disabled="!selectedSeat" @click="toggle(selectedSeat)"
          >{{ locks.includes(selectedSeat) ? '解锁' : '锁定' }}机位</el-button
        >
      </div> </el-drawer
    ><el-alert
      v-if="conflicts.length"
      :closable="false"
      type="warning"
      show-icon
      :title="conflicts.length + ' 条规则冲突：' + describe(conflicts[0])"
      ><el-button link @click="rulesOpen = true">查看并处理</el-button></el-alert
    >
    <el-drawer v-model="roomOpen" title="机房与课堂标注" size="min(490px,95vw)" append-to-body>
      <div class="panel seating-layout-bar">
        <div>
          <strong>机房布局</strong>
          <span class="muted">{{
            seating.layout
              ? `布局 v${seating.layout.version} · ${seating.items.filter(seatAvailable).length} 个可用机位`
              : '还没有布局，请先选择一种布局方式'
          }}</span>
        </div>
        <div v-if="appState.user?.role === 'admin'" class="toolbar">
          <el-button
            type="primary"
            plain
            :icon="PanelsTopLeft"
            :disabled="!classId || !roomId || busy || changed"
            @click="
              roomOpen = false;
              templateDialog = true;
            "
            >选择布局方式</el-button
          >
          <router-link :to="editorRoute"
            ><el-button :icon="PencilRuler" :disabled="!roomId || busy"
              >自由编辑布局</el-button
            ></router-link
          >
        </div>
        <span v-else class="muted">需要调整布局时，请联系管理员。</span>
        <el-button
          :disabled="!seating.layout || busy || changed"
          @click="
            roomOpen = false;
            openFault();
          "
          >故障与修复</el-button
        >
      </div>
      <div class="panel annotation-controls">
        <strong>课堂标注</strong>
        <el-date-picker
          v-model="annotationDate"
          value-format="YYYY-MM-DD"
          :clearable="false"
          :disabled="annotationSaving"
          aria-label="标注课次日期"
        />
        <el-select
          v-model="annotationLessonId"
          :disabled="annotationSaving"
          placeholder="选择标注课次"
          aria-label="标注课次"
        >
          <el-option label="不显示标注" value="" />
          <el-option
            v-for="lesson in annotationLessons"
            :key="lesson.id"
            :value="lesson.id"
            :label="`${lesson.course_name} · ${lesson.period_label || '临时课堂'} · ${statusLabel(lesson.status)}`"
          />
        </el-select>
        <el-button
          :loading="annotationLoading"
          :disabled="annotationSaving"
          @click="loadAnnotationLessons()"
          >刷新标注</el-button
        >
        <router-link to="/records?tab=notes"
          ><el-button link type="primary">今日标注</el-button></router-link
        >
        <small class="muted">紫色旗帜为所选课次的教师提醒，点击旗帜查看；标记跟随学生。</small>
        <span v-if="annotationError" class="warning-text" role="alert">{{ annotationError }}</span>
      </div>
    </el-drawer>
    <div class="editor-columns seat-columns">
      <section class="panel qh-stage">
        <div class="qh-map-header">
          <SeatSearch
            :items="seating.items"
            :names="names"
            :numbers="numbers"
            @select="searchItem"
          />
          <div class="qh-modes">
            <button
              v-for="m in ['精美', '极简', '大字']"
              :key="m"
              :aria-pressed="seatMode === m"
              @click="seatMode = m"
            >
              {{ m }}
            </button>
          </div>
        </div>
        <div class="qh-rail" v-if="seating.layout">
          <button
            title="点选与拖动学生"
            :aria-pressed="!canvasView?.handTool && !canvasView?.selectionTool"
            @click="canvasView?.tool('select')"
          >
            <MousePointer2 />选择
          </button>
          <button
            title="平移画布"
            :aria-pressed="canvasView?.handTool"
            @click="canvasView?.tool('hand')"
          >
            <Hand />移动
          </button>
          <button
            title="拖动框选多个机位"
            :aria-pressed="canvasView?.selectionTool"
            @click="canvasView?.tool('box')"
          >
            <ScanLine />框选
          </button>
          <button
            title="锁定或解锁所选机位"
            :disabled="!selectedSeat && !area.length"
            @click="toggleGroupLock"
          >
            <LockKeyhole />{{ lockedSelection ? '解锁' : '锁定' }}
          </button>
          <button title="撤销 Ctrl+Z" :disabled="busy || !past.length" @click="historyStep()">
            <Undo2 />撤销
          </button>
          <button title="重做 Ctrl+Y" :disabled="busy || !future.length" @click="historyStep(true)">
            <Redo2 />重做
          </button>
        </div>
        <div class="qh-area" v-if="area.length">
          <b>{{ area.length }} 座</b><button @click="generate('局部随机')">局部随机</button
          ><button @click="generate('轮换')">轮换</button
          ><button
            @click="
              area = [];
              canvasView?.tool('select');
            "
          >
            取消
          </button>
        </div>

        <p v-if="pendingStudent" class="notice">
          正在安排
          {{
            roster.find((student) => student.id === pendingStudent)?.name
          }}，请点击目标机位。<el-button link @click="pendingStudent = ''">取消</el-button>
        </p>
        <div
          class="qh-viewport"
          @dblclick="big"
          @pointerdown.capture="press($event)"
          @contextmenu="menu"
        >
          <SeatCanvasViewport
            ref="canvasView"
            v-if="seating.layout"
            :width="Number(seating.layout.width)"
            :height="Number(seating.layout.height)"
            :items="seating.items"
            :names="names"
            :reminders="seatReminders"
            :selected="selectedSeat"
            :selected-keys="area"
            :pins="locks"
            :problems="problemSeats"
            :view-key="`${classId}:${roomId}:${seating.layout.id}`"
            @select-many="
              (ids) => {
                resetChoice();
                area = ids.filter((i) => place(i));
              }
            "
            @select="select"
            @reminder="inspectAnnotation"
          /><EmptyState
            v-else
            title="请先创建机房布局"
            description="在布局编辑器中设置座位、讲台和通道。"
            ><router-link v-if="appState.user?.role === 'admin'" :to="editorRoute"
              ><el-button type="primary">打开布局编辑器</el-button></router-link
            ></EmptyState
          >
        </div>
        <div class="canvas-footer">
          <b>{{
            seating.plan
              ? 'v' +
                seating.plan.version +
                (seating.plan.status === 'published' ? ' 已发布' : ' 草稿')
              : '暂无方案'
          }}</b>
          <span>{{
            recovered
              ? '已恢复本机草稿，可撤销'
              : changed
                ? '预览中 · 尚未保存到云端'
                : selectedSeat
                  ? '再选择一个座位进行交换'
                  : '拖动或点选换座 · 右键菜单 · L 锁定'
          }}</span
          ><span
            >{{ seating.assignments.length }} 人已排 / {{ roster.length }} 人 · 空位
            {{ places.length - seating.assignments.length }} · 锁定 {{ locks.length }}</span
          >
        </div>
      </section>
      <aside v-if="!hideList" class="panel seat-roster">
        <div class="panel-heading">
          <h2>学生名单</h2>
          <span class="small-tag">待排 {{ pendingStudents.length }}</span>
        </div>
        <el-input v-model="filter" clearable placeholder="姓名或班内序号" />
        <div class="people">
          <button
            class="person"
            v-for="st in [
              ...pendingStudents,
              ...roster.filter((s) => !pendingStudents.includes(s)),
            ].filter((s) => (s.name + ' ' + s.class_number).includes(filter.trim()))"
            :key="st.id"
            :class="{ waiting: pendingStudents.includes(st), active: pendingStudent === st.id }"
            @pointerdown="press($event, st.id)"
            @keydown.enter.prevent="pendingStudent = st.id"
          >
            <span>{{ st.class_number || '—' }}</span
            ><b>{{ st.name }}</b
            ><small>{{
              place(seating.assignments.find((a) => a.student_id === st.id)?.layout_item_id || '')
                ?.label || '待安排'
            }}</small>
          </button>
        </div>
        <small class="muted">拖到机位安排，拖回名单移出。规则、锁定与方案随账号同步。</small>
      </aside>
    </div>
    <div
      v-if="ghost.text"
      class="drag-label"
      :style="{ left: ghost.x + 12 + 'px', top: ghost.y + 10 + 'px' }"
    >
      {{ ghost.text }}
    </div>
    <Teleport to="body"
      ><div
        v-if="pop"
        class="qh-menu-cover"
        @pointerdown.self="pop = null"
        @contextmenu.prevent="pop = null"
      >
        <div class="qh-menu" :style="{ left: pop.x + 'px', top: pop.y + 'px' }" @click="pop = null">
          <b>{{ pop.item.label }} · {{ names[pop.item.id!] || '空位' }}</b>
          <button :disabled="!place(pop.item.id!)" @click="toggle(pop.item.id!)">
            {{ locks.includes(pop.item.id!) ? '解锁' : '锁定' }}机位
          </button>
          <button
            :disabled="!place(pop.item.id!) || locks.includes(pop.item.id!)"
            @click="
              resetChoice();
              selectedSeat = pop.item.id!;
            "
          >
            选择目标换座
          </button>
          <button
            :disabled="!names[pop.item.id!] || locks.includes(pop.item.id!)"
            @click="removeAt(pop.item.id!)"
          >
            移回待安排
          </button>
          <button
            @click="
              a = bySeat(pop.item.id!)?.student_id || '';
              rulesOpen = true;
            "
          >
            设置排座规则
          </button>
          <button
            v-if="seatReminders[pop.item.id!] !== undefined"
            @click="inspectAnnotation(pop.item)"
          >
            查看课堂标注
          </button>
          <button
            :disabled="changed || busy"
            @click="
              selectedSeat = pop.item.id!;
              openFault();
            "
          >
            故障与修复
          </button>
        </div>
      </div></Teleport
    >
    <el-drawer v-model="rulesOpen" title="智能排座规则" size="min(610px,94vw)" append-to-body>
      <p>
        规则随账号同步。智能重排保留锁定座位，尽量少换人；自动补位不动已排学生。按规则轮换优先换到不同的可用机位，仍保留锁定与同桌等约束。
      </p>
      <el-radio-group v-model="ruleKind">
        <el-radio-button v-for="k in ['分开', '同桌', '前排', '指定区域']" :key="k" :value="k">{{
          k === '同桌' ? '必须相邻' : k === '分开' ? '不相邻' : k === '前排' ? '前两排' : k
        }}</el-radio-button></el-radio-group
      >
      <p class="muted">
        {{
          relative
            ? '相邻指左右紧邻的机位，隔通道不算。'
            : ruleKind === '前排'
              ? '按画布从上到下取前两排。'
              : '关闭弹窗后按 Ctrl 多选机位，再回来添加。已选 ' + area.length + ' 个。'
        }}
      </p>
      <div style="display: flex; gap: 8px">
        <el-select v-model="a" filterable placeholder="选择学生"
          ><el-option
            v-for="s in roster"
            :key="s.id"
            :label="(s.class_number || '') + ' ' + s.name"
            :value="s.id"
        /></el-select>
        <el-select v-if="relative" v-model="b" filterable placeholder="另一名学生"
          ><el-option
            v-for="s in roster"
            :key="s.id"
            :label="(s.class_number || '') + ' ' + s.name"
            :value="s.id"
            :disabled="s.id === a"
        /></el-select>
        <el-button @click="addRule">添加规则</el-button>
      </div>
      <div class="rules-list">
        <div v-for="(r, i) in rules" :key="i">
          <span>{{ describe(r) }}</span
          ><b v-if="conflicts.includes(r)">当前冲突</b
          ><el-button
            link
            @click="
              rules.splice(i, 1);
              remember();
            "
            >移除</el-button
          >
        </div>
      </div>
      <template #footer
        ><el-button @click="rulesOpen = false">返回画布</el-button
        ><el-button @click="smart(false, true)">按规则轮换</el-button
        ><el-button type="primary" @click="smart()">智能重排并预览</el-button></template
      >
    </el-drawer>
    <Teleport to="body"
      ><section v-if="seating.layout" class="qh-print">
        <h2>{{ roomTitle }} · 座位图</h2>
        <svg
          :viewBox="'0 0 ' + seating.layout.width + ' ' + seating.layout.height"
          width="100%"
          height="90%"
          preserveAspectRatio="xMidYMin meet"
        >
          <g
            v-for="p in seating.items"
            :key="p.id"
            :transform="
              'translate(' +
              p.x +
              ' ' +
              p.y +
              ') rotate(' +
              p.rotation +
              ' ' +
              p.width / 2 +
              ' ' +
              p.height / 2 +
              ')'
            "
          >
            <rect
              x="1"
              y="1"
              :width="p.width - 2"
              :height="p.height - 2"
              rx="6"
              stroke="#596676"
              :fill="p.kind === 'seat' ? 'white' : '#e9edf2'"
            />
            <text
              text-anchor="middle"
              :x="p.width / 2"
              :y="p.height * (p.kind === 'seat' ? 0.36 : 0.6)"
              :font-size="Math.min(p.width / Math.max(5, p.label?.length + 1), p.height * 0.25)"
            >
              {{ p.label }}
            </text>
            <text
              v-if="p.kind === 'seat'"
              text-anchor="middle"
              :x="p.width / 2"
              :y="p.height * 0.8"
              :font-size="
                Math.min(p.width / Math.max(4, (names[p.id!] || '').length + 1), p.height * 0.33)
              "
              font-weight="bold"
            >
              {{
                p.fault_status === 'fault' ? '故障' : !p.usable ? '停用' : names[p.id!] || '空位'
              }}
            </text>
          </g>
        </svg>
      </section></Teleport
    >

    <el-drawer v-model="panel" title="云端方案库" size="min(650px,94vw)" append-to-body>
      <p>按账号、班级、机房和布局同步。自动保留最近 15 条历史，应用后先预览再发布。</p>
      <el-input v-model="planName" maxlength="32" placeholder="新方案名称"
        ><template #append><el-button @click="saveVariant">保存当前</el-button></template></el-input
      >
      <el-select style="margin-top: 16px; width: 100%" v-model="chosen" placeholder="选择备选方案"
        ><el-option v-for="v in variants" :key="v.name" :value="v.name"
      /></el-select>
      <div v-if="variant">
        <p>变动 {{ diff.length }} 人 · 当前 → 所选方案</p>
        <div class="rules-list">
          <div v-for="st in diff" :key="st.id">
            <span>{{ st.name }}</span
            ><span
              >{{ labelAt(snapshot().pairs, st.id) }} →
              {{ labelAt(variant.snap.pairs, st.id) }}</span
            >
          </div>
        </div>
      </div>
      <template #footer
        ><el-button v-if="variant" type="danger" text @click="deleteVariant">删除</el-button
        ><el-button @click="exportCsv(true)">导出 Excel</el-button
        ><el-button @click="exportCsv(false)">导出 CSV</el-button
        ><el-button @click="printPlan">打印 / PDF</el-button
        ><el-button :disabled="!variant" type="primary" @click="useVariant"
          >应用并预览</el-button
        ></template
      >
    </el-drawer>
  </div>
  <LayoutTemplateDialog
    v-model="templateDialog"
    :room-id="roomId"
    :replace-existing="seating.items.length > 0"
    publish-direct
    :busy="busy"
    @applied="applyLayout"
  />
  <el-dialog
    v-model="annotationOpen"
    title="座位标注详情"
    width="580"
    :close-on-click-modal="!annotationSaving"
    :show-close="!annotationSaving"
  >
    <template v-if="inspectedAnnotation">
      <h2>{{ inspectedAnnotation.name }}</h2>
      <p class="muted">
        {{ annotationDetail?.lesson.class_name }} · {{ annotationDetail?.lesson.course_name }} ·
        {{ annotationDetail?.lesson.lesson_date }}
      </p>
      <span class="status-tag">{{ inspectedAnnotation.marked ? '需要关注' : '已解除标记' }}</span>
      <p class="annotation-note">{{ inspectedAnnotation.note || '暂无备注' }}</p>
      <p class="muted">取消标记后恢复普通座位颜色，原标注和取消操作会保留在历史中。</p>
    </template>
    <template #footer>
      <el-button :disabled="annotationSaving" @click="annotationOpen = false">关闭</el-button>
      <el-button
        v-if="inspectedAnnotation?.marked"
        :loading="annotationSaving"
        @click="cancelAnnotation"
        >取消标记</el-button
      >
      <el-button type="primary" :disabled="annotationSaving" @click="editAnnotation"
        >修改或查看历史</el-button
      >
    </template>
  </el-dialog>
  <el-dialog v-model="faultOpen" title="机位故障与修复" width="580" :close-on-click-modal="false">
    <el-form label-position="top" :disabled="busy">
      <el-form-item label="电脑"
        ><el-select v-model="faultForm.itemKey" filterable @change="chooseFaultDevice"
          ><el-option
            v-for="item in seating.items.filter((item) => item.kind === 'seat')"
            :key="item.item_key"
            :value="item.item_key || item.itemKey"
            :label="`${item.label} · ${item.device_code || item.deviceCode}`" /></el-select
      ></el-form-item>
      <el-form-item label="状态"
        ><el-radio-group v-model="faultForm.status"
          ><el-radio-button value="fault">标记故障</el-radio-button
          ><el-radio-button value="normal">已修复</el-radio-button></el-radio-group
        ></el-form-item
      >
      <el-form-item v-if="faultForm.status === 'fault'" label="故障部位"
        ><el-select v-model="faultForm.type"
          ><el-option
            v-for="type in faultTypes"
            :key="type.value"
            :value="type.value"
            :label="type.label" /></el-select
      ></el-form-item>
      <el-form-item :label="faultForm.status === 'fault' ? '故障说明（必填）' : '修复说明（选填）'"
        ><el-input v-model="faultForm.reason" type="textarea" maxlength="500" :rows="3"
      /></el-form-item>
    </el-form>
    <h3>处理记录（最近 100 条）</h3>
    <el-table :data="faultHistory" max-height="220" empty-text="暂无故障或修复记录">
      <el-table-column label="状态" width="80"
        ><template #default="{ row }">{{
          row.status === 'fault' ? '故障' : '已修复'
        }}</template></el-table-column
      >
      <el-table-column prop="reason" label="说明" />
      <el-table-column prop="actor_name" label="记录人" width="100" />
      <el-table-column label="时间" width="150"
        ><template #default="{ row }">{{
          new Date(row.occurred_at).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' })
        }}</template></el-table-column
      >
    </el-table>
    <template #footer
      ><el-button :disabled="busy" @click="faultOpen = false">取消</el-button
      ><el-button
        type="primary"
        :loading="busy"
        :disabled="faultForm.status === 'fault' && !faultForm.reason.trim()"
        @click="saveFault"
        >保存状态</el-button
      ></template
    >
  </el-dialog>
</template>

<style scoped>
.annotation-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 24px;
}
.annotation-controls :deep(.el-select) {
  width: 270px;
}
.annotation-controls :deep(.el-date-editor) {
  width: 170px;
}
.annotation-controls small {
  flex-basis: 100%;
}
.annotation-note {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.7;
  margin: 20px 0;
}
</style>
<style scoped>
.seat-desk {
  display: grid;
  gap: 12px;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
}
.seat-desk.expanded {
  position: fixed;
  inset: 0;
  z-index: 1500;
  background: #f3f8fc;
  padding: 20px;
  overflow: auto;
  align-content: start;
}
.sync-warning {
  background: #fff7e6;
  color: #704009;
  padding: 16px;
  border: 1px solid #eec36c;
  border-radius: 12px;
}
.seat-desk .panel {
  margin: 0;
}
.desk-tools {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 12px 16px;
}
.desk-tools .el-button {
  margin: 0;
}
.more-tools summary {
  cursor: pointer;
  font-size: 14px;
  font-weight: 600;
  padding: 4px 8px;
  color: var(--el-color-primary);
}
.seat-desk .seat-columns {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 238px;
  gap: 14px;
  margin: 0;
  align-items: start;
}
.seat-columns > section {
  min-width: 0;
}
.hideList .seat-columns {
  grid-template-columns: minmax(0, 1fr);
}
.people {
  overflow: auto;
  max-height: 56vh;
  margin: 10px 0;
}
.person {
  width: 100%;
  display: grid;
  grid-template-columns: 28px 1fr auto;
  align-items: center;
  text-align: left;
  border: 0;
  border-bottom: 1px solid #e5edf6;
  background: transparent;
  color: inherit;
  padding: 11px 6px;
  cursor: grab;
  font-size: 14px;
  user-select: none;
}
.person span,
.person small {
  font-variant-numeric: tabular-nums;
  color: #53708a;
}
.person.waiting small {
  color: #ad5300;
}
.person:hover,
.person.active {
  background: #e5f3ff;
  border-radius: 8px;
}
.drag-label {
  pointer-events: none;
  position: fixed;
  z-index: 5000;
  color: white;
  background: #175ed1;
  border-radius: 9px;
  padding: 9px 16px;
}
.seat-desk :deep(.seat-hover) {
  outline: 3px solid #16ab83 !important;
}
.seat-desk :deep(.layout-object.seat) {
  cursor: grab;
  user-select: none;
  touch-action: none;
}
.seat-desk :deep(.pin-mark) {
  position: absolute;
  bottom: 2px;
  right: 2px;
  color: #774900;
  background: #ffdf83;
  border-radius: 4px;
  padding: 1px;
  z-index: 3;
}
@media (max-width: 1020px) {
  .seat-desk .seat-columns {
    grid-template-columns: minmax(0, 1fr);
  }
  .people {
    max-height: 240px;
  }
}

.rules-list {
  max-height: 220px;
  overflow: auto;
  margin-top: 15px;
}
.rules-list > div {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 0;
  border-top: 1px solid #e1e9ef;
}
.rules-list b {
  color: #bd442a;
}
</style>
<style>
.qh-print {
  display: none;
}
@media print {
  @page {
    size: A4 landscape;
    margin: 10mm;
  }
  body:has(.qh-print) > *:not(.qh-print) {
    display: none !important;
  }
  body:has(.qh-print) {
    display: block !important;
    overflow: visible !important;
    background: white !important;
    margin: 0 !important;
    min-width: 0 !important;
  }
  .qh-print {
    display: block;
    width: 275mm;
    height: 187mm;
    color: black;
    text-align: center;
  }
  .qh-print h2 {
    margin: 0 0 5mm;
    font-size: 16pt;
  }
}
</style>
