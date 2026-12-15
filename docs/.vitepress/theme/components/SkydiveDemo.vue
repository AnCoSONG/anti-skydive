<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, shallowRef, watch } from 'vue';
import { useData } from 'vitepress';
import {
  createSkydiveGuard,
  isSkydiveError,
  onSkydive,
  type SkydiveDetectedError,
  type SkydiveGuard,
  type SkydiveMode,
} from '@anti-skydive/core';

const { lang } = useData();
const zh = computed(() => lang.value.startsWith('zh'));
const t = (en: string, cn: string) => (zh.value ? cn : en);

const arena = ref<HTMLElement | null>(null);
const cursor = reactive({ x: 40, y: 40, visible: false });
const mode = ref<SkydiveMode>('event');
const block = ref(true);
const running = ref<'idle' | 'human' | 'bot'>('idle');
const flash = ref(false);
const lastError = shallowRef<SkydiveDetectedError | null>(null);
const counts = reactive({ events: 0, blocked: 0, accepted: 0, detections: 0 });
const cart = ref(0);
const typed = ref('');

interface LogLine {
  id: number;
  at: string;
  text: string;
  level: 'info' | 'warn' | 'error';
}
const log = ref<LogLine[]>([]);
let logId = 0;
function push(text: string, level: LogLine['level'] = 'info') {
  const d = new Date();
  const at = `${d.toLocaleTimeString([], { hour12: false })}.${String(d.getMilliseconds()).padStart(3, '0')}`;
  log.value = [{ id: logId++, at, text, level }, ...log.value].slice(0, 60);
}

let guard: SkydiveGuard | null = null;
let offGlobal: (() => void) | null = null;
let abort = { stopped: false };

function onWindowError(e: ErrorEvent) {
  if (isSkydiveError(e.error)) {
    e.preventDefault();
    push(t('throw mode: uncaught SkydiveDetectedError reached window.onerror', 'throw 模式：未捕获的 SkydiveDetectedError 到达 window.onerror'), 'error');
  }
}
function onWindowSkydive() {
  push(t('event mode: window received "skydive" CustomEvent', 'event 模式：window 收到 "skydive" CustomEvent'), 'warn');
}

function installGuard() {
  guard?.stop();
  if (!arena.value) return;
  guard = createSkydiveGuard({
    target: arena.value,
    mode: mode.value,
    block: block.value,
    blockForMs: 1500,
    cooldownMs: 600,
    source: 'demo-checkout',
    observe: ['click', 'pointerdown', 'pointermove', 'keydown', 'submit'],
    report: (err) => push(t(`report mode: queued beacon ${JSON.stringify({ detector: err.detector, speedup: err.speedup?.toFixed(1) })}`, `report 模式：已上报 ${JSON.stringify({ detector: err.detector, speedup: err.speedup?.toFixed(1) })}`), 'warn'),
  });
}

onMounted(() => {
  offGlobal = onSkydive((err) => {
    counts.detections++;
    lastError.value = err;
    flash.value = true;
    setTimeout(() => (flash.value = false), 450);
    push(`onSkydive → ${err.name}: ${err.detector} — ${err.reason}`, 'error');
  });
  window.addEventListener('error', onWindowError);
  window.addEventListener('skydive', onWindowSkydive);
  installGuard();
});

onBeforeUnmount(() => {
  abort.stopped = true;
  guard?.stop();
  offGlobal?.();
  window.removeEventListener('error', onWindowError);
  window.removeEventListener('skydive', onWindowSkydive);
});

watch([mode, block], () => {
  installGuard();
  push(t(`guard re-created: mode=${mode.value}, block=${block.value}`, `守卫已重建：mode=${mode.value}, block=${block.value}`));
});

// Wrap app handlers so we can count what the "app" actually received.
function appClick(label: string) {
  counts.accepted++;
  if (label === 'add') cart.value++;
  if (label === 'remove') cart.value = Math.max(0, cart.value - 1);
}
function appKey(e: KeyboardEvent) {
  counts.accepted++;
  if (e.key.length === 1) typed.value = (typed.value + e.key).slice(-24);
}
function appSubmit() {
  counts.accepted++;
  push(t('app: order submitted', '应用：订单已提交'));
}
function countAll() {
  counts.events++;
}

// ---------------------------------------------------------------- simulation

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));
const rand = (a: number, b: number) => a + Math.random() * (b - a);

