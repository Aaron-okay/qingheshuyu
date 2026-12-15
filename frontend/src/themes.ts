// Shared by every role. Do not overwrite saved account or browser preferences.
export const themeState = { name: 'cloud' } as const;
document.documentElement.dataset.theme = themeState.name;
