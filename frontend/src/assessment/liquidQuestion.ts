import type { Directive } from 'vue';

const cleanupByCard = new WeakMap<HTMLElement, () => void>();

export const vLiquidQuestion: Directive<HTMLElement, boolean | undefined> = {
  mounted(card, { value }) {
    if (value !== false) attachLightTracking(card);
  },
  updated(card, { value, oldValue }) {
    if ((value === false) === (oldValue === false)) return;
    if (value === false) detachLightTracking(card);
    else attachLightTracking(card);
  },
  unmounted: detachLightTracking,
};

function attachLightTracking(card: HTMLElement) {
  card.classList.add('liquid-question-card');
  const canAnimate = matchMedia(
    '(hover: hover) and (pointer: fine) and (prefers-reduced-motion: no-preference)',
  );
  let frame = 0;
  let pointer: { x: number; y: number } | undefined;

  function cancelFrame() {
    if (frame) cancelAnimationFrame(frame);
    frame = 0;
    pointer = undefined;
  }

  function reset() {
    cancelFrame();
    card.classList.remove('is-light-tracking');
    card.style.removeProperty('--question-tilt-x');
    card.style.removeProperty('--question-tilt-y');
  }

  function drawLight() {
    frame = 0;
    if (!pointer) return;
    const bounds = card.getBoundingClientRect();
    if (!bounds.width || !bounds.height) return;
    const x = Math.max(0, Math.min(1, (pointer.x - bounds.left) / bounds.width));
    const y = Math.max(0, Math.min(1, (pointer.y - bounds.top) / bounds.height));
    card.style.setProperty('--question-light-x', `${(x * 100).toFixed(2)}%`);
    card.style.setProperty('--question-light-y', `${(y * 100).toFixed(2)}%`);
    card.style.setProperty('--question-tilt-x', `${((0.5 - y) * 2.4).toFixed(2)}deg`);
    card.style.setProperty('--question-tilt-y', `${((x - 0.5) * 2.4).toFixed(2)}deg`);
    card.classList.add('is-light-tracking');
  }

  function track(event: PointerEvent) {
    if (!canAnimate.matches || event.pointerType !== 'mouse' || event.buttons) return;
    pointer = { x: event.clientX, y: event.clientY };
    if (!frame) frame = requestAnimationFrame(drawLight);
  }

  card.addEventListener('pointerenter', track);
  card.addEventListener('pointermove', track);
  card.addEventListener('pointerdown', cancelFrame);
  card.addEventListener('pointerleave', reset);
  card.addEventListener('pointercancel', reset);
  card.addEventListener('dragend', reset);
  canAnimate.addEventListener('change', reset);
  cleanupByCard.set(card, () => {
    card.removeEventListener('pointerenter', track);
    card.removeEventListener('pointermove', track);
    card.removeEventListener('pointerdown', cancelFrame);
    card.removeEventListener('pointerleave', reset);
    card.removeEventListener('pointercancel', reset);
    card.removeEventListener('dragend', reset);
    canAnimate.removeEventListener('change', reset);
    reset();
    card.classList.remove('liquid-question-card');
    card.style.removeProperty('--question-light-x');
    card.style.removeProperty('--question-light-y');
  });
}

function detachLightTracking(card: HTMLElement) {
  cleanupByCard.get(card)?.();
  cleanupByCard.delete(card);
}
