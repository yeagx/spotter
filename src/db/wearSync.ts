import type { SQLiteDatabase } from 'expo-sqlite';

import { dataChanged } from './changes';
import { getMeta, setMeta } from './meta';

// Merging what the watch did into the phone's database. The rules are in
// docs/wear-os.md (Handoff rules); in short:
// - one device owns an open session at a time, and the later takeover wins;
// - a set is its id: the same id twice is one set (the newer edit wins), two different
//   sets in the same slot are both kept, the later one moved to the next free slot;
// - an unticked set leaves a tombstone, so it never comes back;
// - every op has its own id and is applied once, so a batch delivered twice is harmless.
//
// Watch sessions land in the same tables as phone sessions, so progress, best lifts,
// new bests, recap cards, widgets and backups count them with no code of their own.

export type Device = 'phone' | 'watch';
export type Owner = { session: string; device: Device; since: number };

export type WearOp =
  | { op: string; type: 'session'; id: string; dayId: string | null; startedAt: number; device: Device }
  | {
      op: string;
      type: 'set';
      id: string;
      session: string;
      ex: string;
      item?: string;
      i: number;
      kg: number;
      reps: number;
      sec: number;
      m: number;
      doneAt: number;
      at: number;
    }
  | { op: string; type: 'unset'; id: string; session: string; at: number }
  | { op: string; type: 'count'; session: string; item: string; sets: number; at: number }
  | { op: string; type: 'swap'; session: string; item: string; ex: string | null; at: number }
  | { op: string; type: 'owner'; session: string; device: Device; since: number }
  | { op: string; type: 'heart'; session: string; avg: number; max: number; samples: [number, number][] }
  | { op: string; type: 'finish'; session: string; finishedAt: number };

export type WearBatch = { batch: string; from: Device; ops: WearOp[] };

const OWNER_KEY = 'session_owner';

export async function getOwner(db: SQLiteDatabase, sessionId: string): Promise<Owner | null> {
  try {
    const raw = await getMeta(db, OWNER_KEY);
    const owner = raw ? (JSON.parse(raw) as Owner) : null;
    return owner?.session === sessionId ? owner : null;
  } catch {
    return null;
  }
}

// The last takeover of any session, kept after it ends: it tells a watch that still has
// the session open that the phone took it, even when the phone has since finished it.
export async function lastOwner(db: SQLiteDatabase): Promise<Owner | null> {
  try {
    const raw = await getMeta(db, OWNER_KEY);
    return raw ? (JSON.parse(raw) as Owner) : null;
  } catch {
    return null;
  }
}

// Takes the session over. Returns false when a newer takeover is already recorded.
export async function setOwner(db: SQLiteDatabase, owner: Owner): Promise<boolean> {
  const current = await getOwner(db, owner.session);
  if (current && current.since > owner.since) return false;
  await setMeta(db, OWNER_KEY, JSON.stringify(owner));
  return true;
}

// Which sessions a batch finished, so the caller can do what follows a finish (Health
// Connect, the lock screen). Throws only when the database itself fails.
// `changed`: sessions whose sets, set counts or swaps it changed, so a workout on screen
// can show them.
export async function applyBatch(db: SQLiteDatabase, batch: WearBatch): Promise<{ finished: string[]; changed: string[] }> {
  const finished: string[] = [];
  const changed = new Set<string>();
  await db.withTransactionAsync(async () => {
    for (const op of batch.ops) {
      if (!op?.op || !op.type) continue;
      const seen = await db.getFirstAsync<{ id: string }>('SELECT id FROM wear_op WHERE id = ?', op.op);
      if (seen) continue;
      const done = await applyOp(db, op);
      if (done === 'finished' && op.type === 'finish') finished.push(op.session);
      if (op.type === 'set' || op.type === 'unset' || op.type === 'count' || op.type === 'swap') changed.add(op.session);
      const now = Date.now();
      await db.runAsync(
        'INSERT INTO wear_op (id, applied_at, created_at, updated_at) VALUES (?, ?, ?, ?)',
        op.op,
        now,
        now,
        now,
      );
    }
  });
  dataChanged();
  return { finished, changed: [...changed] };
}

