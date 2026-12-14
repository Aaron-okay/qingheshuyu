import { ref, onBeforeUnmount, onMounted } from 'vue';
import { request, ApiError } from './api';
import type { Rule } from './seatRules';
export type Snapshot = { pairs: [string, string][]; locks: string[] };
export type Variant = { name: string; snap: Snapshot; auto?: boolean };
export type Workspace = { locks: string[]; rules: Rule[]; variants: Variant[] };
type Local = Workspace & {
  plan: string;
  draft: Snapshot | null;
  revision?: number;
  pending?: boolean;
};
type Cloud = { revision: number; state?: Workspace };
const empty = (): Workspace => ({ locks: [], rules: [], variants: [] });
const pick = (s: Partial<Workspace>): Workspace => ({
  locks: s.locks || [],
  rules: s.rules || [],
  variants: s.variants || [],
});
const clone = <T>(s: T): T => JSON.parse(JSON.stringify(s));
const nonempty = (w: Workspace) => !!(w.locks.length || w.rules.length || w.variants.length);
const equal = (a: Workspace, b: Workspace) => JSON.stringify(pick(a)) === JSON.stringify(pick(b));
function merge(remote: Workspace, local: Workspace): Workspace {
  const out = clone(remote);
  out.locks = Array.from(new Set([...remote.locks, ...local.locks]));
  for (const rule of local.rules) {
    if (
      !out.rules.some(
        (r) =>
          r.a === rule.a &&
          r.b === rule.b &&
          r.kind === rule.kind &&
          JSON.stringify(r.zone) === JSON.stringify(rule.zone),
      )
    )
      out.rules.push(rule);
  }
  for (const v of local.variants) {
    if (
      out.variants.some(
        (o) => o.name === v.name && JSON.stringify(o.snap) === JSON.stringify(v.snap),
      )
    )
      continue;
    let name = v.name,
      n = 1;
    while (out.variants.some((o) => o.name === name)) name = v.name + ' · 合并 ' + n++;
    out.variants.push({ ...v, name });
  }
  return out;
}
type Session = {
  key: string;
  url: string;
  local: Local;
  busy?: Promise<boolean>;
  other?: Cloud;
  bad?: boolean;
};
export function useSeatCloud(apply: (s: Workspace) => void) {
  const message = ref('正在同步'),
    conflict = ref(false),
    detail = ref(''),
    offline = ref(false);
  let active: Session | undefined;
  function status(s: Session, text: string, err = false) {
    if (s !== active) return;
    message.value = text;
    offline.value = err;
    conflict.value = !!s.other;
  }
  function cache(s: Session) {
    if (s.bad) return;
    try {
      localStorage.setItem(s.key, JSON.stringify(s.local));
    } catch {
      status(s, '本机缓存不可用', true);
    }
  }
  function detach() {
    active = undefined;
    conflict.value = false;
    offline.value = false;
    message.value = '正在同步';
  }
  function open(key: string, url: string): Local {
    detach();
    let local: Local = { ...empty(), draft: null, plan: '', revision: 0, pending: false };
    const s: Session = { key, url, local };
    active = s;
    try {
      const raw = localStorage.getItem(key);
      if (raw) {
        const old = JSON.parse(raw);
        if (
          !old ||
          !Array.isArray(old.locks) ||
          !Array.isArray(old.variants) ||
          !Array.isArray(old.rules || [])
        )
          throw Error();
        if (old.revision == null && !localStorage.getItem(key + ':before-cloud'))
          localStorage.setItem(key + ':before-cloud', raw);
        s.local = local = {
          ...old,
          ...pick(old),
          revision: old.revision ?? 0,
          pending: old.pending ?? nonempty(pick(old)),
        };
      }
    } catch {
      s.bad = true;
      status(s, '本机数据无法读取，已暂停同步', true);
    }
    return clone(local);
  }
  function change(data: Local) {
    const s = active;
    if (!s || s.bad) return;
    const dirty = !equal(data, s.local);
    s.local = { ...clone(data), revision: s.local.revision, pending: s.local.pending || dirty };
    cache(s);
    if (s.local.pending && !s.other) void sync();
  }
  function adopt(s: Session, c: Cloud) {
    const state = c.state || empty();
    const different = !equal(state, s.local);
    s.local = { ...s.local, ...clone(state), revision: c.revision, pending: false };
    if (active === s) {
      if (different) apply(clone(state));
      cache(s);
    }
  }
  async function work(s: Session): Promise<boolean> {
    try {
      status(s, '正在同步');
      const c = await request<Cloud>(s.url);
      if (active !== s) return false;
      if (!Number.isSafeInteger(c.revision) || c.revision < 0 || (c.revision > 0 && !c.state))
        throw Error('响应异常');
      if (c.revision < (s.local.revision || 0)) {
        s.local.pending = true;
        cache(s);
      }
      if (!s.local.pending || equal(s.local, c.state || empty())) adopt(s, c);
      else if (s.local.revision !== c.revision) {
        s.other = c;
        const r = c.state || empty();
        const count = (v: Workspace) =>
          v.rules.length +
          ' 条规则、' +
          v.locks.length +
          ' 个锁定、' +
          v.variants.length +
          ' 套方案及历史';
        detail.value =
          '本机：' +
          count(s.local) +
          '。云端：' +
          count(r) +
          '。合并会保留双方的规则和锁定，同名不同内容的方案将另存。';
        status(s, '有其他版本，请处理', true);
        return false;
      }
      while (s.local.pending && active === s) {
        const state = clone(pick(s.local)),
          revision = s.local.revision || 0;
        const result = await request<{ revision: number }>(s.url, 'PUT', { revision, state });
        if (result.revision !== revision + 1) throw Error('版本不一致');
        s.local.revision = result.revision;
        s.local.pending = !equal(state, s.local);
        if (active === s) cache(s);
      }
      status(s, '已同步 · v' + s.local.revision);
      return active === s;
    } catch (e) {
      if (
        e instanceof ApiError &&
        e.status === 409 &&
        active === s &&
        s.local.pending &&
        !e.message.includes('布局')
      ) {
        status(s, '版本变化，重新同步', true);
        window.setTimeout(() => {
          if (active === s && !s.other) void sync();
        }, 700);
      } else
        status(s, e instanceof ApiError && e.status === 400 ? e.message : '暂未同步 · 重试', true);
      return false;
    }
  }
  async function sync(): Promise<boolean> {
    const s = active;
    if (!s || s.bad || s.other) return false;
    if (!s.busy)
      s.busy = work(s).finally(() => {
        s.busy = undefined;
      });
    const ok = await s.busy;
    if (ok && active === s && s.local.pending) return sync();
    return ok && active === s;
  }
  function resolve(mode: 'cloud' | 'merge') {
    const s = active;
    if (!s?.other) return;
    const other = s.other;
    try {
      localStorage.setItem(s.key + ':conflict:' + Date.now(), JSON.stringify(s.local));
    } catch {
      status(s, '无法备份冲突数据', true);
      return;
    }
    s.other = undefined;
    if (mode === 'cloud') adopt(s, other);
    else {
      const state = merge(other.state || empty(), s.local);
      s.local = { ...s.local, ...clone(state), pending: true, revision: other.revision };
      apply(state);
      cache(s);
    }
    conflict.value = false;
    void sync();
  }
  // Import unopened legacy workspaces only into empty cloud slots. Existing
  // cloud revisions require a foreground conflict decision, never a blind PUT.
  const migration = ref('');
  let scanning = false,
    disposed = false;
  async function migrate(account: number) {
    if (scanning || disposed || !account) return;
    scanning = true;
    let imported = 0,
      held = 0;
    try {
      const keys = Object.keys(localStorage).filter(
        (k) => /^qh-seat-v1:\d+:\d+:\d+:\d+$/.test(k) && k.split(':')[1] === String(account),
      );
      for (const k of keys) {
        if (disposed) break;
        if (active?.key === k) continue;
        try {
          const raw = localStorage.getItem(k);
          if (!raw) continue;
          const old = JSON.parse(raw);
          if (old.revision != null || !nonempty(pick(old))) continue;
          const [, owner, c, r, l] = k.split(':');
          const url = '/classes/' + c + '/seating/workspace/' + r + '/' + l + '?account=' + owner;
          if (!localStorage.getItem(k + ':before-cloud'))
            localStorage.setItem(k + ':before-cloud', raw);
          const remote = await request<Cloud>(url);
          if (disposed || active?.key === k || localStorage.getItem(k) !== raw) continue;
          if (remote.revision !== 0 && !equal(pick(old), remote.state || empty())) {
            held++;
            continue;
          }
          const rev =
            remote.revision ||
            (await request<{ revision: number }>(url, 'PUT', { revision: 0, state: pick(old) }))
              .revision;
          if (rev > 0 && localStorage.getItem(k) === raw && active?.key !== k) {
            localStorage.setItem(k, JSON.stringify({ ...old, revision: rev, pending: false }));
            imported++;
          }
        } catch {
          held++;
        }
      }
      migration.value =
        (imported ? '已迁移其他 ' + imported + ' 份排座设置。' : '') +
        (held
          ? '另有 ' + held + ' 份旧设置保留在本机，请切换到对应班级和机房检查权限、布局或版本冲突。'
          : '');
    } catch {
      migration.value = '无法读取本机旧设置，请检查浏览器存储权限。';
    } finally {
      scanning = false;
    }
  }

  let timer: number | undefined;
  function refresh() {
    if (document.visibilityState === 'visible') void sync();
  }
  onMounted(() => {
    timer = window.setInterval(refresh, 30000);
    window.addEventListener('focus', refresh);
    window.addEventListener('online', refresh);
  });
  onBeforeUnmount(() => {
    disposed = true;
    detach();
    clearInterval(timer);
    window.removeEventListener('focus', refresh);
    window.removeEventListener('online', refresh);
  });
  return {
    migrate,
    migration,
    open,
    detach,
    change,
    sync,
    resolve,
    message,
    offline,
    detail,
    conflict,
  };
}
