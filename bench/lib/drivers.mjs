import { spawn } from 'node:child_process';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function schedule(steps, isStopped, exec) {
  const t0 = performance.now();
  for (const step of steps) {
    if (isStopped()) return;
    const wait = step.t - (performance.now() - t0);
    if (wait > 1) await sleep(wait);
    await exec(step);
  }
}

/** Playwright's high-level input API (page.mouse / page.keyboard). Trusted events. */
export const playwrightDriver = {
  name: 'playwright',
  async run(page, steps, isStopped) {
    await schedule(steps, isStopped, async (s) => {
      if (s.type === 'move') await page.mouse.move(s.x, s.y);
      else if (s.type === 'down') await page.mouse.down();
      else if (s.type === 'up') await page.mouse.up();
      else if (s.type === 'key') await page.keyboard.press(s.key);
    });
  },
};

/** Raw Chrome DevTools Protocol Input.dispatchMouseEvent / Input.dispatchKeyEvent. Trusted events. */
export const cdpDriver = {
  name: 'cdp',
  async run(page, steps, isStopped) {
    const cdp = await page.context().newCDPSession(page);
    let x = 0;
    let y = 0;
    let buttons = 0;
    await schedule(steps, isStopped, async (s) => {
      if (s.type === 'move') {
        x = s.x;
        y = s.y;
        await cdp.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x, y, buttons, button: buttons ? 'left' : 'none' });
      } else if (s.type === 'down') {
        buttons = 1;
        await cdp.send('Input.dispatchMouseEvent', { type: 'mousePressed', x, y, button: 'left', buttons, clickCount: 1 });
      } else if (s.type === 'up') {
        buttons = 0;
        await cdp.send('Input.dispatchMouseEvent', { type: 'mouseReleased', x, y, button: 'left', buttons, clickCount: 1 });
      } else if (s.type === 'key') {
        await cdp.send('Input.dispatchKeyEvent', { type: 'keyDown', key: s.key, text: s.key, unmodifiedText: s.key });
        await cdp.send('Input.dispatchKeyEvent', { type: 'keyUp', key: s.key });
      }
    });
    await cdp.detach().catch(() => {});
  },
};

const KEYSYM = { '-': 'minus', ' ': 'space', '.': 'period' };

/**
 * xdotool on a real X display: OS-level input injected through XTEST, indistinguishable from a USB
 * mouse/keyboard for the browser. The whole plan runs as one xdotool command chain (native sleeps).
 */
export const xdotoolDriver = {
  name: 'xdotool',
  headed: true,
  async run(page, steps, isStopped, { offset = { x: 0, y: 0 }, display = process.env.DISPLAY } = {}) {
    const args = [];
    let last = 0;
    for (const s of steps) {
      const dt = s.t - last;
      if (dt > 0.5) args.push('sleep', (dt / 1000).toFixed(4));
      last = s.t;
      if (s.type === 'move') args.push('mousemove', String(Math.round(s.x + offset.x)), String(Math.round(s.y + offset.y)));
      else if (s.type === 'down') args.push('mousedown', '1');
      else if (s.type === 'up') args.push('mouseup', '1');
      else if (s.type === 'key') args.push('key', KEYSYM[s.key] ?? s.key);
    }
    const child = spawn('xdotool', args, { env: { ...process.env, DISPLAY: display }, stdio: 'ignore' });
    const done = new Promise((r) => child.on('exit', r));
    while (child.exitCode === null && !isStopped()) await Promise.race([done, sleep(20)]);
    if (child.exitCode === null) child.kill('SIGKILL');
    await done;
  },
};

export const DRIVERS = { playwright: playwrightDriver, cdp: cdpDriver, xdotool: xdotoolDriver };
