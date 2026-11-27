import { useSQLiteContext } from 'expo-sqlite';
import { useEffect, useState } from 'react';
import { AppState, Linking, StyleSheet, Text, View } from 'react-native';

import { Segmented } from '@/components/Segmented';
import { getMeta, setMeta } from '@/db/meta';
import { askHealthWrite } from '@/lib/healthWrite';
import { HC_WRITE_KEY, listWatches, pushSnapshot, wearSupported, type Watch } from '@/lib/wear';
import { WEAR_INSTALL_PAGE } from '@/lib/updates';
import { colors, radius, size, space, type } from '@/theme';

// "Watch" in Profile (Android): whether a Wear OS watch with Spotter is paired, a way to
// send it the plan now, and writing watch workouts to Health Connect. Absent on iPhone
// and on builds without the watch module.

const ON_OFF: { value: 'on' | 'off'; label: string }[] = [
  { value: 'on', label: 'On' },
  { value: 'off', label: 'Off' },
];

export function WatchSettings() {
  const db = useSQLiteContext();
  const [watches, setWatches] = useState<Watch[] | null>(null);
  const [sent, setSent] = useState<'idle' | 'sending' | 'sent' | 'failed'>('idle');
  const [health, setHealth] = useState(false);

  useEffect(() => {
    if (!wearSupported) return;
    const look = () => listWatches().then(setWatches);
    look();
    getMeta(db, HC_WRITE_KEY).then((v) => setHealth(v === '1'), () => {});
    const sub = AppState.addEventListener('change', (s) => s === 'active' && look());
    return () => sub.remove();
  }, [db]);

  if (!wearSupported) return null;

  const withApp = watches?.find((w) => w.hasApp) ?? null;
  const paired = watches?.[0] ?? null;
  const status =
    watches === null
      ? 'Looking for your watch…'
      : withApp
        ? `${withApp.name} · ${withApp.connected ? 'connected' : 'not near right now'}`
        : paired
          ? `Spotter isn’t on ${paired.name} yet.`
          : 'No Wear OS watch paired with this phone.';

  const send = async () => {
    setSent('sending');
    setSent((await pushSnapshot(db, true)) ? 'sent' : 'failed');
  };

  const setHealthWrite = async (on: boolean) => {
    if (on && !(await askHealthWrite())) {
      setHealth(false);
      return;
    }
    setHealth(on);
    await setMeta(db, HC_WRITE_KEY, on ? '1' : '0');
  };

  return (
    <View style={styles.card}>
      <Text style={styles.title}>Watch</Text>
      <View style={styles.block}>
        <Text style={styles.rowLabel}>{status}</Text>
        <Text style={styles.hint}>
          Leave your phone in the locker: Spotter on a Wear OS watch runs the whole session and brings it back here
          when the two meet.
        </Text>
        {withApp ? (
          <Text accessibilityRole="button" onPress={send} style={[styles.hint, styles.link, styles.tap]}>
            {sent === 'sending'
              ? 'Sending…'
              : sent === 'sent'
                ? 'Sent. Your watch has your plan.'
                : sent === 'failed'
                  ? 'Couldn’t reach the watch. Try again'
                  : 'Send your plan to the watch now'}
          </Text>
        ) : (
          <Text
            accessibilityRole="link"
            onPress={() => Linking.openURL(WEAR_INSTALL_PAGE)}
            style={[styles.hint, styles.link, styles.tap]}
          >
            How to put Spotter on your watch
          </Text>
        )}
      </View>
      <View style={styles.block}>
        <View style={styles.rowText}>
          <Text style={styles.rowLabel}>Save to Health Connect</Text>
          <Text style={styles.hint}>Sessions from the watch, with their heart rate.</Text>
        </View>
        <Segmented options={ON_OFF} value={health ? 'on' : 'off'} onChange={(v) => setHealthWrite(v === 'on')} />
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  card: { borderRadius: radius.md, backgroundColor: colors.surface, padding: space[4], gap: space[4] },
  title: { ...type.bodyStrong, color: colors.ink },
  block: { gap: space[2] },
  rowText: { flexShrink: 1, gap: space[1] },
  rowLabel: { ...type.body, color: colors.ink },
  hint: { ...type.caption, color: colors.inkMuted },
  link: { color: colors.ink, textDecorationLine: 'underline' },
  tap: { minHeight: size.tapTarget, textAlignVertical: 'center' },
});
