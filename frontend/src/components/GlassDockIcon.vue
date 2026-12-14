<script setup lang="ts">
import type { Component } from 'vue';

defineProps<{ icon: Component }>();
</script>

<template>
  <span class="glass-dock-icon" aria-hidden="true">
    <component :is="icon" class="glass-dock-fill" />
    <component :is="icon" />
  </span>
</template>
