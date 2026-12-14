export type BurstTier = 'sparks' | 'fireworks';
export interface BurstOrigin {
  x: number;
  y: number;
  radius: number;
}
export function createFireworks(canvas: HTMLCanvasElement) {
  const context = canvas.getContext('2d');
  if (!context) return { emit: (_origins: BurstOrigin[], _tier: BurstTier) => {}, clear: () => {} };
  const palette = ['#a3691a', '#d38c24', '#f2c74b', '#e5a83e', '#427f6c', '#73aa97', '#f0d17b'];
  let frame: number | undefined;

  const star = (x: number, y: number, radius: number, angle: number) => {
    context.beginPath();
    for (let index = 0; index < 8; index++) {
      const length = index % 2 ? radius * 0.27 : radius;
      const ray = angle + (index * Math.PI) / 4;
      const pointX = x + Math.cos(ray) * length;
      const pointY = y + Math.sin(ray) * length;
      if (index === 0) context.moveTo(pointX, pointY);
      else context.lineTo(pointX, pointY);
    }
    context.closePath();
    context.fill();
  };

  const emit = (origins: BurstOrigin[], tier: BurstTier) => {
    if (!context || !origins.length) return;
    if (frame) cancelAnimationFrame(frame);
    const bounds = canvas.getBoundingClientRect();
    const scale = Math.min(window.devicePixelRatio || 1, 2);
    canvas.width = Math.ceil(bounds.width * scale);
    canvas.height = Math.ceil(bounds.height * scale);
    context.setTransform(scale, 0, 0, scale, 0, 0);
    const bursts = origins.map((origin, index) => {
      const rays = tier === 'fireworks' ? (index === 0 ? 47 : 31) : 18;
      const radius = origin.radius;
      const delay = index * 0.16;
      const sparks = Array.from({ length: rays }, (_, sparkIndex) => {
        const ray = (sparkIndex / rays) * Math.PI * 2 + Math.random() * 0.17;
        const speed = (tier === 'fireworks' ? 2.45 : 2.1) * radius * (0.43 + Math.random() * 0.57);
        return {
          ray,
          speed,
          color: palette[sparkIndex % palette.length],
          size: 1 + Math.random() * 1.8,
          lifetime: 0.73 + Math.random() * 0.4,
          star: sparkIndex % 9 === 0,
        };
      });
      return { ...origin, delay, sparks };
    });
    const start = performance.now();
    canvas.dataset.effect = tier;
    canvas.dataset.phase = 'launch';

    const paint = (now: number) => {
      const elapsed = (now - start) / 1000;
      if (elapsed >= 0.38) canvas.dataset.phase = 'burst';
      context.clearRect(0, 0, bounds.width, bounds.height);
      context.lineCap = 'round';
      for (const burst of bursts) {
        const { x, y, radius } = burst;
        const age = elapsed - burst.delay;
        if (age < 0 || age > 1.22) continue;
        if (tier === 'fireworks' && age < 0.82) {
          const growth = 1 - Math.pow(1 - age / 0.82, 2.1);
          context.globalAlpha = 0.68 * (1 - age / 0.82);
          context.strokeStyle = '#d9a43d';
          context.lineWidth = 1.6;
          context.beginPath();
          context.arc(x, y, 10 + (radius * 1.12 - 10) * growth, 0, 2 * Math.PI);
          context.stroke();
          if (age < 0.4) {
            const glow = context.createRadialGradient(x, y, 0, x, y, 29);
            glow.addColorStop(0, '#f3c754c0');
            glow.addColorStop(1, '#f5cf6200');
            context.fillStyle = glow;
            context.fillRect(x - 29, y - 29, 58, 58);
            context.fillStyle = '#ce962b';
            star(x, y, 13 * (1 - age / 0.5), Math.PI / 8);
          }
        }
        for (const spark of burst.sparks) {
          if (age >= spark.lifetime) continue;
          const travel = (limit: number) =>
            ((1 - Math.exp(-2.25 * Math.max(limit, 0))) * spark.speed) / 2.25;
          const tip = travel(age);
          const tail = travel(age - 0.13);
          const horizontal = Math.cos(spark.ray);
          const vertical = Math.sin(spark.ray);
          const drop = 31 * age * age;
          const atX = x + horizontal * tip;
          const atY = y + vertical * tip + drop;
          const length = 1 - Math.max(0, age - 0.2) / (spark.lifetime - 0.2);
          context.globalAlpha = 0.96 * Math.max(0, length);
          context.strokeStyle = spark.color;
          context.lineWidth = spark.size * 0.78;
          context.beginPath();
          context.moveTo(x + horizontal * tail, y + vertical * tail + drop * 0.68);
          context.lineTo(atX, atY);
          context.stroke();
          context.fillStyle = spark.color;
          if (spark.star) star(atX, atY, spark.size * 2.2, spark.ray);
          else context.fillRect(atX - spark.size / 2, atY - spark.size / 2, spark.size, spark.size);
        }
      }
      context.globalAlpha = 1;
      if (elapsed < (tier === 'fireworks' ? 1.56 : 1.24)) frame = requestAnimationFrame(paint);
      else {
        context.clearRect(0, 0, bounds.width, bounds.height);
        delete canvas.dataset.effect;
        delete canvas.dataset.phase;
        frame = undefined;
      }
    };
    frame = requestAnimationFrame(paint);
  };
  return {
    emit,
    clear() {
      if (frame) cancelAnimationFrame(frame);
      frame = undefined;
      context.clearRect(0, 0, canvas.width, canvas.height);
      delete canvas.dataset.effect;
      delete canvas.dataset.phase;
    },
  };
}
