<script setup lang="ts">
import type { ProjectionSeat } from '../projectionTypes';

const props = defineProps<{ seats: ProjectionSeat[]; width: number; height: number }>();
function position(seat: ProjectionSeat) {
  return {
    left: `${(seat.x / props.width) * 100}%`,
    top: `${(seat.y / props.height) * 100}%`,
    width: `${(seat.width / props.width) * 100}%`,
    height: `${(seat.height / props.height) * 100}%`,
    transform: `rotate(${seat.rotation}deg)`,
  };
}
</script>

<template>
  <div
    class="public-seat-map"
    :style="{ aspectRatio: `${width} / ${height}` }"
    role="list"
    aria-label="投屏座位"
  >
    <div
      v-for="(seat, index) in seats"
      :key="index"
      class="public-seat"
      :class="{ 'public-seat-empty': !seat.studentName }"
      :style="position(seat)"
      role="listitem"
    >
      <span v-if="seat.seatLabel || seat.deviceCode" class="public-seat-code">
        {{ [seat.seatLabel, seat.deviceCode].filter(Boolean).join(' · ') }}
      </span>
      <strong>{{ seat.studentName || '空位' }}</strong>
    </div>
  </div>
</template>

<style scoped>
.public-seat-map {
  position: relative;
  width: 100%;
  container-type: inline-size;
}
.public-seat {
  position: absolute;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  text-align: center;
  overflow: hidden;
  border: 1px solid #aebfb3;
  border-radius: 8px;
  background: #fffdfa;
  color: #18362b;
  line-height: 1.25;
}
.public-seat strong {
  max-width: 100%;
  overflow-wrap: anywhere;
  font-size: clamp(12px, 2.02cqi, 30px);
}
.public-seat-code {
  max-width: 100%;
  color: #3d594e;
  font-size: clamp(9px, 1.24cqi, 18px);
}
.public-seat-empty {
  border-style: dashed;
  background: #edf0ea;
  color: #42574d;
}
</style>
