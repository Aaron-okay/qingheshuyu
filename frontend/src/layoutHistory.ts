import type { LayoutItem } from './types';

export interface LayoutSnapshot {
  width: number;
  height: number;
  items: LayoutItem[];
}

export function resolveLayoutShortcut(
  event: Pick<
    KeyboardEvent,
    'key' | 'ctrlKey' | 'metaKey' | 'altKey' | 'shiftKey' | 'defaultPrevented'
  >,
  editingField: boolean,
): 'undo' | 'redo' | 'delete' | 'clearSelection' | undefined {
  if (editingField || event.defaultPrevented) return;
  const key = event.key.toLowerCase();
  if ((event.ctrlKey || event.metaKey) && !event.altKey) {
    if (key === 'z') return event.shiftKey ? 'redo' : 'undo';
    if (key === 'y') return 'redo';
  }
  if (key === 'delete' && !event.ctrlKey && !event.metaKey && !event.altKey) return 'delete';
  if (key === 'escape') return 'clearSelection';
}

function copy(snapshot: LayoutSnapshot): LayoutSnapshot {
  return JSON.parse(JSON.stringify(snapshot));
}

export class LayoutHistory {
  private previous: LayoutSnapshot[] = [];
  private next: LayoutSnapshot[] = [];
  private present: LayoutSnapshot;

  constructor(
    initial: LayoutSnapshot,
    private readonly limit = 100,
  ) {
    this.present = copy(initial);
  }

  get canUndo() {
    return this.previous.length > 0;
  }
  get canRedo() {
    return this.next.length > 0;
  }

  matches(snapshot: LayoutSnapshot) {
    return JSON.stringify(snapshot) === JSON.stringify(this.present);
  }

  reset(snapshot: LayoutSnapshot) {
    this.previous = [];
    this.next = [];
    this.present = copy(snapshot);
  }

  record(snapshot: LayoutSnapshot) {
    if (this.matches(snapshot)) return;
    this.previous.push(this.present);
    if (this.previous.length > this.limit) this.previous.shift();
    this.present = copy(snapshot);
    this.next = [];
  }

  undo(): LayoutSnapshot | undefined {
    const previous = this.previous.pop();
    if (!previous) return;
    this.next.push(this.present);
    this.present = previous;
    return copy(previous);
  }

  redo(): LayoutSnapshot | undefined {
    const next = this.next.pop();
    if (!next) return;
    this.previous.push(this.present);
    this.present = next;
    return copy(next);
  }
}
