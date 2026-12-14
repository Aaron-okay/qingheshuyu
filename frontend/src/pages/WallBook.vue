<template>
  <svg class="book" viewBox="0 0 900 720" aria-hidden="true">
    <defs>
      <radialGradient id="sky">
        <stop stop-color="#398bfc" stop-opacity=".58" />
        <stop offset="1" stop-color="#114ad7" stop-opacity="0" />
      </radialGradient>
      <linearGradient id="sheet" x2=".15" y2="1">
        <stop stop-color="#67aaff" />
        <stop offset=".44" stop-color="#d6faff" />
        <stop offset=".7" stop-color="#92d6ff" />
        <stop offset="1" stop-color="#3277cf" />
      </linearGradient>
      <linearGradient id="edge">
        <stop stop-color="#3182ee" />
        <stop offset=".75" stop-color="#aeefff" />
        <stop offset="1" stop-color="#fff" />
      </linearGradient>
      <linearGradient id="flight" x2=".8" y2=".6">
        <stop stop-color="#4ba6fc" />
        <stop offset=".55" stop-color="white" />
        <stop offset="1" stop-color="#65defb" />
      </linearGradient>
      <g id="wing">
        <path
          d="M32 605 Q232 531 435 598 L435 615 Q230 550 25 619Z"
          fill="#143f80"
          stroke="#5ce4ff"
          stroke-width="3"
        />
        <path
          v-for="i in 9"
          :key="i"
          :d="
            'M435 600 Q355 ' +
            (475 - i * 10) +
            ' ' +
            (41 + i * 14) +
            ' ' +
            (603 - i * 11) +
            ' Q206 ' +
            (513 - i * 8) +
            ' 435 600Z'
          "
          fill="url(#sheet)"
          stroke="#e8ffff"
          stroke-width=".75"
        />
        <path d="M435 600 Q355 360 170 448 Q340 447 435 600" fill="url(#edge)" />
      </g>
    </defs>
    <ellipse cx="480" cy="475" rx="500" ry="322" fill="url(#sky)" />
    <g fill="none" stroke="#53cdff" stroke-width="1" class="wave">
      <path
        v-for="i in 8"
        :key="i"
        :opacity="0.1 + i * 0.05"
        :d="'M-1200 660 Q-850 ' + (350 + i * 24) + ' -350 634 T435 600'"
      />
    </g>
    <g class="glow">
      <use href="#wing" />
      <use href="#wing" transform="translate(870 0) scale(-1 1)" />
      <path
        class="leaf"
        d="M435 600 Q423 365 560 327 Q688 286 729 196 C669 403 482 386 435 600"
        fill="url(#flight)"
        stroke="#dcfeff"
      />
      <path
        class="trail"
        d="M450 502 C455 325 651 281 610 218 S405 286 523 286 Q661 284 751 162"
        fill="none"
        stroke="#95f5ff"
        stroke-width="2.6"
      />
    </g>
    <g class="plane">
      <path fill="url(#flight)" d="M585 111 L841 36 709 187 669 138Z" />
      <path fill="#2c75c4" d="M669 138 L841 36 658 198Z" />
      <path fill="#92c9fa" d="M658 198 L688 148 841 36Z" />
      <path fill="white" d="M688 148 L841 36 742 191Z" />
      <circle cx="841" cy="36" r="4" fill="#ffeaba" style="filter: drop-shadow(0 0 8px orange)" />
    </g>
  </svg>
</template>
<style scoped>
.book {
  position: absolute;
  width: 54%;
  right: 1%;
  bottom: 1%;
  overflow: visible;
  pointer-events: none;
}
.glow,
.trail {
  filter: drop-shadow(0 0 8px #2fbcff);
}
@media (prefers-reduced-motion: no-preference) {
  .plane {
    animation:
      takeoff 1.6s ease-out both,
      hovering 5s 1.6s ease-in-out infinite;
  }
  .trail {
    stroke-dasharray: 1200;
    animation: trace 2s ease-out both;
  }
  .leaf {
    transform-origin: 435px 600px;
    animation: turn 1.2s ease-out both;
  }
  .wave {
    animation: hovering 7s ease-in-out infinite;
  }
}
@keyframes turn {
  from {
    transform: rotate(43deg) scaleY(0.1);
    opacity: 0;
  }
}
@keyframes trace {
  from {
    stroke-dashoffset: 1200;
  }
  to {
    stroke-dashoffset: 0;
  }
}
@keyframes takeoff {
  from {
    transform: translate(-250px, 305px);
    opacity: 0;
  }
}
@keyframes hovering {
  50% {
    transform: translateY(-11px);
  }
}
</style>
