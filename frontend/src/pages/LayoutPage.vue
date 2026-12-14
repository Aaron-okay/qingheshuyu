<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, onBeforeRouteLeave } from 'vue-router';
import { Plus, Trash2, Undo2, Redo2 } from 'lucide-vue-next';
import { appState } from '../store';
import { request, runAction } from '../api';
import type { Layout, LayoutItem, LayoutPreview } from '../types';
import PageHeading from '../components/PageHeading.vue';
import SeatCanvasViewport from '../components/SeatCanvasViewport.vue';
import LayoutTemplateDialog from '../components/LayoutTemplateDialog.vue';
import SeatSearch from '../components/SeatSearch.vue';
import { batchLayout, layoutItemKey, moveLayoutSelection } from '../layoutOperations';
import { useLayoutDraft } from '../layoutDraft';
import { minimumCanvasSize, resizeLayoutCanvas } from '../layoutGeometry';
import { LayoutHistory, resolveLayoutShortcut, type LayoutSnapshot } from '../layoutHistory';
import { formatDeviceCode, nextDeviceNumber, numberSeatsByColumn } from '../seatNumbering';
import { randomUuid } from '../utils';
const route = useRoute();
const draft = useLayoutDraft();
const selectedKeys = ref<string[]>([]),
  baseLayoutId = ref<string | null>(null),
  reservedDeviceCodes = ref<string[]>([]);
const staleDraft = ref<{ payload: LayoutSnapshot; revision: number } | null>(null);
const renumberOpen = ref(false),
  renumberPreview = ref<LayoutItem[]>([]);
const renumberChanges = computed(() =>
  renumberPreview.value.flatMap((item, index) =>
    item.kind === 'seat' && item.label !== items.value[index]?.label
      ? [
          {
            oldLabel: items.value[index]?.label,
            label: item.label,
            deviceCode: item.deviceCode || item.device_code,
          },
        ]
      : [],
  ),
);
let dragOriginal: LayoutItem[] = [];
const canvasView = ref<InstanceType<typeof SeatCanvasViewport>>();
const templateDialog = ref(false);
let openedInitialTemplate = false;
const roomId = ref(''),
  width = ref(1000),
  height = ref(680),
  items = ref<LayoutItem[]>([]),
  selectedIndex = ref(-1),
  dirty = ref(false),
  saving = ref(false),
  loading = ref(false),
  version = ref(0);
const labs = computed(() => appState.catalogs.rooms.filter((room) => room.kind === 'lab')),
  selected = computed(() => items.value[selectedIndex.value]);
const minimumSize = computed(() => minimumCanvasSize(items.value));
const history = reactive(new LayoutHistory(snapshot()));
const editDepth = ref(0);
const pointerEditing = ref(false);
const canUndo = computed(() => history.canUndo || !history.matches(snapshot()));
let savedSnapshot = JSON.stringify(snapshot());
let loadSequence = 0;

