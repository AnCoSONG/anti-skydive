import {
  createAnalyzer,
  dispatchSkydive,
  minInterval,
  rateWindow,
  timingRegularity,
  type Analyzer,
  type AnalyzerOptions,
  type DispatchOptions,
  type InputKind,
  type SkydiveDetectedError,
  type SpeedOptions,
} from '@anti-skydive/core';

export interface RequestGuardOptions extends AnalyzerOptions, Omit<DispatchOptions, 'reportUrl'> {
  /** Max tracked clients (least-recently-seen are evicted). Default `10000`. */
  maxClients?: number;
  /** Per-client cooldown between dispatched detections. Default `1000`. */
  cooldownMs?: number;
  /** Clock in ms. Default `performance.now`. */
  now?: () => number;
}

export interface RequestGuard {
  /**
   * Record one operation for a client (user id, session id, IP...).
   * Returns the detection or `null`. In `'throw'` mode the error is thrown instead.
   */
  check(clientKey: string, kind?: InputKind, t?: number): SkydiveDetectedError | null;
  forget(clientKey: string): void;
  readonly size: number;
}

/**
 * Server-side defaults: `submit` and `navigation` (page/API calls) limits, plus timing regularity.
 * Pointer heuristics are meaningless server-side.
 */
export function serverDetectors(options: SpeedOptions = {}) {
  return [
    rateWindow(options),
    minInterval(options),
    timingRegularity({ kinds: ['submit', 'navigation', 'custom', 'click', 'keydown'] }),
  ];
}

export function createRequestGuard(options: RequestGuardOptions = {}): RequestGuard {
  const maxClients = options.maxClients ?? 10_000;
  const cooldownMs = options.cooldownMs ?? 1000;
  const now = options.now ?? (() => performance.now());
  const clients = new Map<string, { analyzer: Analyzer; lastDispatch: number }>();

  return {
    check(clientKey, kind = 'navigation', t = now()) {
      let c = clients.get(clientKey);
      if (c) {
        clients.delete(clientKey);
      } else {
        c = {
          analyzer: createAnalyzer({ detectors: options.detectors ?? serverDetectors(options), ...options, source: options.source ?? clientKey }),
          lastDispatch: -Infinity,
        };
        if (clients.size >= maxClients) clients.delete(clients.keys().next().value as string);
      }
      clients.set(clientKey, c);
      const error = c.analyzer.feed({ kind, t, target: clientKey });
      if (!error) return null;
      if (t - c.lastDispatch >= cooldownMs) {
        c.lastDispatch = t;
        dispatchSkydive(error, { ...options, mode: options.mode ?? 'report' });
      } else if (options.mode === 'throw') {
        throw error;
      }
      return error;
    },
    forget(clientKey) {
      clients.delete(clientKey);
    },
    get size() {
      return clients.size;
    },
  };
}

interface MinimalRequest {
  ip?: string;
  method?: string;
  headers?: Record<string, string | string[] | undefined>;
  socket?: { remoteAddress?: string };
}
interface MinimalResponse {
  statusCode?: number;
  setHeader?(name: string, value: string): unknown;
  end?(body?: string): unknown;
}

export interface MiddlewareOptions<Req extends MinimalRequest> extends Omit<RequestGuardOptions, 'mode'> {
  /** Identify the client. Default: `x-forwarded-for` first hop, then `req.ip`, then socket address. */
  key?: (req: Req) => string;
  /** Map a request to an input kind. Default: non-GET → `submit`, GET → `navigation`. */
  kind?: (req: Req) => InputKind;
  /**
   * `'reject'` (default): answer `429` with the error JSON.
   * `'next'`: call `next(error)` so your error middleware handles it centrally.
   * `'annotate'`: set `req.skydive = error` and continue.
   */
  action?: 'reject' | 'next' | 'annotate';
}

/** Express / Connect / Polka compatible middleware. */
export function skydiveMiddleware<Req extends MinimalRequest = MinimalRequest>(options: MiddlewareOptions<Req> = {}) {
  const guard = createRequestGuard({ ...options, mode: 'report' });
  const key =
    options.key ??
    ((req: Req) => {
      const fwd = req.headers?.['x-forwarded-for'];
      const first = (Array.isArray(fwd) ? fwd[0] : fwd)?.split(',')[0]?.trim();
      return first || req.ip || req.socket?.remoteAddress || 'unknown';
    });
  const kind = options.kind ?? ((req: Req) => (req.method && req.method !== 'GET' ? 'submit' : 'navigation'));
  const action = options.action ?? 'reject';

  return function antiSkydive(req: Req & { skydive?: SkydiveDetectedError }, res: MinimalResponse, next: (err?: unknown) => void): void {
    const error = guard.check(key(req), kind(req));
    if (!error) return next();
    if (action === 'next') return next(error);
    if (action === 'annotate') {
      req.skydive = error;
      return next();
    }
    res.statusCode = 429;
    res.setHeader?.('content-type', 'application/json');
    res.end?.(JSON.stringify(error));
  };
}

export { SkydiveDetectedError, isSkydiveError, onSkydive, offSkydive } from '@anti-skydive/core';
