import { ApiError } from './api';

export function loginTraceCode() {
  const bytes = crypto.getRandomValues(new Uint8Array(8));
  return `L-${Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0'))
    .join('')
    .toUpperCase()}`;
}

export function loginIssue(cause: unknown) {
  if (cause instanceof ApiError) {
    if (cause.status === 401) return '账号、答题编号或密码不正确，请核对后重试。';
    if (cause.status === 429) return '登录尝试过多，请约五分钟后再试。';
    if (cause.status === 403) return '登录页面可能已过期，请刷新后再试。';
    if (cause.status >= 500) return '登录服务暂时不可用，请稍后重试。';
    return '登录请求未能完成，请检查输入后重试。';
  }
  return '无法连接登录服务，请检查网络后重试。';
}
