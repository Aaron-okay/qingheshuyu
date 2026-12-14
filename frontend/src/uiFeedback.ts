import { ElMessage } from 'element-plus';

type FeedbackKind = 'success' | 'error' | 'warning' | 'info';
type FeedbackChannel = 'login';
const visibleMessages = new Map<FeedbackChannel, ReturnType<typeof ElMessage>>();

function notify(type: FeedbackKind, message: string, channel?: FeedbackChannel) {
  if (channel) visibleMessages.get(channel)?.close();
  const notice = ElMessage({
    type,
    message,
    grouping: !channel,
    showClose: true,
    offset: 24,
    duration: type === 'error' ? 5000 : 2800,
    onClose: () => {
      if (channel && visibleMessages.get(channel) === notice) visibleMessages.delete(channel);
    },
  });
  if (channel) visibleMessages.set(channel, notice);
}

export const feedback = {
  success: (message: string, channel?: FeedbackChannel) => notify('success', message, channel),
  error: (message: string, channel?: FeedbackChannel) => notify('error', message, channel),
  warning: (message: string) => notify('warning', message),
  info: (message: string) => notify('info', message),
};
