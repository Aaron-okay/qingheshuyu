export function randomUuid() {
  // randomUUID is unavailable on ordinary HTTP origins.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('');
  return [
    hex.slice(0, 8),
    hex.slice(8, 12),
    hex.slice(12, 16),
    hex.slice(16, 20),
    hex.slice(20),
  ].join('-');
}

export const dateString = (date = new Date()) => {
  const parts = new Intl.DateTimeFormat('en-CA', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    timeZone: 'Asia/Shanghai',
  }).formatToParts(date);
  const values = Object.fromEntries(parts.map((part) => [part.type, part.value]));
  return `${values.year}-${values.month}-${values.day}`;
};
export const dateTime = (timestamp: string) =>
  new Date(timestamp).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' });
export const clockTime = (timestamp?: string | null) =>
  timestamp
    ? new Date(timestamp).toLocaleTimeString('zh-CN', {
        hour: '2-digit',
        minute: '2-digit',
        timeZone: 'Asia/Shanghai',
      })
    : '—';
export const statusLabel = (status: string) =>
  ({
    scheduled: '待上课',
    in_progress: '上课中',
    completed: '已完成',
    cancelled: '已取消',
    good: '好',
    reminded: '提醒后改善',
    failed: '未通过',
    pending_confirmation: '待确认',
    todo: '待完成',
    submitted: '待复核',
    exempted: '已豁免',
    correct: '正确',
    incorrect: '错误',
    partial: '部分正确',
    no_answer: '未回答',
    unclear: '待核实',
    talking: '交谈吵闹',
    disruption: '影响课堂',
    off_task: '偏离任务',
    device_misuse: '设备使用不当',
    positive: '表现积极',
    recovered: '提醒后改善',
    other: '其他',
  })[status] || status;
