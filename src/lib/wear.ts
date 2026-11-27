import { requireOptionalNativeModule } from 'expo';
import type { SQLiteDatabase } from 'expo-sqlite';
import { AppState, Platform } from 'react-native';

import { onDataChanged } from '@/db/changes';
import { getMeta } from '@/db/meta';
import { MIGRATIONS } from '@/db/schema';
import { getOpenSession } from '@/db/sessions';
import { applyBatch, getOwner, setOwner, type Owner, type WearBatch } from '@/db/wearSync';
import { writeWorkout } from '@/lib/healthWrite';
import { clearLiveWorkout } from '@/lib/liveWorkout';
import { cancelRestEnd } from '@/lib/restAlert';
import { buildSnapshot } from '@/lib/wearSnapshot';
import { loadLive } from '@/state/liveSession';
import { emitOwner } from '@/state/wearOwner';

// Spotter on a Wear OS watch, the phone's side (docs/wear-os.md). Through
// modules/spotter-wear:
// - the snapshot goes to the watch whenever data changes, so it always has the plan,
//   last time's numbers and any open session;
// - what the watch did arrives in an inbox (even with Spotter closed) and is merged here;
// - a takeover ("continue here") goes to the watch straight away when it's connected.
// iPhone, web and builds without the module: everything here does nothing.

type Native = {
  putSnapshot(json: string): Promise<boolean>;
  takeInbox(): { name: string; json: string }[];
  ackInbox(names: string[]): void;
  sendMessage(path: string, json: string): Promise<number>;
  getWatches(): Promise<Watch[]>;
  addListener(event: 'onInbox', listener: () => void): { remove(): void };
};

export type Watch = { id: string; name: string; connected: boolean; hasApp: boolean };

const native = Platform.OS === 'android' ? requireOptionalNativeModule<Native>('SpotterWear') : null;

export const wearSupported = native != null;

// Write the open session's workout to Health Connect when it came from the watch.
// Off unless turned on in Profile. Kept in meta so the background merge can read it.
export const HC_WRITE_KEY = 'health_write';

let draining: Promise<void> | null = null;

// Merges everything the watch sent. Safe to call any time, from anywhere: batches are
// applied once each, and a call while one runs waits for it.
export function drainWearInbox(db: SQLiteDatabase): Promise<void> {
  if (!native) return Promise.resolve();
  draining ??= (async () => {
    try {
      let changed = false;
      for (let round = 0; round < 3; round++) {
        const items = native.takeInbox();
        if (!items.length) break;
        changed = true;
        const done: string[] = [];
        for (const item of items) {
          let parsed: unknown;
          try {
            parsed = JSON.parse(item.json);
          } catch {
            done.push(item.name); // not something we can ever read
            continue;
          }
          const batch = toBatch(parsed);
          if (!batch) {
            done.push(item.name);
            continue;
          }
          try {
            const { finished } = await applyBatch(db, batch);
            for (const op of batch.ops) {
              if (op.type !== 'owner') continue;
              emitOwner({ session: op.session, device: op.device, since: op.since });
              // The watch has it now: the phone's lock-screen card and rest alert step aside.
              if (op.device === 'watch' && (await getOpenSession(db))?.id === op.session) {
                clearLiveWorkout();
                cancelRestEnd();
              }
            }
            done.push(item.name);
            for (const id of finished) await writeHealth(db, id).catch(() => {});
          } catch {
            // The database failed (being migrated, say): keep it for the next try.
          }
        }
        native.ackInbox(done);
      }
      // A session started, taken over or finished on the watch: the Resume bar follows.
      if (changed) await loadLive(db).catch(() => {});
    } finally {
      draining = null;
    }
  })();
  return draining;
}

// A takeover message is a bare owner op; batches have ops.
function toBatch(raw: unknown): WearBatch | null {
  if (!raw || typeof raw !== 'object') return null;
  const r = raw as Partial<WearBatch> & { type?: string; op?: string };
  if (Array.isArray(r.ops)) return { batch: String(r.batch ?? ''), from: r.from ?? 'watch', ops: r.ops };
  if (r.type === 'owner' && r.op) return { batch: r.op, from: 'watch', ops: [raw as WearBatch['ops'][number]] };
  return null;
}

