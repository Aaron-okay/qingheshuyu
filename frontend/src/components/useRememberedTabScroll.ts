import { nextTick, onBeforeUnmount, watch, type Ref } from 'vue';

export function useRememberedTabScroll<Key extends string>(
  tab: Readonly<Ref<Key>>,
  enabled = () => true,
) {
  const positions = new Map<Key, number>();
  let change = 0;
  watch(tab, (current, previous) => {
    if (!enabled()) return;
    const revision = ++change;
    positions.set(previous, window.scrollY);
    void nextTick(() =>
      requestAnimationFrame(() => {
        if (revision === change && enabled()) {
          window.scrollTo({ top: positions.get(current) ?? 0, behavior: 'instant' });
        }
      }),
    );
  });
  onBeforeUnmount(() => {
    change++;
  });
}

export function afterDialogReturn() {
  const position = { x: window.scrollX, y: window.scrollY };
  const trigger = document.activeElement;
  return () =>
    requestAnimationFrame(() => {
      if (trigger instanceof HTMLElement && trigger.isConnected)
        trigger.focus({ preventScroll: true });
      window.scrollTo({ left: position.x, top: position.y, behavior: 'instant' });
    });
}
