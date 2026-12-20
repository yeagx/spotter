import type { SQLiteDatabase } from 'expo-sqlite';
import { useEffect, useState } from 'react';

import { getOwner, type Owner } from '@/db/wearSync';

// Who's running the open session right now, the phone or the watch, for the workout
// screen and the Resume bar. Changes arrive from the watch (lib/wear) or from a
// "Continue here" on the phone.

const listeners = new Set<(o: Owner) => void>();

export function emitOwner(owner: Owner) {
  for (const l of listeners) l(owner);
}

export function onOwner(listener: (o: Owner) => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

// Sets the watch logged arriving for a session the phone has since taken over (the last
// one before "Continue here", say): the workout on screen reloads to include them.
const mergeListeners = new Set<(sessions: string[]) => void>();

export function emitMerged(sessions: string[]) {
  for (const l of mergeListeners) l(sessions);
}

export function onMerged(listener: (sessions: string[]) => void): () => void {
  mergeListeners.add(listener);
  return () => mergeListeners.delete(listener);
}

// 'watch' while the watch owns this session, else 'phone'. Undefined until known.
export function useSessionDevice(db: SQLiteDatabase, sessionId: string | null | undefined) {
  const [device, setDevice] = useState<'phone' | 'watch' | undefined>(undefined);
  useEffect(() => {
    if (!sessionId) {
      setDevice('phone');
      return;
    }
    let active = true;
    let since = 0;
    getOwner(db, sessionId)
      .then((o) => {
        if (!active || !o) {
          if (active) setDevice((d) => d ?? 'phone');
          return;
        }
        since = o.since;
        setDevice(o.device);
      })
      .catch(() => active && setDevice('phone'));
    const off = onOwner((o) => {
      if (o.session !== sessionId || o.since < since) return;
      since = o.since;
      setDevice(o.device);
    });
    return () => {
      active = false;
      off();
    };
  }, [db, sessionId]);
  return device;
}
