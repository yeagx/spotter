import { requireOptionalNativeModule } from 'expo';
import type { SQLiteDatabase } from 'expo-sqlite';
import { AppState, Platform } from 'react-native';

import { onDataChanged } from '@/db/changes';
import { getMeta } from '@/db/meta';
import { MIGRATIONS } from '@/db/schema';
import { getOpenSession, getSession, type Lift } from '@/db/sessions';
import { applyBatch, getOwner, lastOwner, setOwner, type Owner, type WearBatch } from '@/db/wearSync';
import { writeWorkout } from '@/lib/healthWrite';
import { clearLiveWorkout } from '@/lib/liveWorkout';
import { cancelRestEnd } from '@/lib/restAlert';
import { buildOpen, buildSnapshot } from '@/lib/wearSnapshot';
import { loadLive, loadWorkoutUi, saveWorkoutUi } from '@/state/liveSession';
import { emitMerged, emitOwner } from '@/state/wearOwner';

// Spotter on a Wear OS watch, the phone's side (docs/wear-os.md). Through
// modules/spotter-wear:
// - the snapshot goes to the watch whenever data changes, so it always has the plan,
//   last time's numbers and any open session;
// - what the watch did arrives in an inbox (even with Spotter closed) and is merged here;
// - a takeover ("continue here") goes to the watch straight away when it's connected;
// - while a session is open, whichever device runs it sends its live state (sets, the
//   exercise on screen, the rest, numbers not ticked yet) as it changes, so the other one
//   shows the same moment and carries on from it.
// iPhone, web and builds without the module: everything here does nothing.

type Native = {
  putSnapshot(json: string): Promise<boolean>;
  putLive(json: string): Promise<boolean>;
  collect(): Promise<number>;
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

// The watch's live state: where its workout is right now.
type WatchLive = {
  type: 'live';
  at: number;
  session: string;
  since: number; // when the watch took the session over
  item: string | null;
  restEndsAt: number | null;
  restTotal: number;
  restNote: string;
  into: string | null;
  lifts: Record<string, (Lift | null)[]>;
  line: string;
  done: number;
  total: number;
};

const LIVE_WAIT_MS = 24 * 60 * 60 * 1000;

// The watch has the session now: the phone's lock-screen card and rest alert step aside,
// and the watch gets the phone's last word (a set ticked a moment before it took over).
async function onWatchTook(db: SQLiteDatabase, owner: Owner) {
  const now = await getOwner(db, owner.session);
  if (now?.device !== 'watch' || now.since !== owner.since) return; // taken back since
  emitOwner(owner);
  if ((await getOpenSession(db))?.id !== owner.session) return;
  clearLiveWorkout();
  cancelRestEnd();
  pushLive(db, true).catch(() => {});
}

// Files the watch's live state where the phone's own is kept, so the Resume bar, the
// "On your watch" screen and "Continue here" all read one thing. False when its session
// hasn't arrived yet: keep it for the next round.
async function applyLive(db: SQLiteDatabase, live: WatchLive): Promise<boolean> {
  const session = await getSession(db, live.session);
  if (!session) return Date.now() - live.at > LIVE_WAIT_MS;
  if (session.finishedAt || (await getOpenSession(db))?.id !== live.session) return true;
  const owner = await getOwner(db, live.session);
  if (owner && owner.since > live.since) return true; // the phone has it back
  const ui = await loadWorkoutUi(db, live.session);
  if (ui?.watchAt && ui.watchAt > live.at) return true;
  await saveWorkoutUi(db, {
    id: live.session,
    index: -1, // by id: the two may list exercises differently
    restEndsAt: live.restEndsAt,
    restTotal: live.restTotal,
    restingInto: null,
    restNote: live.restNote,
    drafts: {},
    itemId: live.item,
    intoId: live.into,
    lifts: live.lifts,
    watchAt: live.at,
    line: live.line,
    sets: `${live.done} of ${live.total} sets`,
  });
  if (!owner || owner.since < live.since) {
    const took: Owner = { session: live.session, device: 'watch', since: live.since };
    await setOwner(db, took);
    await onWatchTook(db, took);
  }
  return true;
}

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
        const lives: { name: string; live: WatchLive }[] = [];
        for (const item of items) {
          let parsed: unknown;
          try {
            parsed = JSON.parse(item.json);
          } catch {
            done.push(item.name); // not something we can ever read
            continue;
          }
          if (isLive(parsed)) {
            lives.push({ name: item.name, live: parsed });
            continue;
          }
          const batch = toBatch(parsed);
          if (!batch) {
            done.push(item.name);
            continue;
          }
          try {
            const merged = await applyBatch(db, batch);
            const { finished } = merged;
            for (const op of batch.ops) {
              if (op.type !== 'owner') continue;
              await onWatchTook(db, { session: op.session, device: op.device, since: op.since });
            }
            if (merged.changed.length) emitMerged(merged.changed);
            done.push(item.name);
            for (const id of finished) await writeHealth(db, id).catch(() => {});
          } catch {
            // The database failed (being migrated, say): keep it for the next try.
          }
        }
        // After the batches: the session it's about may have come in one of them.
        for (const { name, live } of lives) {
          try {
            if (await applyLive(db, live)) done.push(name);
          } catch {
            // Keep it for the next try.
          }
        }
        native.ackInbox(done);
        if (!done.length) break;
      }
      // A session started, taken over or finished on the watch: the Resume bar follows.
      if (changed) await loadLive(db).catch(() => {});
    } finally {
      draining = null;
    }
  })();
  return draining;
}

