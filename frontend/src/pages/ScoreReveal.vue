<script setup lang="ts">
import { Trophy } from 'lucide-vue-next';
defineProps<{
  average: string;
  best: number;
  full: number;
  count: number;
  mode: string;
  excellent: string;
  pass: string;
}>();
</script>

<template>
  <section role="status" class="reveal">
    <div class="crest">
      <svg viewBox="0 0 200 96" aria-hidden="true">
        <g
          v-for="side in [1, -1]"
          :key="side"
          :transform="side === 1 ? '' : 'translate(200) scale(-1 1)'"
        >
          <path d="M85 87 Q25 75 32 13" fill="none" stroke="currentColor" stroke-width="1.6" />
          <path
            v-for="i in 6"
            :key="i"
            d="M32 28 Q17 21 24 6 Q32 13 32 28 M32 28 Q35 10 45 11 Q44 21 32 28"
            :transform="'rotate(' + -(i - 1) * 12 + ' 98 21)'"
            fill="currentColor"
          />
        </g>
      </svg>
      <Trophy class="cup" />
    </div>
    <h2>{{ mode === 'exam' ? '考试' : '练习' }}成绩揭晓</h2>
    <p>全班 {{ count }} 人已出分 · 按个人最高分统计</p>
    <div class="numbers">
      <div>
        班级平均分<strong>{{ average }}</strong>
      </div>
      <div>
        全班最高分<strong>{{ best }}</strong>
      </div>
      <div>
        满分人数<strong>{{ full }}</strong>
      </div>
    </div>
    <div class="rates">
      及格率 <b>{{ pass }}</b
      >　 · 　优秀率 <b>{{ excellent }}</b>
    </div>
  </section>
</template>

<style scoped>
.reveal {
  position: absolute;
  inset: 4.3cqw 1cqw 0.8cqw;
  z-index: 12;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  background:
    radial-gradient(ellipse at 50% 20%, #1a4168, transparent 58%),
    linear-gradient(160deg, #0e1f38, #071120 73%);
  flex-direction: column;
  animation: exit 3s both;
  pointer-events: none;
  text-align: center;
}
.reveal::before,
.reveal::after {
  position: absolute;
  content: '';
  height: 26cqw;
  width: 140%;
  border-radius: 50%;
  border-top: 1px solid #66cfff60;
  bottom: -17cqw;
  transform: rotate(-5deg);
  box-shadow: 0 -1cqw 5cqw #2a87fb27;
}
.reveal::after {
  transform: rotate(5deg);
}
.crest {
  width: 14cqw;
  position: relative;
  color: #ffdb88;
  animation: rise 0.62s both;
}
.crest .cup {
  position: absolute;
  width: 5.5cqw;
  height: 5.5cqw;
  top: 0;
  left: 50%;
  transform: translateX(-50%);
  fill: #efb74976;
  stroke-width: 1.3;
  filter: drop-shadow(0 0.25cqw 0.8cqw #ffc87042);
}
.reveal h2 {
  color: #fff;
  margin: 0.55cqw 0 0;
  font-size: 3.32cqw;
  letter-spacing: 0.12em;
  font-weight: 800;
  line-height: 1.3;
  animation: rise 0.5s 0.08s both;
}
.reveal p,
.rates {
  font-size: 1.28cqw;
  line-height: 1.5;
  margin: 0.75cqw 0 0;
  color: #c4d8f2;
}
.numbers {
  display: grid;
  grid-template-columns: repeat(3, 20cqw);
  margin: 3cqw 0 1.7cqw;
  color: #d5e5fd;
  font-size: 1.6cqw;
  line-height: 1.4;
}
.numbers > div {
  animation: rise 0.55s 0.26s both;
}
.numbers > div + div {
  border-left: 1px solid #a9cdff4a;
  animation-delay: 0.4s;
}
.numbers > div:last-child {
  animation-delay: 0.53s;
}
.numbers strong {
  display: block;
  font-size: 4.65cqw;
  color: white;
  line-height: 1.24;
}
.numbers > div:nth-child(2) strong {
  color: #ffda89;
}
.numbers > div:nth-child(3) strong {
  color: #80edd1;
}
.rates {
  animation: rise 0.45s 0.65s both;
}
.rates b {
  color: #fff;
  font-size: 1.58cqw;
}
@keyframes rise {
  from {
    transform: translateY(0.85cqw);
    opacity: 0;
  }
}
@keyframes exit {
  0%,
  86% {
    opacity: 1;
  }
  100% {
    opacity: 0;
  }
}
</style>
