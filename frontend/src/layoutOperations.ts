import type { LayoutItem } from './types';
import type { CanvasSize } from './layoutGeometry';

export const layoutItemKey = (item: LayoutItem) => item.id || item.itemKey || item.item_key || '';
export const seatAvailable = (item: LayoutItem) =>
  item.kind === 'seat' && !!item.usable && item.fault_status !== 'fault';
export function batchLayout(
  items: LayoutItem[],
  keys: string[],
  command: 'left' | 'top' | 'horizontal' | 'vertical',
  canvas: CanvasSize,
) {
  const next = items.map((item) => ({ ...item }));
  const chosen = next.filter((item) => keys.includes(layoutItemKey(item)) && !item.locked);
  if (chosen.length < 2) throw new Error('至少选择两个未固定的机位');
  const axis = command === 'left' || command === 'horizontal' ? 'x' : 'y';
  chosen.sort((left, right) => Number(left[axis]) - Number(right[axis]));
  const first = Number(chosen[0][axis]),
    last = Number(chosen[chosen.length - 1][axis]);
  chosen.forEach((item, index) => {
    item[axis] =
      command === 'left' || command === 'top'
        ? first
        : Math.round((first + ((last - first) * index) / (chosen.length - 1)) * 100) / 100;
  });
  if (
    next.some(
      (item) =>
        item.x < 0 ||
        item.y < 0 ||
        item.x + item.width > canvas.width ||
        item.y + item.height > canvas.height,
    )
  )
    throw new Error('调整后超出画布，请扩大画布后再操作');
  const seats = next.filter((item) => item.kind === 'seat');
  if (
    seats.some((seat, index) =>
      seats
        .slice(index + 1)
        .some(
          (peer) =>
            seat.x < peer.x + peer.width &&
            seat.x + seat.width > peer.x &&
            seat.y < peer.y + peer.height &&
            seat.y + seat.height > peer.y,
        ),
    )
  )
    throw new Error('调整会造成机位重叠，请选择同一行或同一竖列的机位');
  return next;
}
export function moveLayoutSelection(
  original: LayoutItem[],
  keys: string[],
  anchor: number,
  x: number,
  y: number,
  canvas: CanvasSize,
) {
  const chosen = original.filter((item) => keys.includes(layoutItemKey(item)) && !item.locked);
  if (!chosen.length || !original[anchor] || original[anchor].locked)
    return original.map((item) => ({ ...item }));
  const deltaX = x - original[anchor].x,
    deltaY = y - original[anchor].y;
  const actualX = Math.max(
    -Math.min(...chosen.map((item) => item.x)),
    Math.min(deltaX, canvas.width - Math.max(...chosen.map((item) => item.x + item.width))),
  );
  const actualY = Math.max(
    -Math.min(...chosen.map((item) => item.y)),
    Math.min(deltaY, canvas.height - Math.max(...chosen.map((item) => item.y + item.height))),
  );
  return original.map((item) =>
    keys.includes(layoutItemKey(item)) && !item.locked
      ? {
          ...item,
          x: Math.round((item.x + actualX) * 100) / 100,
          y: Math.round((item.y + actualY) * 100) / 100,
        }
      : { ...item },
  );
}
