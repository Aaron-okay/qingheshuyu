<script setup lang="ts">
import { Monitor } from 'lucide-vue-next';
defineProps<{ title: string; description?: string }>();
</script>
<template>
  <div class="empty-state">
    <Monitor :size="32" />
    <h3>{{ title }}</h3>
    <p>{{ description }}</p>
    <slot />
  </div>
</template>
