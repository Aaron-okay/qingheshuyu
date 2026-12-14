import { ref } from 'vue';
// Short-lived handoff between views; never put study history in URLs.
export const paperFocus = ref<{ chapter: string; knowledge: string } | null>(null);
export const practiceFocus = ref('');
export function exportSummary(title: string, lines: string[]) {
  const url = URL.createObjectURL(
    new Blob(['\uFEFF青禾书语 · ' + title + '\n\n' + lines.join('\n') + '\n'], {
      type: 'text/plain;charset=utf-8',
    }),
  );
  const link = document.createElement('a');
  link.href = url;
  link.download = '青禾书语-' + title + '.txt';
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 10000);
}
