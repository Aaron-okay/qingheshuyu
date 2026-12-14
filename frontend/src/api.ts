import { paperFocus, practiceFocus } from './assessment/studyPlan';
import { feedback } from './uiFeedback';

let csrfToken = '';
let sessionVersion = 0;
let authenticated = false;
let sessionExpired = false;
export const SESSION_EXPIRED_EVENT = 'lab:session-expired';

export class ApiError extends Error {
  constructor(
    message: string,
    public status: number,
  ) {
    super(message);
  }
}
export class SessionExpiredError extends ApiError {
  constructor() {
    super('登录已失效，请重新登录', 401);
  }
}
export class PasswordChangeRequiredError extends ApiError {
  constructor(message: string) {
    super(message, 403);
  }
}
export function hasActiveSession() {
  return authenticated;
}

function isSignIn(path: string) {
  return path === '/auth/session' || path === '/auth/login' || path === '/auth/student-login';
}

function usesLogin(path: string) {
  return (
    !isSignIn(path) && path !== '/auth/csrf' && path !== '/health' && !path.startsWith('/display/')
  );
}

function resetSessionState() {
  paperFocus.value = null;
  practiceFocus.value = '';
  csrfToken = '';
  authenticated = false;
  sessionVersion++;
}

function requireCurrentSession(path: string, version: number) {
  if (usesLogin(path) && (sessionExpired || version !== sessionVersion))
    throw new SessionExpiredError();
}

function expireSession(): never {
  resetSessionState();
  sessionExpired = true;
  window.dispatchEvent(new Event(SESSION_EXPIRED_EVENT));
  throw new SessionExpiredError();
}

async function assertResponse(response: Response, path: string, version: number, fallback: string) {
  requireCurrentSession(path, version);
  if (response.ok) return;
  if (response.status === 401 && usesLogin(path) && (path !== '/auth/me' || authenticated))
    expireSession();
  const failure = (await response.json().catch(() => null)) as {
    code?: string;
    message?: string;
  } | null;
  requireCurrentSession(path, version);
  if (response.status === 403 && usesLogin(path) && failure?.code === 'INVALID_CSRF')
    expireSession();
  if (response.status === 403 && failure?.code === 'PASSWORD_CHANGE_REQUIRED')
    throw new PasswordChangeRequiredError(failure.message ?? '请先修改临时密码。');
  throw new ApiError(failure?.message ?? fallback, response.status);
}

export async function refreshCsrf() {
  const version = sessionVersion;
  const response = await fetch('/api/auth/csrf', {
    credentials: 'same-origin',
    cache: 'no-store',
  });
  if (!response.ok) throw new ApiError('无法连接后端服务', response.status);
  const { token } = (await response.json()) as { token: string };
  if (sessionVersion === version) csrfToken = token;
}
export async function request<Result>(
  path: string,
  method = 'GET',
  body?: unknown,
  options?: { signal?: AbortSignal; keepalive?: boolean; loginTrace?: string },
): Promise<Result> {
  const version = sessionVersion;
  requireCurrentSession(path, version);
  if (method !== 'GET' && !csrfToken) await refreshCsrf();
  requireCurrentSession(path, version);
  const headers: Record<string, string> = {};
  if (method !== 'GET') headers['X-CSRF-TOKEN'] = csrfToken;
  if (options?.loginTrace) headers['X-Login-Trace'] = options.loginTrace;
  if (body && !(body instanceof FormData)) headers['Content-Type'] = 'application/json';
  const response = await fetch('/api' + path, {
    method,
    keepalive: options?.keepalive,
    signal: options?.signal,
    credentials: 'same-origin',
    cache: 'no-store',
    headers,
    body: body instanceof FormData ? body : body ? JSON.stringify(body) : undefined,
  });
  await assertResponse(response, path, version, '无法连接服务，请稍后重试');
  const contents = await response.text();
  requireCurrentSession(path, version);
  const result = (contents ? JSON.parse(contents) : undefined) as Result;
  if (isSignIn(path)) {
    resetSessionState();
    sessionExpired = false;
    authenticated = true;
  } else if (path === '/auth/me') authenticated = true;
  else if (path === '/auth/logout' || path === '/auth/password') {
    resetSessionState();
    try {
      for (const key of Object.keys(sessionStorage))
        if (key.startsWith('qh:exam:')) sessionStorage.removeItem(key);
    } catch {
      /* browser storage is disabled */
    }
  }
  return result;
}
export async function runAction(action: () => Promise<unknown>, successMessage?: string) {
  try {
    await action();
    if (successMessage) feedback.success(successMessage);
    return true;
  } catch (error) {
    if (!(error instanceof SessionExpiredError))
      feedback.error(error instanceof Error ? error.message : '操作未完成');
    return false;
  }
}

export async function downloadFile(path: string, filename: string, payload?: unknown) {
  const version = sessionVersion;
  requireCurrentSession(path, version);
  const withPayload = payload !== undefined;
  if (withPayload && !csrfToken) await refreshCsrf();
  requireCurrentSession(path, version);
  const response = await fetch('/api' + path, {
    credentials: 'same-origin',
    cache: 'no-store',
    ...(withPayload
      ? {
          method: 'POST',
          headers: {
            'X-CSRF-TOKEN': csrfToken,
            ...(payload instanceof FormData ? {} : { 'Content-Type': 'application/json' }),
          },
          body: payload instanceof FormData ? payload : JSON.stringify(payload),
        }
      : {}),
  });
  await assertResponse(response, path, version, '文件下载失败，请稍后重试');
  const file = await response.blob();
  requireCurrentSession(path, version);
  saveDownload(file, filename);
}

export function saveDownload(contents: Blob, filename: string) {
  const url = URL.createObjectURL(contents);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}
