<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref } from 'vue';
import { APP_BRAND_LOCKUP, APP_BRAND_NAME, APP_BRAND_TAGLINE } from '../brand';
import classroomPoster from '../assets/login-classroom.webp';
import classroomVideo from '../assets/login-classroom.mp4';

const motionPreference = window.matchMedia('(prefers-reduced-motion: reduce)');
const allowMotion = ref(false);
const classroomMotion = ref<HTMLVideoElement>();

async function syncMotion() {
  allowMotion.value = !motionPreference.matches;
  await nextTick();
  const video = classroomMotion.value;
  if (!video) return;
  if (document.hidden) video.pause();
  else void video.play().catch(() => undefined);
}

onMounted(() => {
  void syncMotion();
  motionPreference.addEventListener('change', syncMotion);
  document.addEventListener('visibilitychange', syncMotion);
});
onUnmounted(() => {
  motionPreference.removeEventListener('change', syncMotion);
  document.removeEventListener('visibilitychange', syncMotion);
});
</script>

<template>
  <main class="campus-login">
    <div class="campus-login-scene" aria-hidden="true">
      <img :src="classroomPoster" alt="" width="904" height="992" />
      <video
        v-if="allowMotion"
        ref="classroomMotion"
        :src="classroomVideo"
        :poster="classroomPoster"
        muted
        playsinline
        loop
        preload="metadata"
        disablepictureinpicture
      ></video>
      <p class="campus-login-caption"><span>推开一扇窗，</span><span>也推开更大的世界。</span></p>
    </div>
    <div class="campus-login-panel">
      <header class="campus-login-brand">
        <img :src="APP_BRAND_LOCKUP" :alt="APP_BRAND_NAME" width="430" height="358" />
        <p>{{ APP_BRAND_TAGLINE }}</p>
      </header>
      <div class="campus-login-content">
        <h1 id="campus-login-title">登录</h1>
        <p class="campus-login-intro">学生使用答题编号和口令；教师与管理员使用工作账号。</p>
        <slot />
      </div>
    </div>
  </main>
</template>

<style src="./campus-login.css"></style>
