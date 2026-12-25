import assert from 'node:assert/strict';
import test from 'node:test';
import { createStatsService, handleStatsBadge } from '../lib/stats.js';

const idA = 'a'.repeat(64);
const idB = 'b'.repeat(64);
const idC = 'c'.repeat(64);
const idLegacy = 'd'.repeat(64);
const DAY_MS = 24 * 60 * 60 * 1000;

function fakeKv({ seedSets = {}, seedValues = {}, failWith = null, delayMs = 0 } = {}) {
  const sets = new Map(Object.entries(seedSets).map(([k, v]) => [k, new Set(v)]));
  const values = new Map(Object.entries(seedValues));
  let calls = 0;
  let totalCommands = 0;
  let activeError = failWith;
  return {
    get calls() { return calls; },
    get totalCommands() { return totalCommands; },
    setError(err) { activeError = err; },
    async pipeline(commands) {
      calls++;
      totalCommands += commands.length;
      if (delayMs > 0) await new Promise((r) => setTimeout(r, delayMs));
      if (activeError) throw activeError;
      return commands.map(([cmd, ...args]) => {
        if (cmd === 'PFADD') {
          const [key, ...members] = args;
          if (!sets.has(key)) sets.set(key, new Set());
          const s = sets.get(key);
          const before = s.size;
          for (const m of members) s.add(m);
          return s.size > before ? 1 : 0;
        }
        if (cmd === 'PFCOUNT') {
          const union = new Set();
          for (const key of args) {
            const s = sets.get(key);
            if (s) for (const m of s) union.add(m);
          }
          return union.size;
        }
        if (cmd === 'PFMERGE') {
          const [dest, ...sources] = args;
          const merged = new Set();
          for (const key of sources) {
            const s = sets.get(key);
            if (s) for (const m of s) merged.add(m);
          }
          sets.set(dest, merged);
          return 'OK';
        }
        if (cmd === 'GET') {
          return values.has(args[0]) ? values.get(args[0]) : null;
        }
        if (cmd === 'SET') {
          values.set(args[0], args[1]);
          return 'OK';
        }
        throw new Error(`Unsupported command ${cmd}`);
      });
    },
  };
}

test('ping uses 1 command for new device and 0 commands for same-day repeat', async () => {
  const kv = fakeKv();
  const svc = createStatsService({
    kv,
    statsToken: 'secret123',
    now: () => Date.UTC(2026, 11, 8, 12, 0, 0),
    logError: () => {},
  });

  assert.equal((await svc.ping({ id: idA })).status, 204);
  assert.equal(kv.calls, 1);
  assert.equal(kv.totalCommands, 1);

  // Same hashed ID on the same UTC day hits warm dedupe cache: 0 Redis commands.
  assert.equal((await svc.ping({ id: idA })).status, 204);
  assert.equal(kv.calls, 1);
  assert.equal(kv.totalCommands, 1);

  assert.equal((await svc.ping({ id: idB })).status, 204);
  assert.equal(kv.calls, 2);
  assert.equal(kv.totalCommands, 2);

  const sum = await svc.summary({ token: 'secret123' });
  assert.equal(sum.status, 200);
  assert.deepEqual(sum.body, { today: 2, this_month: 2, total: 2 });
});

test('day rollover clears dedupe cache and lazily merges prior days into stats:total', async () => {
  let clock = Date.UTC(2026, 11, 17, 12, 0, 0);
  const kv = fakeKv({
    seedSets: {
      'stats:mau:2026-12': [idLegacy],
      'stats:total': [idLegacy],
    },
  });
  const svc = createStatsService({
    kv,
    statsToken: 'secret123',
    now: () => clock,
    summaryCacheMs: 60_000,
    logError: () => {},
  });

  await svc.ping({ id: idA });
  const day1 = await svc.summary({ token: 'secret123' });
  assert.equal(day1.status, 200);
  // Preserves pre-change legacy device in mau + total alongside new single-key ping.
  assert.deepEqual(day1.body, { today: 1, this_month: 2, total: 2 });

  // Second summary within 60s hits in-memory cache (0 Redis calls).
  const callsAfterDay1 = kv.calls;
  const cachedDay1 = await svc.summary({ token: 'secret123' });
  assert.deepEqual(cachedDay1.body, { today: 1, this_month: 2, total: 2 });
  assert.equal(kv.calls, callsAfterDay1);

  // Advance to next UTC day: idA can ping again, idB is new, yesterday merges into stats:total.
  clock += DAY_MS;
  await svc.ping({ id: idA });
  await svc.ping({ id: idB });
  const day2 = await svc.summary({ token: 'secret123' });
  assert.deepEqual(day2.body, { today: 2, this_month: 3, total: 3 });

  // Advance into next month: mau resets to new month, total keeps all prior devices.
  clock = Date.UTC(2027, 0, 2, 12, 0, 0);
  await svc.ping({ id: idC });
  const nextMonth = await svc.summary({ token: 'secret123' });
  assert.deepEqual(nextMonth.body, { today: 1, this_month: 1, total: 4 });
});

