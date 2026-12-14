import { computed, reactive } from 'vue';
import { request, runAction } from './api';

export type ThemeName = 'doodle' | 'sunshine' | 'cloud';
export const themes: { name: ThemeName; label: string; description: string }[] = [
  { name: 'doodle', label: '校园涂鸦', description: '奶油纸感 · 手绘与珊瑚橘' },
  { name: 'sunshine', label: '晴空校园', description: '晴空蓝 · 阳光黄与课堂插画' },
  { name: 'cloud', label: '青禾云境', description: '冰川蓝 · 青碧色与轻透留白' },
];
const valid = (v: string | null): ThemeName => themes.find((t) => t.name === v)?.name || 'doodle';
const cachedTheme = localStorage.getItem('lab-ui-theme');
export const themeState = reactive({
  name: valid(cachedTheme),
  saving: false,
});
export const selectedTheme = computed(
  () => themes.find((theme) => theme.name === themeState.name)!,
);
export const themeAsset = (filename: string) =>
  `/themes/${themeState.name === 'cloud' ? 'sunshine' : themeState.name}/${filename}`;

function applyTheme(name: ThemeName) {
  themeState.name = name;
  document.documentElement.dataset.theme = name;
  localStorage.setItem('lab-ui-theme', name);
}
applyTheme(themeState.name);

export async function loadTheme() {
  const preference = await request<{ theme: ThemeName }>('/preferences/theme');
  applyTheme(valid(preference.theme));
}

export async function selectTheme(name: ThemeName) {
  if (themeState.saving || name === themeState.name) return;
  themeState.saving = true;
  await runAction(async () => {
    const preference = await request<{ theme: ThemeName }>('/preferences/theme', 'PUT', {
      theme: name,
    });
    applyTheme(preference.theme);
  }, '主题已保存');
  themeState.saving = false;
}