async function applyOp(db: SQLiteDatabase, op: WearOp): Promise<'finished' | void> {
  const now = Date.now();
  switch (op.type) {
    case 'session': {
      // A plan day removed on the phone since: the session keeps its sets, just unlinked.
      const day = op.dayId
        ? await db.getFirstAsync<{ id: string }>('SELECT id FROM split_day WHERE id = ?', op.dayId)
        : null;
      await db.runAsync(
        `INSERT INTO session (id, split_day_id, started_at, finished_at, device, created_at, updated_at)
         VALUES (?, ?, ?, NULL, ?, ?, ?)
         ON CONFLICT (id) DO NOTHING`,
        op.id,
        day?.id ?? null,
        op.startedAt,
        op.device,
        now,
        now,
      );
      return;
    }
    case 'set': {
      if (!(await ensureSession(db, op.session, op.doneAt))) return;
      const dead = await db.getFirstAsync<{ id: string }>('SELECT id FROM set_log_tombstone WHERE id = ?', op.id);
      if (dead) return;
      const exercise = await db.getFirstAsync<{ id: string }>('SELECT id FROM exercise WHERE id = ?', op.ex);
      if (!exercise) return; // an exercise deleted on the phone; nothing to hang the set on
      const mine = await db.getFirstAsync<{ updated_at: number; set_index: number }>(
        'SELECT updated_at, set_index FROM set_log WHERE id = ?',
        op.id,
      );
      if (mine) {
        if (mine.updated_at >= op.at) return; // the phone's copy is as new or newer
        await db.runAsync(
          `UPDATE set_log SET kg = ?, reps = ?, duration_sec = ?, distance_m = ?, updated_at = ? WHERE id = ?`,
          op.kg,
          op.reps,
          op.sec || null,
          op.m || null,
          op.at,
          op.id,
        );
        return;
      }
      // Another set already in this slot: both are real, so this one takes the next
      // free slot. The workout screen grows the exercise to fit (it counts the highest
      // set number logged).
      const taken = await db.getFirstAsync<{ id: string }>(
        'SELECT id FROM set_log WHERE session_id = ? AND exercise_id = ? AND set_index = ?',
        op.session,
        op.ex,
        op.i,
      );
      let index = op.i;
      if (taken) {
        const top = await db.getFirstAsync<{ n: number | null }>(
          'SELECT MAX(set_index) AS n FROM set_log WHERE session_id = ? AND exercise_id = ?',
          op.session,
          op.ex,
        );
        index = (top?.n ?? -1) + 1;
      }
      await db.runAsync(
        `INSERT INTO set_log
           (id, session_id, exercise_id, set_index, kg, reps, duration_sec, distance_m, done_at,
            created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        op.id,
        op.session,
        op.ex,
        index,
        op.kg,
        op.reps,
        op.sec || null,
        op.m || null,
        op.doneAt,
        now,
        op.at,
      );
      return;
    }
    case 'unset': {
      await db.runAsync(
        `INSERT OR REPLACE INTO set_log_tombstone (id, session_id, deleted_at, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?)`,
        op.id,
        op.session,
        op.at,
        now,
        now,
      );
      await db.runAsync('DELETE FROM set_log WHERE id = ? AND updated_at <= ?', op.id, op.at);
      return;
    }
    case 'count': {
      if (!(await ensureSession(db, op.session, op.at))) return;
      await db.runAsync(
        `INSERT INTO session_sets (session_id, day_exercise_id, sets, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?)
         ON CONFLICT (session_id, day_exercise_id) DO UPDATE SET
           sets = excluded.sets, updated_at = excluded.updated_at
         WHERE excluded.updated_at > session_sets.updated_at`,
        op.session,
        op.item,
        Math.max(1, op.sets),
        now,
        op.at,
      );
      return;
    }
    case 'swap': {
      if (!(await ensureSession(db, op.session, op.at))) return;
      const current = await db.getFirstAsync<{ updated_at: number }>(
        'SELECT updated_at FROM session_swap WHERE session_id = ? AND day_exercise_id = ?',
        op.session,
        op.item,
      );
      if (current && current.updated_at > op.at) return;
      if (op.ex === null) {
        await db.runAsync('DELETE FROM session_swap WHERE session_id = ? AND day_exercise_id = ?', op.session, op.item);
        return;
      }
      const exercise = await db.getFirstAsync<{ id: string }>('SELECT id FROM exercise WHERE id = ?', op.ex);
      if (!exercise) return;
      await db.runAsync(
        `INSERT INTO session_swap (session_id, day_exercise_id, exercise_id, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?)
         ON CONFLICT (session_id, day_exercise_id) DO UPDATE SET
           exercise_id = excluded.exercise_id, updated_at = excluded.updated_at`,
        op.session,
        op.item,
        op.ex,
        now,
        op.at,
      );
      return;
    }
    case 'owner': {
      await setOwner(db, { session: op.session, device: op.device, since: op.since });
      return;
    }
    case 'heart': {
      if (!(await ensureSession(db, op.session, Date.now()))) return;
      await db.runAsync(
        `INSERT INTO session_heart (session_id, avg_bpm, max_bpm, samples_json, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?)
         ON CONFLICT (session_id) DO UPDATE SET
           avg_bpm = excluded.avg_bpm, max_bpm = excluded.max_bpm,
           samples_json = excluded.samples_json, updated_at = excluded.updated_at`,
        op.session,
        Math.round(op.avg) || null,
        Math.round(op.max) || null,
        JSON.stringify(op.samples ?? []),
        now,
        now,
      );
      return;
    }
    case 'finish': {
      const session = await db.getFirstAsync<{ finished_at: number | null }>(
        'SELECT finished_at FROM session WHERE id = ?',
        op.session,
      );
      if (!session) return;
      if (session.finished_at !== null) return; // the first finish wins
      // Same as ending on the phone: nothing logged, nothing worth keeping.
      const sets = await db.getFirstAsync<{ n: number }>('SELECT COUNT(*) AS n FROM set_log WHERE session_id = ?', op.session);
      if (!sets?.n) {
        await db.runAsync('DELETE FROM session WHERE id = ?', op.session);
        return;
      }
      await db.runAsync('UPDATE session SET finished_at = ?, updated_at = ? WHERE id = ?', op.finishedAt, now, op.session);
      return 'finished';
    }
  }
}

// Sets can arrive for a session the phone has never heard of only if its "session" op
// was lost, which the outbox doesn't do; still, never drop a set for it.
async function ensureSession(db: SQLiteDatabase, id: string, at: number): Promise<boolean> {
  const row = await db.getFirstAsync<{ id: string }>('SELECT id FROM session WHERE id = ?', id);
  if (row) return true;
  const now = Date.now();
  await db.runAsync(
    `INSERT INTO session (id, split_day_id, started_at, finished_at, device, created_at, updated_at)
     VALUES (?, NULL, ?, NULL, 'watch', ?, ?)`,
    id,
    at,
    now,
    now,
  );
  return true;
}
