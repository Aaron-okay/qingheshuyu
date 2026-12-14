import { ref, watch, type Ref } from 'vue';
import {
  emptyDraftHistory,
  readTabDrafts,
  writeTabDrafts,
  type DraftHistory,
} from './tabDraftStorage';

export function useTabDrafts(
  attemptId: Ref<string>,
  readable: Ref<boolean>,
  writable: Ref<boolean>,
) {
  const drafts = ref(new Map<string, DraftHistory>());
  const storageError = ref(false);
  function history(key: string) {
    return drafts.value.get(key) ?? emptyDraftHistory;
  }
  function persist() {
    try {
      writeTabDrafts(window.sessionStorage, attemptId.value, drafts.value);
      storageError.value = false;
    } catch {
      storageError.value = true;
    }
  }
  function setHistory(key: string, value: DraftHistory) {
    if (!writable.value || !attemptId.value || !key) return;
    if (value.commands.length) drafts.value.set(key, value);
    else drafts.value.delete(key);
    persist();
  }
  function discard() {
    if (!attemptId.value) return;
    drafts.value.clear();
    persist();
  }
  watch(
    [attemptId, readable],
    ([id, canRead]) => {
      drafts.value = new Map();
      storageError.value = false;
      if (!id || !canRead) return;
      try {
        drafts.value = readTabDrafts(window.sessionStorage, id);
      } catch {
        storageError.value = true;
      }
    },
    { immediate: true },
  );
  return { history, setHistory, discard, storageError };
}
