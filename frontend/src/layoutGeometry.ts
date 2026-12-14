export interface LayoutRectangle {
  x: number;
  y: number;
  width: number;
  height: number;
  rotation?: number;
}

export interface CanvasSize {
  width: number;
  height: number;
}

export interface SnapOptions {
  gridSize: number;
  snapToGrid: boolean;
  autoAlign: boolean;
  tolerance: number;
}

function clamp(value: number, minimum: number, maximum: number) {
  return Math.min(maximum, Math.max(minimum, value));
}

function snapAxis(
  position: number,
  size: number,
  maximum: number,
  peers: { position: number; size: number; rotated: boolean }[],
  rotated: boolean,
  options: SnapOptions,
) {
  let snapped = options.snapToGrid
    ? Math.round(position / options.gridSize) * options.gridSize
    : position;
  let guide: number | undefined;
  let nearestDistance = options.tolerance + Number.EPSILON;
  if (options.autoAlign) {
    for (const peer of peers) {
      const anchors =
        rotated || peer.rotated
          ? [[0.5, 0.5]]
          : [
              [0.5, 0.5],
              [0, 0],
              [1, 1],
              [0, 1],
              [1, 0],
            ];
      for (const [movingAnchor, peerAnchor] of anchors) {
        const line = peer.position + peer.size * peerAnchor;
        const candidate = line - size * movingAnchor;
        const distance = Math.abs(candidate - position);
        if (candidate >= 0 && candidate <= maximum && distance < nearestDistance) {
          nearestDistance = distance;
          snapped = candidate;
          guide = line;
        }
      }
    }
  }
  return { position: Math.round(clamp(snapped, 0, maximum) * 100) / 100, guide };
}

export function snapLayoutPosition(
  moving: LayoutRectangle,
  peers: LayoutRectangle[],
  canvas: CanvasSize,
  options: SnapOptions,
) {
  const rotated = (Number(moving.rotation) || 0) % 180 !== 0;
  const horizontal = snapAxis(
    clamp(moving.x, 0, Math.max(0, canvas.width - moving.width)),
    moving.width,
    Math.max(0, canvas.width - moving.width),
    peers.map((peer) => ({
      position: Number(peer.x),
      size: Number(peer.width),
      rotated: (Number(peer.rotation) || 0) % 180 !== 0,
    })),
    rotated,
    options,
  );
  const vertical = snapAxis(
    clamp(moving.y, 0, Math.max(0, canvas.height - moving.height)),
    moving.height,
    Math.max(0, canvas.height - moving.height),
    peers.map((peer) => ({
      position: Number(peer.y),
      size: Number(peer.height),
      rotated: (Number(peer.rotation) || 0) % 180 !== 0,
    })),
    rotated,
    options,
  );
  return {
    x: horizontal.position,
    y: vertical.position,
    guideX: horizontal.guide,
    guideY: vertical.guide,
  };
}

export function minimumCanvasSize(items: LayoutRectangle[]): CanvasSize {
  return {
    width: Math.max(400, ...items.map((item) => Math.ceil(Number(item.x) + Number(item.width)))),
    height: Math.max(300, ...items.map((item) => Math.ceil(Number(item.y) + Number(item.height)))),
  };
}

export function resizeLayoutCanvas(requested: CanvasSize, items: LayoutRectangle[]): CanvasSize {
  const minimum = minimumCanvasSize(items);
  return {
    width: Math.round(clamp(requested.width, minimum.width, 2400)),
    height: Math.round(clamp(requested.height, minimum.height, 1600)),
  };
}

export function fitCanvasZoom(canvas: CanvasSize, viewport: CanvasSize) {
  return clamp(
    Math.min((viewport.width - 64) / canvas.width, (viewport.height - 64) / canvas.height),
    0.1,
    3,
  );
}
