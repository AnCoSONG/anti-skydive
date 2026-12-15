#!/usr/bin/env node
// Renders bench/results/latest.json into Markdown snippets included by the docs Benchmark pages.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const input = process.env.IN || path.join(here, 'results', 'latest.json');
const outDir = path.resolve(here, '../docs/snippets');
const data = JSON.parse(fs.readFileSync(input, 'utf8'));

const L = {
  en: {
    speed: 'Agent speed',
    naive: 'naive',
    evasive: 'evasive',
    rate: 'detection rate · median time-to-detect',
    profile: 'Human profile',
    runs: 'Runs',
    fp: 'False positives',
    by: 'Fired by',
    det: 'First detector (all agent runs that were detected)',
    detector: 'Detector',
    count: 'Runs',
    none: '—',
    meta: (c, d) =>
      `Run ${d.startedAt.slice(0, 16).replace('T', ' ')} UTC · maxSpeedup = ${c.maxSpeedup} · ${c.trials} trial(s) per cell · ${c.humanSeeds} seed(s) per human profile (driven with ${c.humanDriver}) · drivers: ${c.drivers.join(', ')}`,
    under: 'at or under the limit',
  },
  zh: {
    speed: '智能体速度',
    naive: '朴素',
    evasive: '规避',
    rate: '检出率 · 中位检出耗时',
    profile: '人类画像',
    runs: '次数',
    fp: '误报',
    by: '触发检测器',
    det: '首个触发的检测器（所有被检出的智能体运行）',
    detector: '检测器',
    count: '次数',
    none: '—',
    meta: (c, d) =>
      `运行时间 ${d.startedAt.slice(0, 16).replace('T', ' ')} UTC · maxSpeedup = ${c.maxSpeedup} · 每格 ${c.trials} 次 · 每个人类画像 ${c.humanSeeds} 个种子（用 ${c.humanDriver} 驱动）· 驱动：${c.drivers.join(', ')}`,
    under: '不高于阈值',
  },
};

const median = (xs) => {
  if (!xs.length) return null;
  const s = [...xs].sort((a, b) => a - b);
  const m = s.length >> 1;
  return s.length % 2 ? s[m] : (s[m - 1] + s[m]) / 2;
};
const fmtMs = (ms) => (ms === null ? '' : ms < 1000 ? `${Math.round(ms)} ms` : `${(ms / 1000).toFixed(1)} s`);

function render(lang) {
  const t = L[lang];
  const c = data.config;
  const lines = [];
  lines.push(`<p class="bench-meta">${t.meta(c, data)}</p>`, '');
  const cols = [];
  for (const d of c.drivers) for (const ev of [false, true]) cols.push({ d, ev });
  lines.push(`| ${t.speed} | ${cols.map(({ d, ev }) => `${d} · ${ev ? t.evasive : t.naive}`).join(' | ')} |`);
  lines.push(`| --- | ${cols.map(() => '---').join(' | ')} |`);
  for (const speed of c.speeds) {
    const cells = cols.map(({ d, ev }) => {
      const runs = data.agents.filter((a) => a.driver === d && a.evasive === ev && a.speed === speed);
      if (!runs.length) return t.none;
      const hits = runs.filter((r) => r.detected);
      const pct = Math.round((hits.length / runs.length) * 100);
      const ttd = median(hits.map((h) => h.ttdMs));
      const mark = pct === 100 ? '🟢' : pct === 0 ? (speed <= c.maxSpeedup ? '⚪' : '🔴') : '🟡';
      return `${mark} ${pct}%${ttd !== null ? ` · ${fmtMs(ttd)}` : ''}`;
    });
    const label = speed <= c.maxSpeedup ? `**${speed}×** <small>(${t.under})</small>` : `**${speed}×**`;
    lines.push(`| ${label} | ${cells.join(' | ')} |`);
  }
  lines.push('');

  const byDet = {};
  for (const a of data.agents.filter((x) => x.detected)) {
    const k = `${a.detector}|${a.evasive}`;
    byDet[k] = (byDet[k] ?? 0) + 1;
  }
  const dets = [...new Set(data.agents.filter((x) => x.detected).map((a) => a.detector))].sort();
  lines.push(`**${t.det}**`, '');
  lines.push(`| ${t.detector} | ${t.naive} | ${t.evasive} |`, '| --- | --- | --- |');
  for (const d of dets) lines.push(`| \`${d}\` | ${byDet[`${d}|false`] ?? 0} | ${byDet[`${d}|true`] ?? 0} |`);
  lines.push('');

  lines.push(`| ${t.profile} | ${t.runs} | ${t.fp} | ${t.by} |`, '| --- | --- | --- | --- |');
  const profiles = [...new Set(data.humans.map((h) => h.profile))];
  for (const p of profiles) {
    const runs = data.humans.filter((h) => h.profile === p);
    const fps = runs.filter((h) => h.detected);
    const by = [...new Set(fps.map((f) => f.detector))].map((d) => `\`${d}\``).join(', ') || t.none;
    lines.push(`| ${p} | ${runs.length} | ${fps.length ? `🔴 ${fps.length}` : '🟢 0'} | ${by} |`);
  }
  lines.push('');
  return lines.join('\n');
}

fs.mkdirSync(outDir, { recursive: true });
for (const lang of ['en', 'zh']) fs.writeFileSync(path.join(outDir, `bench-results.${lang}.md`), render(lang));
fs.copyFileSync(input, path.join(outDir, 'bench-results.json'));
console.log(render('en'));