function centerOf(sel: string) {
  const root = arena.value!;
  const el = root.querySelector<HTMLElement>(sel)!;
  const a = root.getBoundingClientRect();
  const b = el.getBoundingClientRect();
  return { el, x: b.left + b.width / 2 + rand(-6, 6), y: b.top + b.height / 2 + rand(-4, 4), ax: a.left, ay: a.top };
}

function firePointer(el: Element, type: string, x: number, y: number) {
  const Ctor = typeof PointerEvent === 'function' && type.startsWith('pointer') ? PointerEvent : MouseEvent;
  const ev = new Ctor(type, { bubbles: true, cancelable: true, clientX: x, clientY: y, pointerType: 'mouse' } as PointerEventInit);
  const ok = el.dispatchEvent(ev);
  if (type === 'click' && (!ok || ev.defaultPrevented)) counts.blocked++;
  return ok;
}

function moveCursor(x: number, y: number) {
  const a = arena.value!.getBoundingClientRect();
  cursor.x = x - a.left;
  cursor.y = y - a.top;
}

async function humanMoveTo(sel: string, stop: { stopped: boolean }) {
  const { el, x, y, ax, ay } = centerOf(sel);
  const sx = cursor.x + ax;
  const sy = cursor.y + ay;
  const steps = Math.round(rand(18, 30));
  const bend = rand(-60, 60);
  for (let i = 1; i <= steps && !stop.stopped; i++) {
    const p = i / steps;
    const e = p * p * (3 - 2 * p);
    const px = sx + (x - sx) * e + Math.sin(p * Math.PI) * bend * 0.4 + rand(-1, 1);
    const py = sy + (y - sy) * e + Math.sin(p * Math.PI) * bend + rand(-1, 1);
    moveCursor(px, py);
    firePointer(el.ownerDocument.elementFromPoint(px, py) ?? arena.value!, 'pointermove', px, py);
    await sleep(rand(12, 24));
  }
  return { el, x, y };
}

async function runHuman() {
  stopRun();
  const stop = (abort = { stopped: false });
  running.value = 'human';
  cursor.visible = true;
  push(t('🧑 human: started (natural paths, 300-900ms between actions)', '🧑 人类：开始（自然轨迹，动作间隔 300-900ms）'));
  const plan = ['#btn-add', '#btn-add', '#field', '#btn-remove', '#btn-add', '#btn-submit'];
  for (const sel of plan) {
    if (stop.stopped) break;
    const { el, x, y } = await humanMoveTo(sel, stop);
    await sleep(rand(80, 220));
    if (sel === '#field') {
      firePointer(el, 'pointerdown', x, y);
      firePointer(el, 'click', x, y);
      (el as HTMLInputElement).focus();
      for (const ch of 'skydive?') {
        if (stop.stopped) break;
        await sleep(rand(90, 260));
        el.dispatchEvent(new KeyboardEvent('keydown', { key: ch, bubbles: true, cancelable: true }));
      }
    } else {
      firePointer(el, 'pointerdown', x, y);
      await sleep(rand(50, 110));
      firePointer(el, 'click', x, y);
    }
    await sleep(rand(300, 900));
  }
  running.value = 'idle';
  push(t('🧑 human: done — no detections expected', '🧑 人类：结束 —— 预期没有任何检测'));
}

async function runBot() {
  stopRun();
  const stop = (abort = { stopped: false });
  running.value = 'bot';
  cursor.visible = true;
  push(t('🪂 skydive: started (~26x human speed, teleporting cursor)', '🪂 Skydive：开始（约 26 倍人类速度，光标瞬移）'));
  const plan = ['#btn-add', '#btn-remove', '#btn-add', '#btn-add', '#field', '#btn-add', '#btn-remove', '#btn-add', '#btn-submit', '#btn-add', '#btn-add', '#btn-submit'];
  for (let round = 0; round < 3 && !stop.stopped; round++) {
    for (const sel of plan) {
      if (stop.stopped) break;
      const { el, x, y } = centerOf(sel);
      moveCursor(x, y);
      firePointer(el, 'pointerdown', x, y);
      firePointer(el, 'click', x, y);
      if (sel === '#field') {
        for (const ch of 'buy-now') {
          el.dispatchEvent(new KeyboardEvent('keydown', { key: ch, bubbles: true, cancelable: true }));
          await sleep(7);
        }
      }
      if (sel === '#btn-submit') {
        arena.value!.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
      }
      await sleep(15);
    }
  }
  running.value = 'idle';
  push(t('🪂 skydive: done', '🪂 Skydive：结束'));
}

function stopRun() {
  abort.stopped = true;
  running.value = 'idle';
}

