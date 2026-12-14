<script setup lang="ts">
import { Palette, Check, Cloud } from 'lucide-vue-next';
import { themes, themeState, selectedTheme, selectTheme } from '../themes';
</script>
<template>
  <el-popover placement="top-start" :width="300" trigger="click" popper-class="theme-popover">
    <template #reference>
      <button
        class="theme-switch-trigger"
        type="button"
        aria-label="切换主题"
        :disabled="themeState.saving"
      >
        <Palette :size="18" /><span>{{ selectedTheme.label }}</span>
      </button>
    </template>
    <div class="theme-picker">
      <h3>换一种课堂心情</h3>
      <button
        v-for="theme in themes"
        :key="theme.name"
        :class="['theme-choice', theme.name]"
        :aria-pressed="themeState.name === theme.name"
        :disabled="themeState.saving"
        @click="selectTheme(theme.name)"
      >
        <Cloud v-if="theme.name === 'cloud'" color="#187fdb" :size="36" /><img
          v-else
          :src="`/themes/${theme.name}/brand.png`"
          alt=""
        />
        <span
          ><strong>{{ theme.label }}</strong
          ><small>{{ theme.description }}</small></span
        >
        <Check v-if="themeState.name === theme.name" :size="18" />
      </button>
      <small>选择会保存到你的账号。</small>
    </div>
  </el-popover>
</template>
