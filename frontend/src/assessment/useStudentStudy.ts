import { onUnmounted, ref, watch, type Ref } from 'vue';
import { request } from '../api';

interface StudySnapshot {
  favorites: string[];
}

export function useStudentStudy(
  attemptId: Ref<string>,
  readable: Ref<boolean>,
  submitted: Ref<boolean>,
) {
  const ready = ref(false);
  const loadError = ref('');
  const favoriteError = ref('');
  const favorites = ref(new Set<string>());
  const favoritePending = ref(new Set<string>());
  let generation = 0;
  const endpoint = (id: string) => `/student-assessment/attempts/${id}`;

  async function load() {
    const run = ++generation;
    const id = attemptId.value;
    ready.value = false;
    loadError.value = '';
    favorites.value.clear();
    favoritePending.value.clear();
    if (!id || !readable.value) return;
    try {
      const study = await request<StudySnapshot>(`${endpoint(id)}/study`);
      if (generation !== run) return;
      favorites.value = new Set(study.favorites);
      ready.value = true;
    } catch (error) {
      if (generation === run)
        loadError.value = error instanceof Error ? error.message : '收藏读取失败';
    }
  }
  async function toggleFavorite(key: string) {
    if (!ready.value || favoritePending.value.has(key)) return;
    const run = generation;
    const id = attemptId.value;
    favoritePending.value.add(key);
    favoriteError.value = '';
    try {
      const { favorite } = await request<{ favorite: boolean }>(
        `${endpoint(id)}/favorites/${encodeURIComponent(key)}`,
        'PUT',
        { favorite: !favorites.value.has(key) },
      );
      if (generation !== run) return;
      if (favorite) favorites.value.add(key);
      else favorites.value.delete(key);
    } catch (error) {
      if (generation === run)
        favoriteError.value = error instanceof Error ? error.message : '收藏更新失败，请重试';
    } finally {
      if (generation === run) favoritePending.value.delete(key);
    }
  }
  watch([attemptId, readable, submitted], () => void load(), { immediate: true });
  onUnmounted(() => {
    ++generation;
  });
  return {
    ready,
    loadError,
    favoriteError,
    favorites,
    favoritePending,
    load,
    toggleFavorite,
  };
}