let pushTimer: ReturnType<typeof setTimeout> | undefined;
const PUSH_QUIET_MS = 2000;

// Whether a watch with Spotter is paired, looked up now and then: without one there's
// nothing to build a snapshot for.
let watchKnown: { at: number; yes: boolean } | null = null;
const WATCH_RECHECK_MS = 10 * 60 * 1000;

async function hasWatch(): Promise<boolean> {
  if (watchKnown && Date.now() - watchKnown.at < WATCH_RECHECK_MS) return watchKnown.yes;
  const yes = (await listWatches()).some((w) => w.hasApp);
  watchKnown = { at: Date.now(), yes };
  return yes;
}

// `force`: Profile's "Send your plan to the watch now" skips the paired-watch check.
export async function pushSnapshot(db: SQLiteDatabase, force = false): Promise<boolean> {
  if (!native) return false;
  if (force) watchKnown = null;
  else if (!(await hasWatch())) return false;
  try {
    const snap = await buildSnapshot(db);
    return await native.putSnapshot(JSON.stringify(snap));
  } catch {
    return false;
  }
}

// "Continue here": the phone takes the session over and tells the watch now if it can
// (the snapshot tells it later otherwise).
export async function takeOverOnPhone(db: SQLiteDatabase, sessionId: string): Promise<void> {
  // Always later than the takeover it replaces, even if the watch's clock runs ahead.
  const current = await getOwner(db, sessionId);
  const owner: Owner = { session: sessionId, device: 'phone', since: Math.max(Date.now(), (current?.since ?? 0) + 1) };
  await setOwner(db, owner);
  emitOwner(owner);
  if (native) {
    native
      .sendMessage('/spotter/owner', JSON.stringify({ op: `p-${owner.since}`, type: 'owner', ...owner }))
      .catch(() => {});
  }
  await pushSnapshot(db, true);
}

export async function listWatches(): Promise<Watch[]> {
  if (!native) return [];
  try {
    return await native.getWatches();
  } catch {
    return [];
  }
}

// A watch session that ended with heart rate: into Health Connect as a weightlifting
// session with its heart rate, if the user turned that on.
async function writeHealth(db: SQLiteDatabase, sessionId: string) {
  if ((await getMeta(db, HC_WRITE_KEY)) !== '1') return;
  const session = await db.getFirstAsync<{ started_at: number; finished_at: number | null; name: string | null }>(
    `SELECT s.started_at, s.finished_at, d.name FROM session s
     LEFT JOIN split_day d ON d.id = s.split_day_id WHERE s.id = ?`,
    sessionId,
  );
  if (!session?.finished_at) return;
  const heart = await db.getFirstAsync<{ samples_json: string }>(
    'SELECT samples_json FROM session_heart WHERE session_id = ?',
    sessionId,
  );
  let samples: [number, number][] = [];
  try {
    samples = heart ? (JSON.parse(heart.samples_json) as [number, number][]) : [];
  } catch {
    samples = [];
  }
  await writeWorkout({
    start: session.started_at,
    end: session.finished_at,
    title: session.name?.trim() || 'Spotter session',
    samples,
  });
}

// Started once, from the entry file, on builds with the module.
let started = false;
export function startWear(getDb: () => Promise<SQLiteDatabase>) {
  if (!native || started) return;
  started = true;
  const run = (fn: (db: SQLiteDatabase) => Promise<unknown>) =>
    getDb()
      .then(async (db) => {
        // Only the app migrates (db/init.ts). Until it has, leave the inbox alone.
        const row = await db.getFirstAsync<{ user_version: number }>('PRAGMA user_version');
        if ((row?.user_version ?? 0) < MIGRATIONS.length) return;
        await fn(db);
      })
      .catch(() => {});

  native.addListener('onInbox', () => run(drainWearInbox));
  // Anything that changes what the watch shows: send a fresh snapshot once things settle.
  onDataChanged(() => {
    clearTimeout(pushTimer);
    pushTimer = setTimeout(() => run(pushSnapshot), PUSH_QUIET_MS);
  });
  AppState.addEventListener('change', (state) => {
    if (state === 'active') run(async (db) => {
      await drainWearInbox(db);
      await pushSnapshot(db);
    });
  });
  run(async (db) => {
    await drainWearInbox(db);
    await pushSnapshot(db);
  });
}
