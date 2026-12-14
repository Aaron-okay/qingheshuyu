import { onBeforeUnmount, onMounted, ref, watch } from 'vue';

export function useAssessmentLive(
  endpoint: () => string | undefined,
  changeEvent: 'monitor-changed' | 'ranking-changed',
  refresh: () => void,
  revoke: () => void = refresh,
) {
  const connection = ref<'connecting' | 'live' | 'fallback'>('connecting');
  let source: EventSource | undefined;
  let updateTimer: ReturnType<typeof setTimeout> | undefined;
  let guard: ReturnType<typeof setTimeout> | undefined;
  let reconnect: ReturnType<typeof setTimeout> | undefined;
  let mounted = false;

  function stop() {
    source?.close();
    source = undefined;
    clearTimeout(updateTimer);
    clearTimeout(guard);
    clearTimeout(reconnect);
    updateTimer = undefined;
  }

  function enqueue() {
    if (updateTimer !== undefined) return;
    // Spread reads from students sharing a room without delaying a burst indefinitely.
    updateTimer = setTimeout(
      () => {
        updateTimer = undefined;
        if (mounted && !document.hidden) refresh();
      },
      100 + Math.floor(Math.random() * 220),
    );
  }

  function start() {
    stop();
    const path = endpoint();
    if (!mounted || !path || document.hidden) return;
    if (typeof EventSource === 'undefined') {
      connection.value = 'fallback';
      return;
    }
    connection.value = 'connecting';
    const stream = new EventSource('/api' + path);
    source = stream;

    function keepAlive() {
      clearTimeout(guard);
      guard = setTimeout(() => {
        if (source !== stream) return;
        stop();
        connection.value = 'fallback';
        enqueue();
        reconnect = setTimeout(start, 4500);
      }, 40_000);
    }
    stream.addEventListener('ready', () => {
      if (source !== stream) return;
      keepAlive();
      connection.value = 'live';
      enqueue();
    });
    stream.addEventListener('heartbeat', keepAlive);
    stream.addEventListener(changeEvent, () => {
      if (source !== stream) return;
      keepAlive();
      enqueue();
    });
    stream.addEventListener('access-changed', () => {
      if (source !== stream) return;
      stop();
      connection.value = 'fallback';
      revoke();
    });
    stream.onerror = () => {
      if (source !== stream) return;
      if (connection.value !== 'fallback') enqueue();
      connection.value = 'fallback';
      if (stream.readyState === 2) {
        clearTimeout(guard);
        reconnect = setTimeout(start, 30_000);
      }
    };
    keepAlive();
  }

  function visibilityChanged() {
    if (document.hidden) stop();
    else {
      refresh();
      start();
    }
  }

  watch(endpoint, start);
  onMounted(() => {
    mounted = true;
    document.addEventListener('visibilitychange', visibilityChanged);
    start();
  });
  onBeforeUnmount(() => {
    mounted = false;
    document.removeEventListener('visibilitychange', visibilityChanged);
    stop();
  });
  return connection;
}