const isLive = (raw: unknown): raw is WatchLive =>
  Boolean(raw && typeof raw === 'object' && (raw as WatchLive).type === 'live' && (raw as WatchLive).session);

// Anything the watch sent that Android didn't hand over (it can't wake an app it has
// force-stopped) is still in the Data Layer: file it, then merge.
async function collectWear(db: SQLiteDatabase): Promise<void> {
  if (!native) return;
  await native.collect().catch(() => 0);
  await drainWearInbox(db);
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
const NO_WATCH_RECHECK_MS = 60 * 1000; // one was maybe just set up

async function hasWatch(): Promise<boolean> {
  const good = watchKnown?.yes ? WATCH_RECHECK_MS : NO_WATCH_RECHECK_MS;
  if (watchKnown && Date.now() - watchKnown.at < good) return watchKnown.yes;
  return (await listWatches()).some((w) => w.hasApp);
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

// The open session, this moment of it, to the watch. Called on every change while the
// phone runs it, so calls that land while one is sending become one more send after it.
// `force`: also while the watch runs it, and even if nothing changed.
let liveBusy = false;
let liveAgain = false;
let liveForce = false;
let lastLive = '';

export async function pushLive(db: SQLiteDatabase, force = false): Promise<void> {
  if (!native) return;
  liveForce ||= force;
  if (liveBusy) {
    liveAgain = true;
    return;
  }
  liveBusy = true;
  try {
    do {
      liveAgain = false;
      const forced = liveForce;
      liveForce = false;
      if (!(await hasWatch())) continue;
      const at = Date.now();
      const open = await buildOpen(db);
      if (open?.owner.device === 'watch' && !forced) continue; // it's the watch's to tell
      const body = JSON.stringify({ open, owner: await lastOwner(db) });
      if (body === lastLive && !forced) continue;
      await native.putLive(`{"v":1,"at":${at},${body.slice(1)}`);
      lastLive = body;
    } while (liveAgain);
  } catch {
    // The snapshot carries the same a moment later.
  } finally {
    liveBusy = false;
  }
}

const COLLECT_MAX_MS = 1000;

// "Continue here": the phone takes the session over and tells the watch now if it can
// (the live state tells it when they next meet otherwise).
export async function takeOverOnPhone(db: SQLiteDatabase, sessionId: string): Promise<void> {
  // First whatever the watch has already sent, so the workout opens with its last set.
  await Promise.race([
    collectWear(db).catch(() => {}),
    new Promise((resolve) => setTimeout(resolve, COLLECT_MAX_MS)),
  ]);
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
  pushLive(db, true).catch(() => {});
  pushSnapshot(db, true).catch(() => {});
}

export async function listWatches(): Promise<Watch[]> {
  if (!native) return [];
  try {
    const watches = await native.getWatches();
    watchKnown = { at: Date.now(), yes: watches.some((w) => w.hasApp) };
    return watches;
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

async function catchUp(db: SQLiteDatabase) {
  await collectWear(db);
  await pushLive(db);
  await pushSnapshot(db);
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
  // The open session goes straight away.
  onDataChanged(() => {
    run(pushLive);
    clearTimeout(pushTimer);
    pushTimer = setTimeout(() => run(pushSnapshot), PUSH_QUIET_MS);
  });
  AppState.addEventListener('change', (state) => {
    if (state === 'active') run(catchUp);
  });
  run(catchUp);
}
