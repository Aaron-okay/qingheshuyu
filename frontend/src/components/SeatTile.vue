<script setup lang="ts">
import { LockKeyhole, TriangleAlert, Power, Plus } from 'lucide-vue-next';
import type { LayoutItem } from '../types';
defineProps<{ item: LayoutItem; name?: string; pin: boolean }>();
</script>
<template>
  <div class="tile" aria-hidden="true">
    <div class="device">
      <svg viewBox="0 0 44 40" fill="none">
        <path d="M18 25h8l1.5 8h-11z" fill="currentColor" opacity=".48" />
        <rect x="11" y="32" width="22" height="3.2" rx="1.6" fill="currentColor" />
        <rect x="2" y="3" width="40" height="26" rx="5.6" fill="currentColor" />
        <rect x="4.7" y="5.6" width="34.6" height="20" rx="3.3" fill="white" />
        <g v-if="name && !pin && item.usable && item.fault_status !== 'fault'">
          <rect x="5" y="6" width="34" height="19.3" rx="3" fill="currentColor" opacity=".13" />
          <circle cx="30" cy="11.7" r="3" fill="#ffb840" />
          <path
            d="M5 21L14 13.5Q16 12 18 14L31 25.4H8Q5 25.4 5 22Z"
            fill="currentColor"
            opacity=".49"
          />
          <path
            d="M13 25.4L23 17Q25 15.3 27 17L34 21L39 18V22Q39 25.4 36 25.4Z"
            fill="currentColor"
            opacity=".85"
          />
        </g>
      </svg>
      <div v-if="item.fault_status === 'fault' || !item.usable || pin || !name" class="symbol">
        <TriangleAlert v-if="item.fault_status === 'fault'" /><Power
          v-else-if="!item.usable"
        /><LockKeyhole v-else-if="pin" /><Plus v-else />
      </div>
    </div>
    <div class="copy">
      <div class="code">{{ item.label || item.device_code || item.deviceCode }}</div>
      <div class="student" :class="{ long: (name || '').length > 3 }">
        {{
          item.fault_status === 'fault'
            ? '故障'
            : !item.usable
              ? '停用'
              : name || (pin ? '预留' : '空位')
        }}
      </div>
    </div>
  </div>
</template>
<style scoped>
.tile {
  display: grid;
  grid-template-columns: 31% minmax(0, 1fr);
  width: 100%;
  height: 100%;
  align-items: center;
  gap: 3%;
  padding: 0 5%;
  box-sizing: border-box;
  pointer-events: none;
  color: var(--pc);
}
.device {
  position: relative;
  width: min(100%, 70cqh);
  margin: auto;
}
.device > svg {
  display: block;
  width: 100%;
}
.symbol {
  position: absolute;
  inset: 20% 30% 42%;
  display: grid;
  place-items: center;
}
.symbol svg {
  width: 100%;
  height: 100%;
  stroke-width: 2.8;
}
.copy {
  min-width: 0;
  display: grid;
  gap: 4cqh;
  text-align: left;
}
.code,
.student {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  line-height: 1.15;
}
.code {
  font: 650 min(11.6cqw, 23cqh) / 1.1 system-ui;
  font-variant-numeric: tabular-nums;
  color: var(--sub);
}
.student {
  font-weight: 750;
  font-size: min(14.8cqw, 34cqh);
  color: var(--who);
}
.student.long {
  font-size: min(11.4cqw, 30cqh);
}
@container (aspect-ratio < 1.18) {
  .tile {
    display: flex;
    flex-direction: column;
    justify-content: center;
    gap: 0;
  }
  .device {
    width: min(40cqw, 40cqh);
  }
  .copy {
    width: 100%;
    text-align: center;
  }
  .student {
    font-size: min(21cqw, 25cqh);
  }
}
</style>
