import type { LayoutItem } from './types';
type Pair = [string, string];
export type Rule = {
  kind: '同桌' | '分开' | '前排' | '指定区域';
  a: string;
  b: string;
  zone: string[];
};
export function buildRules(items: LayoutItem[], rules: Rule[], students: string[]) {
  const seats = new Map(items.map((i) => [i.id!, i]));
  const front = [...new Set(items.map((i) => +i.y))].sort((a, b) => a - b).slice(0, 2);
  const near = (x: string, y: string) => {
    const l = seats.get(x),
      r = seats.get(y);
    if (!l || !r) return false;
    return (
      Math.abs(+l.y + l.height / 2 - r.y - r.height / 2) < Math.min(l.height, r.height) * 0.46 &&
      Math.abs(+l.x + l.width / 2 - r.x - r.width / 2) < (Number(l.width) + Number(r.width)) * 0.72
    );
  };
  function accepts(r: Rule, used: Map<string, string>) {
    const x = used.get(r.a),
      y = used.get(r.b);
    if (!x) return true;
    if (r.kind === '前排') return front.includes(Number(seats.get(x)?.y));
    if (r.kind === '指定区域') return r.zone.includes(x);
    return !y || near(x, y) === (r.kind === '同桌');
  }
  const related = new Map(
    students.map((id) => [id, rules.filter((r) => r.a === id || r.b === id)]),
  );
  function solve(ids: string[], pins: string[], before: Pair[], fillOnly: boolean, rotate = false) {
    const used = new Map(before.filter((p) => fillOnly || pins.includes(p[1])));
    const taken = new Set([...pins, ...used.values()]);
    const remaining = students.filter((s) => !used.has(s));
    const constrained = remaining
      .filter((s) => related.get(s)!.length)
      .sort((a, b) => related.get(b)!.length - related.get(a)!.length);
    const plain = remaining.filter((s) => !related.get(s)!.length);
    const available = ids.filter((i) => !taken.has(i));
    if (available.length < remaining.length) return '可用机位不足，请检查故障、停用或锁定的空位。';
    if (rules.some((r) => !accepts(r, used)))
      return '保留的座位与规则冲突，请解锁冲突机位或改用智能重排。';
    const prior = new Map(before);
    let tries = 0;
    function search(n: number): boolean {
      if (n === constrained.length) return true;
      const s = constrained[n],
        prev = prior.get(s);
      for (const id of rotate
        ? available.filter((k) => k !== prev).concat(prev && available.includes(prev) ? [prev] : [])
        : prev && available.includes(prev)
          ? [prev, ...available.filter((k) => k !== prev)]
          : available) {
        if (taken.has(id)) continue;
        if (++tries > 40000) return false;
        used.set(s, id);
        if (related.get(s)!.every((r) => accepts(r, used))) {
          taken.add(id);
          if (search(n + 1)) return true;
          taken.delete(id);
        }
        used.delete(s);
      }
      return false;
    }
    if (!search(0))
      return tries > 40000
        ? '组合过多，未找到方案。请缩小规则范围再试。'
        : '规则无法同时满足，请检查相邻关系、指定区域及锁定机位。';
    for (const s of plain) {
      const old = prior.get(s);
      if (!rotate && old && available.includes(old) && !taken.has(old)) {
        taken.add(old);
        used.set(s, old);
      }
    }
    const free = available.filter((id) => !taken.has(id));
    for (const s of plain) {
      if (used.has(s)) continue;
      if (rotate && free[0] === prior.get(s)) {
        if (free.length > 1) free.push(free.shift()!);
        else {
          const other = plain.find(
            (q) => used.has(q) && prior.get(q) !== free[0] && used.get(q) !== prior.get(s),
          );
          if (other) {
            const old = used.get(other)!;
            used.set(other, free.shift()!);
            free.push(old);
          }
        }
      }
      used.set(s, free.shift()!);
    }
    return Array.from(used.entries());
  }
  return {
    solve,
    conflicts: (pairs: Pair[]) => {
      const used = new Map(pairs);
      return rules.filter((r) => !accepts(r, used));
    },
  };
}
