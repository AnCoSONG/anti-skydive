#!/usr/bin/env node
// Publishes every public workspace package whose current version is not on npm yet.
// Packs with pnpm (rewrites `workspace:` ranges to real versions), then runs
// `npm publish <tarball> --provenance --access public`. `--dry-run` skips the upload.
// After each publish, polls the registry until the version is readable (npm often returns
// exit 0 while replication is still in flight).
// Prints "New tag: <name>@<version>" lines, which changesets/action turns into git tags + releases.
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const dryRun = process.argv.includes('--dry-run');
const provenance = !dryRun && process.env.GITHUB_ACTIONS === 'true';
const PACKAGES = ['packages/core', 'packages/anti-skydive', 'packages/react', 'packages/node'];

const run = (cmd, args, opts = {}) => execFileSync(cmd, args, { stdio: ['ignore', 'pipe', 'inherit'], encoding: 'utf8', ...opts });

function sleep(ms) {
  execFileSync('node', ['-e', `setTimeout(() => process.exit(0), ${ms})`], { stdio: 'ignore' });
}

function published(name, version) {
  try {
    return run('npm', ['view', `${name}@${version}`, 'version'], { stdio: ['ignore', 'pipe', 'ignore'] }).trim() === version;
  } catch {
    return false;
  }
}

function waitForPublished(name, version, { timeoutMs = 180_000, intervalMs = 5_000 } = {}) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (published(name, version)) return true;
    sleep(intervalMs);
  }
  return false;
}

const outDir = fs.mkdtempSync(path.join(os.tmpdir(), 'anti-skydive-release-'));
let failures = 0;
for (const dir of PACKAGES) {
  const cwd = path.join(root, dir);
  const pkg = JSON.parse(fs.readFileSync(path.join(cwd, 'package.json'), 'utf8'));
  if (pkg.private) continue;
  if (published(pkg.name, pkg.version)) {
    console.log(`skip ${pkg.name}@${pkg.version} (already on npm)`);
    continue;
  }
  run('pnpm', ['pack', '--pack-destination', outDir], { cwd, stdio: ['ignore', 'pipe', 'inherit'] });
  const tarball = fs
    .readdirSync(outDir)
    .map((f) => path.join(outDir, f))
    .find((f) => path.basename(f).startsWith(pkg.name.replace('@', '').replace('/', '-') + '-' + pkg.version));
  const args = ['publish', tarball, '--access', 'public'];
  if (provenance) args.push('--provenance');
  if (dryRun) args.push('--dry-run');
  try {
    execFileSync('npm', args, { stdio: 'inherit' });
    if (dryRun) {
      console.log(`dry-run ok: ${pkg.name}@${pkg.version}`);
      continue;
    }
    if (!waitForPublished(pkg.name, pkg.version)) {
      failures++;
      console.error(`registry verify failed: ${pkg.name}@${pkg.version} not visible after publish`);
      continue;
    }
    console.log(`New tag: ${pkg.name}@${pkg.version}`);
    sleep(3_000);
  } catch {
    failures++;
    console.error(`publish failed: ${pkg.name}@${pkg.version}`);
  }
}
process.exit(failures ? 1 : 0);