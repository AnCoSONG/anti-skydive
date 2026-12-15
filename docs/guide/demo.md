# Interactive Demo

The checkout below is protected by a real `createSkydiveGuard` scoped to the card. Press **Run as human** to replay natural, curved pointer paths with human delays — nothing fires. Press **Run as Skydive (26×)** to replay an agent: the cursor teleports, clicks land every ~15 ms and coupon codes are typed in 7 ms per key. Switch the **mode** and **block** toggles to see how each one behaves.

<ClientOnly>
  <SkydiveDemo />
</ClientOnly>

What you're seeing:

- **onSkydive →** lines come from one global handler registered with `onSkydive()`.
- In `event` mode the guard also dispatches a `skydive` `CustomEvent` on `window`; in `throw` mode the error reaches `window.onerror`; in `report` mode the `report` callback runs.
- With **block** on, the offending clicks never reach the app (watch *accepted* vs *blocked*).

You can also hammer the buttons yourself — a human double-click is fine, a sustained 20 clicks per second is not.

The guard used here:

```ts
createSkydiveGuard({
  target: arenaElement,
  mode,            // 'event' | 'throw' | 'report'
  block,           // true
  blockForMs: 1500,
  cooldownMs: 600,
  source: 'demo-checkout',
})
```
