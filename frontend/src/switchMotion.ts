import type { Directive } from 'vue';

const transitions = new WeakMap<HTMLElement, Animation>();

function reveal(element: HTMLElement) {
  transitions.get(element)?.cancel();
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches || !element.animate) return;
  const animation = element.animate(
    [
      { opacity: 0.72, transform: 'translate3d(0, 8px, 0)' },
      { opacity: 1, transform: 'translate3d(0, 0, 0)' },
    ],
    { duration: 260, easing: 'cubic-bezier(.18,.75,.22,1)' },
  );
  transitions.set(element, animation);
  animation.onfinish = () => {
    if (transitions.get(element) === animation) transitions.delete(element);
  };
}

export const vSwitchMotion: Directive<HTMLElement, string> = {
  mounted: reveal,
  updated(element, { value, oldValue }) {
    if (value !== oldValue) reveal(element);
  },
  unmounted(element) {
    transitions.get(element)?.cancel();
    transitions.delete(element);
  },
};