function resetAll() {
  stopRun();
  guard?.reset();
  Object.assign(counts, { events: 0, blocked: 0, accepted: 0, detections: 0 });
  cart.value = 0;
  typed.value = '';
  lastError.value = null;
  log.value = [];
  cursor.visible = false;
}

const errJson = computed(() => (lastError.value ? JSON.stringify(lastError.value.toJSON(), (k, v) => (k === 'findings' ? `[${(v as unknown[]).length} findings]` : typeof v === 'number' ? Math.round(v * 100) / 100 : v), 2) : ''));
</script>

<template>
  <div class="skydive-demo" :class="{ flash }">
    <div class="toolbar">
      <button class="run human" :disabled="running !== 'idle'" @click="runHuman">🧑 {{ t('Run as human', '模拟人类') }}</button>
      <button class="run bot" :disabled="running !== 'idle'" @click="runBot">🪂 {{ t('Run as Skydive (26x)', '模拟 Skydive（26 倍速）') }}</button>
      <button class="ghost" @click="stopRun" :disabled="running === 'idle'">■ {{ t('Stop', '停止') }}</button>
      <button class="ghost" @click="resetAll">↺ {{ t('Reset', '重置') }}</button>
      <span class="spacer" />
      <label>
        mode
        <select v-model="mode">
          <option value="event">event</option>
          <option value="throw">throw</option>
          <option value="report">report</option>
        </select>
      </label>
      <label><input type="checkbox" v-model="block" /> block</label>
    </div>

    <div class="body">
      <div ref="arena" class="arena" @pointerdown="countAll" @keydown="countAll">
        <div class="shop">
          <div class="shop-title">🛒 {{ t('Demo checkout', '演示结算页') }} <span class="hint">{{ t('(you can click here yourself too)', '（你也可以亲手点击试试）') }}</span></div>
          <form @submit.prevent="appSubmit">
            <div class="row">
              <button id="btn-add" type="button" @click="appClick('add')">＋ {{ t('Add to cart', '加入购物车') }}</button>
              <button id="btn-remove" type="button" @click="appClick('remove')">－ {{ t('Remove', '移除') }}</button>
              <span class="cart">{{ t('Cart', '购物车') }}: <b>{{ cart }}</b></span>
            </div>
            <input id="field" :placeholder="t('Coupon code', '优惠码')" :value="typed" @keydown="appKey" readonly />
            <button id="btn-submit" type="submit" class="primary">{{ t('Place order', '提交订单') }}</button>
          </form>
        </div>
        <div v-show="cursor.visible" class="cursor" :class="running" :style="{ transform: `translate(${cursor.x}px, ${cursor.y}px)` }">
          <svg width="18" height="18" viewBox="0 0 24 24"><path d="M3 2l7 19 2.5-7.5L20 11z" fill="currentColor" stroke="#fff" stroke-width="1.5" /></svg>
        </div>
        <div v-if="block && lastError && flash" class="blocked-badge">⛔ {{ t('blocked', '已拦截') }}</div>
      </div>

      <div class="side">
        <div class="stats">
          <div><span>{{ t('events', '事件') }}</span><b>{{ counts.events }}</b></div>
          <div><span>{{ t('accepted', '放行') }}</span><b class="ok">{{ counts.accepted }}</b></div>
          <div><span>{{ t('blocked', '拦截') }}</span><b class="bad">{{ counts.blocked }}</b></div>
          <div><span>{{ t('detections', '检测') }}</span><b class="bad">{{ counts.detections }}</b></div>
        </div>
        <div class="error-card" v-if="lastError">
          <div class="err-title">
            SkydiveDetectedError
            <span v-if="lastError.speedup" class="speed">≈ {{ lastError.speedup.toFixed(1) }}× {{ t('human', '人类速度') }}</span>
          </div>
          <pre>{{ errJson }}</pre>
        </div>
        <div class="error-card idle" v-else>
          {{ t('No skydive detected yet. Try both simulations, or click the buttons really fast.', '尚未检测到 skydive。试试两种模拟，或者自己疯狂连点按钮。') }}
        </div>
      </div>
    </div>

    <ol class="log">
      <li v-for="l in log" :key="l.id" :class="l.level"><span class="at">{{ l.at }}</span>{{ l.text }}</li>
    </ol>
  </div>
</template>