test('summary rejects unauthorized requests before touching storage', async () => {
  const kv = fakeKv();
  const svc = createStatsService({ kv, statsToken: 'secret123', logError: () => {} });

  assert.equal((await svc.summary({ token: 'wrong' })).status, 401);
  assert.equal((await svc.summary({ token: '' })).status, 401);
  assert.equal(kv.calls, 0);
});

test('ping rejects malformed IDs before touching storage', async () => {
  const kv = fakeKv();
  const svc = createStatsService({ kv, statsToken: 'secret123', logError: () => {} });
  assert.equal((await svc.ping({ id: 'not-hex' })).status, 400);
  assert.equal(kv.calls, 0);
});

test('badge renders valid SVG, caches reads, and coalesces concurrent requests', async () => {
  const kv = fakeKv({ delayMs: 20 });
  const svc = createStatsService({
    kv,
    statsToken: 'secret123',
    now: () => Date.UTC(2026, 11, 8, 12, 0, 0),
    logError: () => {},
  });
  await svc.ping({ id: idA });
  const beforeCalls = kv.calls;
  const beforeCmds = kv.totalCommands;

  const [b1, b2] = await Promise.all([
    svc.badge({ metric: 'month' }),
    svc.badge({ metric: 'month' }),
  ]);
  assert.equal(b1.status, 200);
  assert.equal(b2.status, 200);
  assert.equal(kv.calls - beforeCalls, 1);
  assert.equal(kv.totalCommands - beforeCmds, 1);
  assert.match(b1.svg, /monthly users/);
  assert.match(b1.svg, />1</);

  // Cached hit uses 0 commands.
  const b3 = await svc.badge({ metric: 'month' });
  assert.equal(b3.svg, b1.svg);
  assert.equal(kv.calls - beforeCalls, 1);
});

test('quota circuit breaker short-circuits Redis calls during cooldown and recovers', async () => {
  let clock = Date.UTC(2026, 11, 17, 12, 0, 0);
  const errors = [];
  const kv = fakeKv({
    failWith: new Error('KV error: ERR max requests limit exceeded. Limit: 500000, Usage: 500000'),
  });
  const svc = createStatsService({
    kv,
    statsToken: 'secret123',
    now: () => clock,
    quotaCooldownMs: 60_000,
    summaryQuotaCooldownMs: 30_000,
    logError: (...args) => errors.push(args.join(' ')),
  });

  // First ping hits KV, fails, logs error, trips circuit breaker.
  assert.equal((await svc.ping({ id: idA })).status, 503);
  assert.equal(kv.calls, 1);
  assert.equal(errors.length, 1);
  assert.match(errors[0], /max requests limit exceeded/);

  // Subsequent ping & badge during cooldown do not touch KV.
  assert.equal((await svc.ping({ id: idB })).status, 503);
  assert.equal((await svc.badge({ metric: 'month' })).cacheable, false);
  assert.equal(kv.calls, 1);

  // After cooldown and quota recovery, ping succeeds (and failed idA was not cached).
  kv.setError(null);
  clock += 61_000;
  assert.equal((await svc.ping({ id: idA })).status, 204);
  assert.equal(kv.calls, 2);
});

test('handleStatsBadge sets CDN cache headers on both success and fallback', async () => {
  const makeRes = () => {
    const headers = {};
    let statusCode = 0;
    let body = '';
    return {
      headers,
      get statusCode() { return statusCode; },
      get body() { return body; },
      setHeader(k, v) { headers[k.toLowerCase()] = v; },
      status(code) {
        statusCode = code;
        return { send(payload) { body = payload; } };
      },
    };
  };

  const okSvc = createStatsService({ kv: fakeKv(), now: () => Date.UTC(2026, 11, 17, 12, 0, 0), logError: () => {} });
  const okRes = makeRes();
  await handleStatsBadge({ method: 'GET', url: '/api/stats/badge.svg?metric=today' }, okRes, okSvc);
  assert.equal(okRes.statusCode, 200);
  assert.equal(okRes.headers['cache-control'], 'public, max-age=600, s-maxage=3600, stale-while-revalidate=3600');

  const failSvc = createStatsService({
    kv: fakeKv({ failWith: new Error('KV HTTP 500') }),
    now: () => Date.UTC(2026, 11, 17, 12, 0, 0),
    logError: () => {},
  });
  const failRes = makeRes();
  await handleStatsBadge({ method: 'GET', url: '/api/stats/badge.svg?metric=today' }, failRes, failSvc);
  assert.equal(failRes.statusCode, 200);
  assert.equal(failRes.headers['cache-control'], 'public, max-age=60, s-maxage=300');
  assert.match(failRes.body, />n\/a</);
});
