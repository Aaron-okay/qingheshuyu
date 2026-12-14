const draftPrefix = 'lab-manager:tab-drafts:';
const draftCoordinateScale = 10_000;
const maxCommands = 300;
export const maxPointsPerStroke = 960;

export type DraftPoint = [x: number, y: number];
export type DraftStroke = { kind: 'pen' | 'eraser'; points: DraftPoint[] };
export type DraftCommand = DraftStroke | { kind: 'clear' };
export interface DraftHistory {
  commands: DraftCommand[];
  cursor: number;
}

export const emptyDraftHistory: DraftHistory = { commands: [], cursor: 0 };

export function draftPoint(x: number, y: number): DraftPoint {
  const roundCoordinate = (value: number) =>
    Math.round(Math.max(0, Math.min(1, value)) * draftCoordinateScale) / draftCoordinateScale;
  return [roundCoordinate(x), roundCoordinate(y)];
}

export function moveDraftCursor(history: DraftHistory, by: -1 | 1): DraftHistory {
  const cursor = Math.max(0, Math.min(history.commands.length, history.cursor + by));
  return cursor === history.cursor ? history : { commands: history.commands, cursor };
}

export function appendDraftCommand(history: DraftHistory, command: DraftCommand): DraftHistory {
  const commands = [...history.commands.slice(0, history.cursor), command].slice(-maxCommands);
  return { commands, cursor: commands.length };
}

export function visibleDraftStrokes(history: DraftHistory): DraftStroke[] {
  let start = history.cursor;
  while (start > 0 && history.commands[start - 1].kind !== 'clear') start--;
  return history.commands.slice(start, history.cursor) as DraftStroke[];
}

function isPoint(point: unknown): point is DraftPoint {
  return (
    Array.isArray(point) &&
    point.length === 2 &&
    point.every(
      (coordinate) => typeof coordinate === 'number' && coordinate >= 0 && coordinate <= 1,
    )
  );
}

function isCommand(value: unknown): value is DraftCommand {
  if (!value || typeof value !== 'object' || !('kind' in value)) return false;
  if (value.kind === 'clear') return true;
  return (
    (value.kind === 'pen' || value.kind === 'eraser') &&
    'points' in value &&
    Array.isArray(value.points) &&
    value.points.length > 0 &&
    value.points.length <= maxPointsPerStroke &&
    value.points.every(isPoint)
  );
}

function isHistory(data: unknown): data is DraftHistory {
  if (!data || typeof data !== 'object' || !('commands' in data) || !('cursor' in data))
    return false;
  return (
    Array.isArray(data.commands) &&
    data.commands.length > 0 &&
    data.commands.length <= maxCommands &&
    data.commands.every(isCommand) &&
    typeof data.cursor === 'number' &&
    Number.isInteger(data.cursor) &&
    data.cursor >= 0 &&
    data.cursor <= data.commands.length
  );
}

export function readTabDrafts(storage: Storage, attemptId: string): Map<string, DraftHistory> {
  const raw = storage.getItem(draftPrefix + attemptId);
  if (!raw) return new Map();
  const value: unknown = JSON.parse(raw);
  const drafts = new Map<string, DraftHistory>();
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    for (const [key, history] of Object.entries(value)) {
      if (isHistory(history)) drafts.set(key, history);
    }
  }
  return drafts;
}

export function writeTabDrafts(
  storage: Storage,
  attemptId: string,
  drafts: ReadonlyMap<string, DraftHistory>,
) {
  const key = draftPrefix + attemptId;
  if (drafts.size) storage.setItem(key, JSON.stringify(Object.fromEntries(drafts)));
  else storage.removeItem(key);
}

export function clearStudentTabDrafts() {
  try {
    const storage = window.sessionStorage;
    for (let index = storage.length - 1; index >= 0; index--) {
      const key = storage.key(index);
      if (key?.startsWith(draftPrefix)) storage.removeItem(key);
    }
  } catch {
    // Some browsers block storage entirely; no tab drafts can be read there.
  }
}
