import { computed, reactive } from 'vue';
import { request } from './api';
import type { Catalogs, CurrentUser } from './types';

function emptyCatalogs(): Catalogs {
  return { terms: [], classes: [], courses: [], rooms: [], periods: [] };
}

export const appState = reactive<{
  user: CurrentUser | null;
  catalogs: Catalogs;
  termId: string;
}>({
  user: null,
  termId: localStorage.getItem('lab-term-id') || '',
  catalogs: emptyCatalogs(),
});
export function clearWorkspaceAccount() {
  appState.user = null;
  appState.catalogs = emptyCatalogs();
}
export const selectedTerm = computed(() =>
  appState.catalogs.terms.find((term) => term.id === appState.termId),
);
export const termClasses = computed(() =>
  appState.catalogs.classes.filter((schoolClass) => schoolClass.term_id === appState.termId),
);
export const termPeriods = computed(() =>
  appState.catalogs.periods.filter((period) => period.term_id === appState.termId),
);
export async function loadCatalogs() {
  appState.catalogs = await request<Catalogs>('/catalogs');
  if (!appState.catalogs.terms.some((term) => term.id === appState.termId))
    appState.termId = appState.catalogs.terms[0]?.id || '';
  localStorage.setItem('lab-term-id', appState.termId);
}
