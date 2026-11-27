import type { SQLiteDatabase } from 'expo-sqlite';

import { getProfile } from '@/db/profile';
import { getSplit } from '@/db/plan';
import {
  finishedSessionsBetween,
  getOpenSession,
  getSessionOrder,
  getSetCounts,
  getSwaps,
  listSetLogs,
  type Lift,
} from '@/db/sessions';
import { getOwner } from '@/db/wearSync';
import { startOfDay, startOfWeek } from '@/lib/dates';
import { APP_VERSION } from '@/lib/updates';
import { WEEK } from '@/lib/week';

// Everything the watch needs to run a session with the phone far away (format in
// docs/wear-os.md): the plan, every exercise (so a swap works), what each was last time
// (pre-fill) and its best (new best), the bar picked for each barbell lift, which days are
// done this week, and the session open on the phone, if any. Weights are kg, as stored.

type SnapLift = Lift;

export type Snapshot = {
  v: 1;
  at: number;
  app: string;
  units: 'kg' | 'lb';
  rest: { sets: number | null; exercises: number | null };
  week: number[];
  days: {
    id: string;
    weekday: number | null;
    name: string;
    items: {
      id: string;
      ex: string;
      sets: number;
      repsMin: number;
      repsMax: number;
      secMin: number;
      secMax: number;
      rest: number;
    }[];
  }[];
  exercises: Record<
    string,
    { name: string; muscle: string; equipment: string; tracking: string; note: string | null; custom: boolean }
  >;
  last: Record<string, SnapLift[]>;
  best: Record<string, SnapLift>;
  bars: Record<string, number>;
  doneThisWeek: string[];
  doneToday: string[];
  open: null | {
    id: string;
    dayId: string;
    startedAt: number;
    owner: { device: 'phone' | 'watch'; since: number };
    sets: { id: string; ex: string; i: number; kg: number; reps: number; sec: number; m: number; doneAt: number }[];
    counts: Record<string, number>;
    swaps: Record<string, string>;
    order: string[];
  };
};

const liftCols = `kg, reps, COALESCE(duration_sec, 0) AS sec, COALESCE(distance_m, 0) AS m`;

function bestOrder(tracking: string) {
  if (tracking === 'reps') return 'reps DESC, kg DESC';
  if (tracking === 'time') return 'sec DESC';
  if (tracking === 'cardio') return 'm DESC, sec DESC';
  return 'kg DESC, reps DESC';
}

export async function buildSnapshot(db: SQLiteDatabase): Promise<Snapshot> {
  const profile = await getProfile(db);
  const split = await getSplit(db);
  const open = await getOpenSession(db);
  const skip = open?.id ?? null;

  const rows = await db.getAllAsync<{
    id: string;
    name: string;
    muscle: string;
    equipment: string;
    tracking: string;
    note: string | null;
    is_custom: number;
  }>('SELECT id, name, muscle, equipment, tracking, note, is_custom FROM exercise ORDER BY name');
  const exercises: Snapshot['exercises'] = {};
  for (const r of rows) {
    exercises[r.id] = {
      name: r.name,
      muscle: r.muscle,
      equipment: r.equipment,
      tracking: r.tracking,
      note: r.note,
      custom: r.is_custom === 1,
    };
  }

  // Last time and best, for every exercise with any history (a swap can pick any of them).
  // The open session is left out, as the workout screen does.
  const last: Snapshot['last'] = {};
  const best: Snapshot['best'] = {};
  const logged = await db.getAllAsync<{ exercise_id: string; session_id: string }>(
    `SELECT exercise_id, session_id FROM (
       SELECT exercise_id, session_id,
              ROW_NUMBER() OVER (PARTITION BY exercise_id ORDER BY done_at DESC) AS n
       FROM set_log WHERE ($skip IS NULL OR session_id != $skip))
     WHERE n = 1`,
    { $skip: skip },
  );
  for (const { exercise_id, session_id } of logged) {
    last[exercise_id] = await db.getAllAsync<SnapLift>(
      `SELECT ${liftCols} FROM set_log WHERE exercise_id = ? AND session_id = ? ORDER BY set_index`,
      exercise_id,
      session_id,
    );
    const top = await db.getFirstAsync<SnapLift>(
      `SELECT ${liftCols} FROM set_log
       WHERE exercise_id = $ex AND ($skip IS NULL OR session_id != $skip)
       ORDER BY ${bestOrder(exercises[exercise_id]?.tracking ?? 'weight')} LIMIT 1`,
      { $ex: exercise_id, $skip: skip },
    );
    if (top) best[exercise_id] = top;
  }

  // Bars chosen on the plate line (PlateLine.tsx), per exercise, in the user's units.
  const units = profile?.units ?? 'kg';
  const bars: Snapshot['bars'] = {};
  const barRows = await db.getAllAsync<{ key: string; value: string }>(
    'SELECT key, value FROM meta WHERE key LIKE ?',
    `bar:${units}:%`,
  );
  for (const r of barRows) {
    const n = Number(r.value);
    if (n > 0) bars[r.key.slice(`bar:${units}:`.length)] = n;
  }

  const week = await finishedSessionsBetween(db, startOfWeek(), Date.now() + 1);
  const dayStart = startOfDay();
  const ids = (list: typeof week) => [...new Set(list.flatMap((s) => (s.splitDayId ? [s.splitDayId] : [])))];

  let openSnap: Snapshot['open'] = null;
  if (open?.splitDayId) {
    const owner = await getOwner(db, open.id);
    const logs = await listSetLogs(db, open.id);
    const order = await getSessionOrder(db, open.id);
    openSnap = {
      id: open.id,
      dayId: open.splitDayId,
      startedAt: open.startedAt,
      owner: owner ? { device: owner.device, since: owner.since } : { device: 'phone', since: open.startedAt },
      sets: logs.map((l) => ({
        id: l.id,
        ex: l.exerciseId,
        i: l.setIndex,
        kg: l.kg,
        reps: l.reps,
        sec: l.sec,
        m: l.m,
        doneAt: l.doneAt,
      })),
      counts: Object.fromEntries(await getSetCounts(db, open.id)),
      swaps: Object.fromEntries(await getSwaps(db, open.id)),
      order: [...order.entries()].sort((a, b) => a[1] - b[1]).map(([id]) => id),
    };
  }

  return {
    v: 1,
    at: Date.now(),
    app: APP_VERSION,
    units,
    rest: { sets: profile?.restSetsSec ?? null, exercises: profile?.restExercisesSec ?? null },
    week: WEEK,
    days:
      split?.days.map((d) => ({
        id: d.id,
        weekday: d.weekday,
        name: d.name.trim() || 'New day',
        items: d.exercises.map((e) => ({
          id: e.id,
          ex: e.exercise.id,
          sets: e.sets,
          repsMin: e.repsMin,
          repsMax: e.repsMax,
          secMin: e.secMin,
          secMax: e.secMax,
          rest: e.restSec,
        })),
      })) ?? [],
    exercises,
    last,
    best,
    bars,
    doneThisWeek: ids(week),
    doneToday: ids(week.filter((s) => s.startedAt >= dayStart)),
    open: openSnap,
  };
}
