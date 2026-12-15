<script setup lang="ts">
import morning from '../assets/morning.webp';
import { APP_BRAND_NAME } from '../brand';
</script>

<template>
  <main class="campus-login">
    <img
      class="morning-art"
      :src="morning"
      :alt="APP_BRAND_NAME + ' · 为学生终生发展奠基！'"
      fetchpriority="high"
    />
    <div class="campus-login-panel">
      <h1 id="campus-login-title">
        欢迎登录<svg viewBox="0 0 66 54" aria-hidden="true">
          <path
            d="M2 52Q19 47 30 24T64 4M14 46Q17 29 13 22Q23 34 14 46M18 44Q32 28 49 37Q31 31 18 44"
            fill="#779a54"
            stroke="#779a54"
          />
          <g fill="#d69a1f">
            <path
              v-for="i in 5"
              :key="i"
              d="M0 0Q-6 -6 0 -11Q5 -5 0 0M2 2Q9 -2 14 2Q8 7 2 2"
              :transform="
                'translate(' +
                (25 + i * i * 1.22) +
                ' ' +
                (5 + (6 - i) ** 2 * 0.82) +
                ') rotate(' +
                i * 10 +
                ')'
              "
            />
          </g>
        </svg>
      </h1>
      <p class="campus-login-intro">教师与学生共用此入口</p>
      <slot />
    </div>
  </main>
</template>
<style src="./campus-login.css"></style>
