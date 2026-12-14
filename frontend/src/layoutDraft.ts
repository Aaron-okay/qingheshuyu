import { ref } from 'vue';
import { request } from './api';
import type { LayoutSnapshot } from './layoutHistory';

export function useLayoutDraft() {
  const status = ref<'idle' | 'pending' | 'saving' | 'saved' | 'failed'>('idle');
  const revision = ref(0),
    error = ref('');
  let context = { roomId: '', baseLayoutId: null as string | null, revision: 0 };
  let pending: { context: typeof context; payload: LayoutSnapshot } | undefined;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let flight: Promise<boolean> | undefined;
  function bind(roomId: string, baseLayoutId: string | null, nextRevision = 0) {
    clearTimeout(timer);
    pending = undefined;
    context = { roomId, baseLayoutId, revision: nextRevision };
    revision.value = nextRevision;
    status.value = 'idle';
    error.value = '';
  }
  function schedule(payload: LayoutSnapshot) {
    if (!context.roomId) return;
    pending = { context, payload: JSON.parse(JSON.stringify(payload)) };
    status.value = 'pending';
    clearTimeout(timer);
    timer = setTimeout(() => void flush(), 800);
  }
  function flush(): Promise<boolean> {
    clearTimeout(timer);
    if (flight) return flight;
    flight = (async () => {
      while (pending) {
        const task = pending;
        pending = undefined;
        status.value = 'saving';
        try {
          const result = await request<{ revision: number }>(
            `/rooms/${task.context.roomId}/layout/draft`,
            'PUT',
            {
              baseLayoutId: task.context.baseLayoutId,
              revision: task.context.revision,
              payload: task.payload,
            },
          );
          task.context.revision = result.revision;
          if (context === task.context) revision.value = result.revision;
          error.value = '';
          status.value = pending ? 'pending' : 'saved';
        } catch (reason) {
          if (!pending) pending = task;
          error.value = reason instanceof Error ? reason.message : '草稿保存失败';
          status.value = 'failed';
          return false;
        }
      }
      return true;
    })().finally(() => {
      flight = undefined;
    });
    return flight;
  }
  async function discard() {
    clearTimeout(timer);
    if (flight) await flight;
    if (context.revision)
      await request(`/rooms/${context.roomId}/layout/draft?revision=${context.revision}`, 'DELETE');
    bind(context.roomId, context.baseLayoutId);
  }
  function stop() {
    clearTimeout(timer);
  }
  return { status, revision, error, bind, schedule, flush, discard, stop };
}
