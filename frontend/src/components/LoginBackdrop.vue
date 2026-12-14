<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';

const props = defineProps<{ paused: boolean }>();
const pageHidden = ref(document.hidden);
const suspended = computed(() => props.paused || pageHidden.value);
const particles = Array.from({ length: 24 }, (_, index) => ({
  left: `${4 + ((index * 37) % 89)}%`,
  top: `${45 + ((index * 19) % 49)}%`,
  size: `${index % 4 === 0 ? 3 : 2}px`,
  delay: `${-(index * 1.7)}s`,
  duration: `${14 + (index % 6) * 3}s`,
}));
function updateVisibility() {
  pageHidden.value = document.hidden;
}
onMounted(() => document.addEventListener('visibilitychange', updateVisibility));
onUnmounted(() => document.removeEventListener('visibilitychange', updateVisibility));
</script>

<template>
  <div class="login-backdrop" :class="{ 'is-suspended': suspended }" aria-hidden="true">
    <img
      class="mountain-landscape"
      src="/login/mountain-dawn.png"
      alt=""
      fetchpriority="high"
      decoding="async"
    />
    <div class="horizon-glow" />
    <div class="cloud-mist cloud-mist-far" />
    <div class="cloud-mist cloud-mist-near" />
    <svg class="light-streams" viewBox="0 0 1536 1024" preserveAspectRatio="xMidYMid slice">
      <defs>
        <filter id="login-light-glow" x="-30%" y="-40%" width="160%" height="180%">
          <feGaussianBlur stdDeviation="3" />
        </filter>
      </defs>
      <path
        class="light-stream light-stream-glow"
        d="M 675 1035 C 535 965, 96 953, 132 833 S 359 714, 573 676 S 532 651, 510 638"
        filter="url(#login-light-glow)"
      />
      <path
        class="light-stream"
        d="M 675 1035 C 535 965, 96 953, 132 833 S 359 714, 573 676 S 532 651, 510 638"
      />
    </svg>
    <span
      v-for="(particle, index) in particles"
      :key="index"
      class="light-particle"
      :style="{
        left: particle.left,
        top: particle.top,
        '--particle-size': particle.size,
        '--particle-delay': particle.delay,
        '--particle-duration': particle.duration,
      }"
    />
  </div>
</template>

<style scoped>
.login-backdrop {
  position: absolute;
  inset: 0;
  overflow: hidden;
  z-index: -1;
  background: #071426;
  pointer-events: none;
}
.mountain-landscape {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: center;
}
.horizon-glow {
  position: absolute;
  left: 22%;
  top: 49%;
  width: 24%;
  height: 20%;
  background: radial-gradient(ellipse, #ffd9a522, transparent 70%);
  animation: sunrise-breathe 12s ease-in-out infinite alternate;
}
.cloud-mist {
  position: absolute;
  left: -15%;
  width: 130%;
  height: 28%;
  background:
    radial-gradient(ellipse at 26% 52%, #b6d9eb21, transparent 35%),
    radial-gradient(ellipse at 64% 64%, #aecde519, transparent 32%);
  filter: blur(24px);
  animation: mist-drift 32s ease-in-out infinite alternate;
}
.cloud-mist-far {
  bottom: 17%;
  opacity: 0.55;
}
.cloud-mist-near {
  bottom: -2%;
  animation-duration: 44s;
  animation-direction: alternate-reverse;
}
.light-streams {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
}
.light-stream {
  fill: none;
  stroke: #b2ffff;
  stroke-width: 1.4;
  stroke-linecap: round;
  stroke-dasharray: 24 1230;
  animation: light-flow 13s linear infinite;
  opacity: 0.82;
}
.light-stream-glow {
  stroke: #3fe8ff;
  stroke-width: 8;
  opacity: 0.55;
}
.light-particle {
  position: absolute;
  width: var(--particle-size);
  height: var(--particle-size);
  border-radius: 50%;
  background: #c5faff;
  box-shadow: 0 0 9px 2px #5cdbff50;
  animation: particle-rise var(--particle-duration) linear var(--particle-delay) infinite;
  opacity: 0;
}
.is-suspended *,
.is-suspended *::before,
.is-suspended *::after {
  animation-play-state: paused !important;
}
@keyframes sunrise-breathe {
  from {
    opacity: 0.35;
    transform: scale(0.9);
  }
  to {
    opacity: 0.85;
    transform: scale(1.12);
  }
}
@keyframes mist-drift {
  from {
    transform: translate3d(-3%, 0, 0);
  }
  to {
    transform: translate3d(4%, -5%, 0);
  }
}
@keyframes light-flow {
  from {
    stroke-dashoffset: 0;
  }
  to {
    stroke-dashoffset: -1254;
  }
}
@keyframes particle-rise {
  0% {
    transform: translate3d(0, 18px, 0);
    opacity: 0;
  }
  18% {
    opacity: 0.65;
  }
  75% {
    opacity: 0.4;
  }
  100% {
    transform: translate3d(24px, -85px, 0);
    opacity: 0;
  }
}
</style>
