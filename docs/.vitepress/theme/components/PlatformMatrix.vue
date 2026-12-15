<script setup lang="ts">
import { computed } from 'vue';
import { useData, withBase } from 'vitepress';

const { lang } = useData();
const zh = computed(() => lang.value.startsWith('zh'));
const prefix = computed(() => (zh.value ? '/zh' : ''));

const rows = computed(() => [
  {
    name: 'Web',
    icon: '🌐',
    pkg: '@anti-skydive/core',
    hooks: zh.value ? 'DOM 捕获阶段：click / pointer / key / input / submit / history' : 'DOM capture: click / pointer / key / input / submit / history',
    status: 'stable',
    link: `${prefix.value}/guide/getting-started`,
  },
  {
    name: 'React',
    icon: '⚛️',
    pkg: '@anti-skydive/react',
    hooks: '<SkydiveProvider>, useSkydiveGuard, useOnSkydive',
    status: 'stable',
    link: '/api/react',
  },
  {
    name: 'Node',
    icon: '🖥️',
    pkg: '@anti-skydive/node',
    hooks: zh.value ? '按客户端统计请求频率 + Express 中间件' : 'Per-client request rate + Express middleware',
    status: 'stable',
    link: '/api/node',
  },
  {
    name: 'iOS',
    icon: '📱',
    pkg: 'AntiSkydive (SwiftPM)',
    hooks: zh.value ? 'UIKit UIWindow 事件 + SwiftUI 修饰符' : 'UIKit UIWindow events + SwiftUI modifier',
    status: 'preview',
    link: `${prefix.value}/platforms/ios`,
  },
  {
    name: 'Android',
    icon: '🤖',
    pkg: 'dev.antiskydive:anti-skydive',
    hooks: zh.value ? 'Window.Callback 触摸 / 按键拦截' : 'Window.Callback touch / key interception',
    status: 'preview',
    link: `${prefix.value}/platforms/android`,
  },
]);
</script>

<template>
  <section class="matrix">
    <h2>{{ zh ? '一套概念，覆盖所有平台' : 'One contract, every platform' }}</h2>
    <p class="sub">
      {{
        zh
          ? '同样的 SkydiveDetectedError、onSkydive、阈值与 throw / event / report 模式。'
          : 'Same SkydiveDetectedError, onSkydive, thresholds and throw / event / report modes.'
      }}
    </p>
    <div class="grid">
      <a v-for="r in rows" :key="r.name" :href="withBase(r.link)" class="card">
        <div class="head">
          <span class="icon">{{ r.icon }}</span>
          <strong>{{ r.name }}</strong>
          <span :class="['badge', r.status]">{{ r.status }}</span>
        </div>
        <code>{{ r.pkg }}</code>
        <p>{{ r.hooks }}</p>
      </a>
    </div>
  </section>
</template>

<style scoped>
.matrix {
  max-width: 1152px;
  margin: 48px auto 0;
  padding: 0 24px;
}
@media (min-width: 640px) {
  .matrix {
    padding: 0 48px;
  }
}
@media (min-width: 960px) {
  .matrix {
    padding: 0 64px;
  }
}
h2 {
  font-size: 24px;
  font-weight: 700;
  margin: 0 0 4px;
}
.sub {
  color: var(--vp-c-text-2);
  margin: 0 0 20px;
}
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 16px;
}
.card {
  display: block;
  border: 1px solid var(--vp-c-divider);
  background: var(--vp-c-bg-soft);
  border-radius: 12px;
  padding: 16px;
  color: inherit;
  text-decoration: none;
  transition: border-color 0.2s;
}
.card:hover {
  border-color: var(--vp-c-brand-1);
}
.head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
.badge {
  margin-left: auto;
  font-size: 11px;
  padding: 1px 8px;
  border-radius: 999px;
  text-transform: uppercase;
  letter-spacing: 0.04em;
}
.badge.stable {
  background: rgba(16, 185, 129, 0.15);
  color: #10b981;
}
.badge.preview {
  background: rgba(245, 158, 11, 0.15);
  color: #f59e0b;
}
code {
  font-size: 12px;
}
.card p {
  font-size: 13px;
  color: var(--vp-c-text-2);
  margin: 8px 0 0;
  line-height: 1.5;
}
</style>