<style scoped>
.skydive-demo {
  border: 1px solid var(--vp-c-divider);
  border-radius: 14px;
  padding: 14px;
  margin: 16px 0;
  background: var(--vp-c-bg-soft);
  transition: box-shadow 0.25s, border-color 0.25s;
}
.skydive-demo.flash {
  border-color: var(--skydive-danger);
  box-shadow: 0 0 0 3px rgba(225, 29, 72, 0.25);
}
.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  margin-bottom: 12px;
  font-size: 14px;
}
.toolbar .spacer {
  flex: 1;
}
.toolbar button,
.toolbar select {
  border: 1px solid var(--vp-c-divider);
  border-radius: 8px;
  padding: 6px 12px;
  background: var(--vp-c-bg);
  font-weight: 600;
  cursor: pointer;
}
.toolbar button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.run.human {
  border-color: var(--skydive-ok);
  color: var(--skydive-ok);
}
.run.bot {
  background: var(--skydive-danger) !important;
  border-color: var(--skydive-danger) !important;
  color: #fff;
}
.toolbar label {
  display: inline-flex;
  gap: 6px;
  align-items: center;
}
.body {
  display: grid;
  grid-template-columns: 1fr;
  gap: 12px;
}
@media (min-width: 760px) {
  .body {
    grid-template-columns: 1.2fr 1fr;
  }
}
.arena {
  position: relative;
  min-height: 250px;
  border-radius: 10px;
  background: var(--vp-c-bg);
  border: 1px dashed var(--vp-c-divider);
  overflow: hidden;
  padding: 16px;
}
.shop-title {
  font-weight: 700;
  margin-bottom: 12px;
}
.hint {
  font-weight: 400;
  font-size: 12px;
  color: var(--vp-c-text-3);
}
.row {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}
.shop button {
  border: 1px solid var(--vp-c-divider);
  border-radius: 8px;
  padding: 8px 12px;
  background: var(--vp-c-bg-soft);
  cursor: pointer;
}
.shop button:active {
  transform: scale(0.97);
}
.shop .primary {
  margin-top: 12px;
  width: 100%;
  background: var(--vp-c-brand-1);
  border-color: var(--vp-c-brand-1);
  color: #fff;
  font-weight: 700;
}
.cart {
  margin-left: auto;
}
#field {
  margin-top: 12px;
  width: 100%;
  border: 1px solid var(--vp-c-divider);
  border-radius: 8px;
  padding: 8px 10px;
  background: var(--vp-c-bg-soft);
}
.cursor {
  position: absolute;
  left: 0;
  top: 0;
  pointer-events: none;
  color: var(--skydive-ok);
  transition: none;
  z-index: 3;
}
.cursor.bot {
  color: var(--skydive-danger);
}
.blocked-badge {
  position: absolute;
  right: 12px;
  bottom: 12px;
  background: var(--skydive-danger);
  color: #fff;
  font-weight: 700;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 13px;
}
.stats {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 6px;
  margin-bottom: 10px;
}
.stats div {
  background: var(--vp-c-bg);
  border: 1px solid var(--vp-c-divider);
  border-radius: 8px;
  padding: 6px 8px;
  display: flex;
  flex-direction: column;
}
.stats span {
  font-size: 11px;
  color: var(--vp-c-text-3);
  text-transform: uppercase;
}
.stats b {
  font-size: 20px;
}
.ok {
  color: var(--skydive-ok);
}
.bad {
  color: var(--skydive-danger);
}
.error-card {
  border-radius: 10px;
  border: 1px solid rgba(225, 29, 72, 0.4);
  background: rgba(225, 29, 72, 0.06);
  padding: 10px;
  font-size: 12px;
}
.error-card.idle {
  border-color: var(--vp-c-divider);
  background: var(--vp-c-bg);
  color: var(--vp-c-text-2);
  font-size: 13px;
}
.err-title {
  font-weight: 800;
  color: var(--skydive-danger);
  font-family: var(--vp-font-family-mono);
  display: flex;
  justify-content: space-between;
  gap: 8px;
}
.speed {
  background: var(--skydive-danger);
  color: #fff;
  border-radius: 999px;
  padding: 0 8px;
  font-family: var(--vp-font-family-base);
}
.error-card pre {
  margin: 6px 0 0;
  max-height: 180px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 11.5px;
  line-height: 1.45;
}
.log {
  list-style: none;
  margin: 12px 0 0 !important;
  padding: 8px !important;
  max-height: 180px;
  overflow: auto;
  background: #0b1020;
  color: #cbd5e1;
  border-radius: 10px;
  font-family: var(--vp-font-family-mono);
  font-size: 12px;
}
.log li {
  margin: 0 !important;
  padding: 1px 0;
}
.log .at {
  color: #64748b;
  margin-right: 8px;
}
.log .warn {
  color: #fbbf24;
}
.log .error {
  color: #fb7185;
}
</style>
