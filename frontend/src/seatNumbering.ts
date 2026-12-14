import type { LayoutItem } from './types';

export function formatDeviceCode(number: number): string {
  return `PC-${String(number).padStart(2, '0')}`;
}

export function nextDeviceNumber(items: LayoutItem[]): number {
  const reserved = new Set(
    items
      .map((item) => /^PC-0*(\d+)$/i.exec(item.deviceCode || item.device_code || ''))
      .filter((match) => match !== null)
      .map((match) => Number(match![1])),
  );
  let number = 1;
  while (reserved.has(number)) number++;
  return number;
}

export function numberSeatsByColumn(items: LayoutItem[]): LayoutItem[] {
  const numbered = items.map((item) => ({ ...item }));
  const centerX = (item: LayoutItem) => Number(item.x) + Number(item.width) / 2;
  const seats = numbered
    .filter((item) => item.kind === 'seat')
    .sort((left, right) => centerX(left) - centerX(right));
  let columnStart = 0;
  let groupNumber = 1;
  while (columnStart < seats.length) {
    const anchorX = centerX(seats[columnStart]!);
    let columnEnd = columnStart + 1;
    // Keep this tolerance consistent with the server's ordered seating algorithm.
    while (columnEnd < seats.length && centerX(seats[columnEnd]!) - anchorX <= 10) columnEnd++;
    const column = seats
      .slice(columnStart, columnEnd)
      .sort((left, right) => Number(left.y) - Number(right.y) || centerX(left) - centerX(right));
    column.forEach((item, index) => {
      item.label = `${groupNumber}-${index + 1}`;
    });
    groupNumber++;
    columnStart = columnEnd;
  }
  return numbered;
}