function snapshot(): LayoutSnapshot {
  return { width: width.value, height: height.value, items: items.value };
}
function recordEdit() {
  if (loading.value || saving.value || editDepth.value) return;
  const changed = !history.matches(snapshot());
  history.record(snapshot());
  dirty.value = JSON.stringify(snapshot()) !== savedSnapshot;
  if (appState.user?.role === 'admin' && changed) draft.schedule(snapshot());
}
function startEdit() {
  if (!editDepth.value) recordEdit();
  editDepth.value++;
}
function endEdit() {
  editDepth.value = Math.max(0, editDepth.value - 1);
  recordEdit();
}
function startFieldEdit(event: FocusEvent) {
  if ((event.target as HTMLElement).matches('input, textarea, select')) startEdit();
}
function endFieldEdit(event: FocusEvent) {
  if ((event.target as HTMLElement).matches('input, textarea, select')) endEdit();
}
function startCanvasEdit() {
  dragOriginal = JSON.parse(JSON.stringify(items.value));
  pointerEditing.value = true;
  startEdit();
}
function endCanvasEdit() {
  pointerEditing.value = false;
  endEdit();
}
function restoreSnapshot(restored?: LayoutSnapshot) {
  if (!restored) return;
  width.value = restored.width;
  height.value = restored.height;
  items.value = restored.items;
  selectedIndex.value = -1;
  selectedKeys.value = [];
  dirty.value = JSON.stringify(snapshot()) !== savedSnapshot;
  if (!loading.value && appState.user?.role === 'admin') draft.schedule(snapshot());
}
function undo() {
  if (saving.value || loading.value || editDepth.value) return;
  recordEdit();
  restoreSnapshot(history.undo());
}
function redo() {
  if (saving.value || loading.value || editDepth.value) return;
  recordEdit();
  restoreSnapshot(history.redo());
}
function deleteSelected() {
  if (selectedIndex.value < 0 || saving.value || loading.value || editDepth.value) return;
  recordEdit();
  const keys = selectedKeys.value.length ? selectedKeys.value : [layoutItemKey(selected.value!)];
  items.value = items.value.filter((item) => !keys.includes(layoutItemKey(item)) || item.locked);
  selectedIndex.value = -1;
  selectedKeys.value = [];
  recordEdit();
}
function keyboardShortcut(event: KeyboardEvent) {
  if (appState.user?.role !== 'admin' || templateDialog.value || event.defaultPrevented) return;
  const target = event.target;
  const editingField = !!(
    target instanceof HTMLElement &&
    target.closest(
      'input, textarea, select, [contenteditable], [role="textbox"], [role="combobox"], .el-dialog, .el-select__popper',
    )
  );
  const shortcut = resolveLayoutShortcut(event, editingField);
  if (!shortcut || (shortcut === 'delete' && !selected.value)) return;
  event.preventDefault();
  if (shortcut === 'undo') undo();
  else if (shortcut === 'redo') redo();
  else if (shortcut === 'delete') deleteSelected();
  else selectedIndex.value = -1;
}
watch([width, height, items], recordEdit, { deep: true });
onMounted(() => window.addEventListener('keydown', keyboardShortcut));
function beforeUnload(event: BeforeUnloadEvent) {
  if (dirty.value && draft.status.value !== 'saved') {
    event.preventDefault();
    event.returnValue = '';
  }
}
onMounted(() => window.addEventListener('beforeunload', beforeUnload));
onBeforeRouteLeave(async () => {
  recordEdit();
  if (dirty.value && appState.user?.role === 'admin') draft.schedule(snapshot());
  return await draft.flush();
});
onBeforeUnmount(() => {
  window.removeEventListener('keydown', keyboardShortcut);
  window.removeEventListener('beforeunload', beforeUnload);
  draft.stop();
});
watch(
  labs,
  (rooms) => {
    if (!rooms.some((room) => room.id === roomId.value))
      roomId.value = rooms.find((room) => room.id === route.query.roomId)?.id || rooms[0]?.id || '';
  },
  { immediate: true },
);
async function load() {
  if (!roomId.value) return;
  const targetRoomId = roomId.value;
  const sequence = ++loadSequence;
  loading.value = true;
  try {
    await runAction(async () => {
      const response = await request<{
        layout: Layout | null;
        items: LayoutItem[];
        reservedDeviceCodes?: string[];
      }>(`/rooms/${targetRoomId}/layout`);
      if (sequence !== loadSequence) return;
      items.value = response.items.map((item) => ({
        ...item,
        itemKey: item.item_key,
        deviceCode: item.device_code || '',
        x: Number(item.x),
        y: Number(item.y),
        width: Number(item.width),
        height: Number(item.height),
        rotation: Number(item.rotation),
        locked:
          item.locked === true ||
          (item.locked as unknown) === 'true' ||
          (item.locked as unknown) === 1,
      }));
      reservedDeviceCodes.value = response.reservedDeviceCodes || [];
      baseLayoutId.value = response.layout?.id || null;
      width.value = Number(response.layout?.width || 1000);
      height.value = Number(response.layout?.height || 680);
      version.value = response.layout?.version || 0;
      selectedIndex.value = -1;
      selectedKeys.value = [];
      staleDraft.value = null;
      dirty.value = false;
      editDepth.value = 0;
      savedSnapshot = JSON.stringify(snapshot());
      history.reset(snapshot());
      draft.bind(targetRoomId, baseLayoutId.value);
      if (appState.user?.role === 'admin') {
        const stored = await request<{
          draft: {
            base_layout_id: string | null;
            revision: number;
            payload: LayoutSnapshot;
          } | null;
        }>(`/rooms/${targetRoomId}/layout/draft`);
        if (sequence !== loadSequence) return;
        if (stored.draft) {
          draft.bind(targetRoomId, baseLayoutId.value, stored.draft.revision);
          if (stored.draft.base_layout_id === baseLayoutId.value) {
            restoreSnapshot(stored.draft.payload);
            history.record(snapshot());
            draft.status.value = 'saved';
          } else
            staleDraft.value = { payload: stored.draft.payload, revision: stored.draft.revision };
        }
      }
      if (
        !openedInitialTemplate &&
        route.query.templates === '1' &&
        appState.user?.role === 'admin'
      ) {
        openedInitialTemplate = true;
        templateDialog.value = true;
      }
    });
  } finally {
    if (sequence === loadSequence) loading.value = false;
  }
}
let restoringRoom = false;
watch(
  roomId,
  async (nextRoom, previousRoom) => {
    if (restoringRoom) {
      restoringRoom = false;
      return;
    }
    loading.value = true;
    if (!(await draft.flush())) {
      if (previousRoom) {
        restoringRoom = true;
        roomId.value = previousRoom;
      }
      loading.value = false;
      return;
    }
    if (nextRoom === roomId.value) await load();
  },
  { immediate: true },
);
function add(kind: string) {
  const deviceNumber = nextDeviceNumber([
    ...items.value,
    ...reservedDeviceCodes.value.map((deviceCode) => ({ deviceCode }) as LayoutItem),
  ]);
  let counter = items.value.filter((item) => item.kind === kind).length + 1;
  while (kind === 'seat' && items.value.some((item) => item.label === `机位 ${counter}`)) counter++;
  items.value.push({
    itemKey: randomUuid(),
    kind,
    label:
      kind === 'seat'
        ? `机位 ${counter}`
        : { desk: '讲台 / 教师机', door: '入口', aisle: '通道', text: '文字' }[kind] || '对象',
    deviceCode: kind === 'seat' ? formatDeviceCode(deviceNumber) : '',
    x: 24,
    y: 24,
    width: kind === 'desk' ? 300 : kind === 'aisle' ? 60 : 100,
    height: kind === 'desk' ? 48 : kind === 'aisle' ? 200 : 70,
    rotation: 0,
    usable: 1,
  });
  selectedIndex.value = items.value.length - 1;
  selectedKeys.value = [layoutItemKey(items.value[selectedIndex.value])];
  dirty.value = true;
}
function renumberByColumn() {
  if (appState.user?.role !== 'admin' || saving.value || loading.value || editDepth.value) return;
  renumberPreview.value = numberSeatsByColumn(items.value);
  renumberOpen.value = true;
}
function confirmRenumber() {
  recordEdit();
  items.value = renumberPreview.value;
  recordEdit();
  renumberOpen.value = false;
}
function selectItem(item: LayoutItem, index: number, toggle = false) {
  selectedIndex.value = index;
  const key = layoutItemKey(item);
  if (toggle)
    selectedKeys.value = selectedKeys.value.includes(key)
      ? selectedKeys.value.filter((value) => value !== key)
      : [...selectedKeys.value, key];
  else if (!selectedKeys.value.includes(key)) selectedKeys.value = [key];
}
function selectMany(keys: string[]) {
  selectedKeys.value = keys;
  selectedIndex.value = items.value.findIndex((item) => keys.includes(layoutItemKey(item)));
}
function searchItem(item: LayoutItem, index: number) {
  selectItem(item, index);
  void canvasView.value?.focusItem(layoutItemKey(item));
}
async function batch(command: 'left' | 'top' | 'horizontal' | 'vertical') {
  await runAction(async () => {
    recordEdit();
    items.value = batchLayout(items.value, selectedKeys.value, command, {
      width: width.value,
      height: height.value,
    });
    recordEdit();
  });
}
function setFixed(locked: boolean) {
  recordEdit();
  items.value = items.value.map((item) =>
    selectedKeys.value.includes(layoutItemKey(item)) ? { ...item, locked } : item,
  );
  recordEdit();
}
async function discardDraft() {
  await runAction(async () => {
    await draft.discard();
    staleDraft.value = null;
    await load();
  }, '草稿已丢弃，已恢复发布版本');
}
function restoreStaleDraft() {
  if (!staleDraft.value) return;
  restoreSnapshot(staleDraft.value.payload);
  history.record(snapshot());
  staleDraft.value = null;
  draft.schedule(snapshot());
}
function applyTemplate(preview: LayoutPreview) {
  width.value = preview.width;
  height.value = preview.height;
  items.value = preview.items;
  selectedIndex.value = -1;
  selectedKeys.value = [];
  dirty.value = true;
}
function move(index: number, x: number, y: number) {
  if (selectedKeys.value.length > 1 && dragOriginal.length === items.value.length) {
    items.value = moveLayoutSelection(dragOriginal, selectedKeys.value, index, x, y, {
      width: width.value,
      height: height.value,
    });
    dirty.value = true;
    return;
  }
  Object.assign(items.value[index], { x, y });
  dirty.value = true;
}
function resizeCanvas(canvasWidth: number, canvasHeight: number) {
  const size = resizeLayoutCanvas({ width: canvasWidth, height: canvasHeight }, items.value);
  width.value = size.width;
  height.value = size.height;
  dirty.value = true;
}
async function save() {
  recordEdit();
  if (dirty.value) draft.schedule(snapshot());
  if (!(await draft.flush())) return;
  saving.value = true;
  await runAction(async () => {
    await request(`/rooms/${roomId.value}/layout`, 'POST', {
      width: width.value,
      height: height.value,
      baseLayoutId: baseLayoutId.value,
      draftRevision: draft.revision.value,
      items: items.value.map((item) => ({
        itemKey: item.itemKey || item.item_key || randomUuid(),
        kind: item.kind,
        label: item.label,
        deviceCode: item.deviceCode,
        x: item.x,
        y: item.y,
        width: item.width,
        height: item.height,
        rotation: item.rotation,
        usable: item.usable,
        locked: !!item.locked,
      })),
    });
    await load();
  }, '布局已发布，已继承可用机位上的学生位置；受影响的学生请在座位编排中处理');
  saving.value = false;
}
</script>
<template>
  <PageHeading title="机房布局" subtitle="自由缩放和拉伸画布，拖动机位可吸附并自动对齐。"
    ><router-link
      v-if="route.query.classId"
      :to="{ path: '/seating', query: { classId: route.query.classId, roomId } }"
      ><el-button>返回座位编排</el-button></router-link
    ><el-button
      type="primary"
      :loading="saving"
      :disabled="
        !roomId || !items.length || loading || pointerEditing || appState.user?.role !== 'admin'
      "
      @click="save"
      >保存并发布布局</el-button
    ></PageHeading
  >
  <div class="panel filter-bar">
    <label>机房</label
    ><el-select
      v-model="roomId"
      :disabled="
        saving || loading || draft.status.value === 'saving' || draft.status.value === 'failed'
      "
      ><el-option
        v-for="room in labs"
        :key="room.id"
        :value="room.id"
        :label="room.name" /></el-select
    ><span class="small-tag">{{ version ? `已发布 v${version}` : '新布局' }}</span
    ><span class="muted" role="status">{{
      !dirty
        ? '与发布版本一致'
        : {
            idle: '有未发布的调整',
            pending: '等待自动保存草稿',
            saving: '正在保存草稿…',
            saved: '草稿已自动保存，尚未发布',
            failed: '草稿保存失败，请重试',
          }[draft.status.value]
    }}</span>
    <el-button v-if="draft.status.value === 'failed'" type="danger" plain @click="draft.flush"
      >重试保存</el-button
    >
    <el-button v-if="dirty" @click="discardDraft">丢弃草稿</el-button>
  </div>
  <el-alert
    v-if="staleDraft"
    title="找到基于旧布局的草稿。请先选择恢复或丢弃；发布前会再次核对机房版本。"
    type="warning"
    :closable="false"
  >
    <el-button @click="restoreStaleDraft">恢复旧草稿</el-button
    ><el-button @click="discardDraft">丢弃旧草稿</el-button>
  </el-alert>
  <el-alert v-if="draft.error.value" :title="draft.error.value" type="error" :closable="false" />
  <div v-if="appState.user?.role === 'admin'" class="panel layout-toolbar">
    <el-button
      v-for="kind in ['seat', 'desk', 'door', 'aisle', 'text']"
      :key="kind"
      :icon="Plus"
      :disabled="saving || loading"
      @click="add(kind)"
      >{{
        {
          seat: '电脑位',
          desk: '讲台',
          door: '门',
          aisle: '通道',
          text: '文字',
        }[kind]
      }}</el-button
    ><span class="toolbar-divider" /><el-button
      type="primary"
      plain
      :disabled="!roomId || saving || loading"
      @click="templateDialog = true"
      >选择布局方式</el-button
    >
    <el-button
      :disabled="saving || loading || pointerEditing || !items.some((item) => item.kind === 'seat')"
      @click="renumberByColumn"
      >按竖列重新编号</el-button
    >
    <el-button
      :icon="Undo2"
      :disabled="!canUndo || saving || loading || pointerEditing"
      title="Ctrl + Z"
      @click="undo"
      >撤销</el-button
    >
    <el-button
      :icon="Redo2"
      :disabled="!history.canRedo || saving || loading || pointerEditing"
      title="Ctrl + Y"
      @click="redo"
      >重做</el-button
    >
  </div>
  <div v-if="appState.user?.role === 'admin'" class="panel layout-toolbar">
    <span>已选 {{ selectedKeys.length }} 个对象</span>
    <el-button
      v-for="operation in [
        { key: 'left', label: '左对齐' },
        { key: 'top', label: '顶部对齐' },
        { key: 'vertical', label: '竖向等距' },
        { key: 'horizontal', label: '横向等距' },
      ] as const"
      :key="operation.key"
      :disabled="selectedKeys.length < 2 || saving || loading || pointerEditing"
      @click="batch(operation.key)"
      >{{ operation.label }}</el-button
    >
    <el-button :disabled="!selectedKeys.length || saving || loading" @click="setFixed(true)"
      >固定位置</el-button
    >
    <el-button :disabled="!selectedKeys.length || saving || loading" @click="setFixed(false)"
      >解除固定</el-button
    >
    <el-button
      :disabled="!selectedKeys.length || saving || loading"
      @click="
        items = items.map((item) =>
          selectedKeys.includes(layoutItemKey(item)) ? { ...item, usable: 0 } : item,
        )
      "
      >批量停用</el-button
    >
    <el-button
      :disabled="!selectedKeys.length || saving || loading"
      @click="
        items = items.map((item) =>
          selectedKeys.includes(layoutItemKey(item)) ? { ...item, usable: 1 } : item,
        )
      "
      >批量启用</el-button
    >
  </div>
  <div class="editor-columns">
    <section class="panel">
      <SeatSearch :items="items" @select="searchItem" />
      <SeatCanvasViewport
        ref="canvasView"
        :width="width"
        :height="height"
        :items="items"
        :draggable="appState.user?.role === 'admin' && !saving && !loading"
        :view-key="`${roomId}:${version}`"
        :selected="selected?.id || selected?.itemKey"
        :selected-keys="selectedKeys"
        @select="selectItem"
        @select-many="selectMany"
        @move="move"
        @resize="resizeCanvas"
        @edit-start="startCanvasEdit"
        @edit-end="endCanvasEdit"
      />
      <div class="canvas-footer">
        <span
          >{{
            items.filter((item) => item.kind === 'seat' && item.usable).length
          }}
          个可用电脑位</span
        ><span>{{ width }} × {{ height }}</span>
      </div>
      <p class="canvas-keyboard-hint">
        同一组竖排：上方是 1-1，下方依次是 1-2、1-3……；右侧下一组从 2-1
        开始。位置名称可重新编号，电脑 PC 编号保持固定。
      </p>
      <p class="canvas-keyboard-hint">
        Delete 删除选中对象 · Ctrl + Z 撤销 · Ctrl + Y 重做。发布布局或切换机房后重新开始记录。
      </p>
    </section>
    <aside class="panel">
      <h2>对象属性</h2>
      <el-form
        label-position="top"
        v-if="selected"
        :disabled="saving || loading || appState.user?.role !== 'admin'"
        @focusin="startFieldEdit"
        @focusout="endFieldEdit"
        @input="dirty = true"
        @change="dirty = true"
        ><el-form-item label="公开名称"
          ><el-input v-model="selected.label" maxlength="80" /></el-form-item
        ><el-form-item v-if="selected.kind === 'seat'" label="机位编号"
          ><el-input
            v-model="selected.deviceCode"
            maxlength="40"
            :readonly="reservedDeviceCodes.includes(selected.deviceCode || '')"
        /></el-form-item>
        <el-form-item label="固定位置"><el-switch v-model="selected.locked" /></el-form-item>
        <div class="form-pair">
          <el-form-item label="X"
            ><el-input-number
              v-model="selected.x"
              :disabled="!!selected.locked"
              :min="0"
              :max="Math.max(0, width - selected.width)"
              controls-position="right" /></el-form-item
          ><el-form-item label="Y"
            ><el-input-number
              v-model="selected.y"
              :disabled="!!selected.locked"
              :min="0"
              :max="Math.max(0, height - selected.height)"
              controls-position="right"
          /></el-form-item>
        </div>
        <div class="form-pair">
          <el-form-item label="宽度"
            ><el-input-number
              v-model="selected.width"
              :disabled="!!selected.locked"
              :min="10"
              :max="width - selected.x"
              controls-position="right" /></el-form-item
          ><el-form-item label="高度"
            ><el-input-number
              v-model="selected.height"
              :disabled="!!selected.locked"
              :min="10"
              :max="height - selected.y"
              controls-position="right"
          /></el-form-item>
        </div>
        <el-form-item label="角度"
          ><el-input-number
            v-model="selected.rotation"
            :disabled="!!selected.locked"
            :min="-360"
            :max="360" /></el-form-item
        ><el-form-item v-if="selected.kind === 'seat'" label="座位可用"
          ><el-switch
            v-model="selected.usable"
            :active-value="1"
            :inactive-value="0" /></el-form-item
        ><el-button type="danger" plain :icon="Trash2" @click="deleteSelected"
          >删除对象</el-button
        ></el-form
      >
      <p v-else class="muted">选择画布中的对象进行编辑。</p>
      <div class="inspector-divider" />
      <h2>画布大小</h2>
      <el-form
        label-position="top"
        :disabled="saving || loading || appState.user?.role !== 'admin'"
        @focusin="startFieldEdit"
        @focusout="endFieldEdit"
        ><el-form-item label="宽度"
          ><el-input-number
            v-model="width"
            :min="minimumSize.width"
            :max="2400"
            @change="dirty = true" /></el-form-item
        ><el-form-item label="高度"
          ><el-input-number
            v-model="height"
            :min="minimumSize.height"
            :max="1600"
            @change="dirty = true" /></el-form-item
      ></el-form>
    </aside>
  </div>
  <LayoutTemplateDialog
    v-model="templateDialog"
    :room-id="roomId"
    :replace-existing="items.length > 0"
    @applied="applyTemplate"
  />
  <el-dialog v-model="renumberOpen" title="位置编号变更预览" width="640">
    <p>仅调整位置名称。真实电脑的 PC 编号和学生关联保持不变。</p>
    <el-table :data="renumberChanges" max-height="360"
      ><el-table-column prop="oldLabel" label="原位置" /><el-table-column
        prop="label"
        label="新位置" /><el-table-column prop="deviceCode" label="电脑编号（不变）"
    /></el-table>
    <p v-if="!renumberChanges.length" class="muted">当前已经按竖列编号，无需更改。</p>
    <template #footer
      ><el-button @click="renumberOpen = false">取消</el-button
      ><el-button type="primary" :disabled="!renumberChanges.length" @click="confirmRenumber"
        >应用位置编号</el-button
      ></template
    >
  </el-dialog>
</template>
