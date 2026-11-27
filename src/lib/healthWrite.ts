import { Platform } from 'react-native';

// Writes a watch session into Health Connect (Android only): one weightlifting exercise
// session and the heart rate measured during it. Only when the user turned it on in
// Profile → Watch; asking for permission happens there.

export type Workout = { start: number; end: number; title: string; samples: [number, number][] };

const WRITE = [
  { accessType: 'write', recordType: 'ExerciseSession' },
  { accessType: 'write', recordType: 'HeartRate' },
] as const;

export async function askHealthWrite(): Promise<boolean> {
  if (Platform.OS !== 'android') return false;
  try {
    const hc = await import('react-native-health-connect');
    if ((await hc.getSdkStatus()) !== hc.SdkAvailabilityStatus.SDK_AVAILABLE) return false;
    if (!(await hc.initialize())) return false;
    const granted = await hc.requestPermission([...WRITE]);
    return granted.some((p) => 'recordType' in p && p.recordType === 'ExerciseSession' && p.accessType === 'write');
  } catch {
    return false;
  }
}

export async function writeWorkout(w: Workout): Promise<void> {
  if (Platform.OS !== 'android' || w.end <= w.start) return;
  const hc = await import('react-native-health-connect');
  if (!(await hc.initialize())) return;
  const iso = (ms: number) => new Date(ms).toISOString();
  const inside = w.samples.filter(([t, bpm]) => t >= w.start && t <= w.end && bpm > 0 && bpm < 300);
  await hc.insertRecords([
    {
      recordType: 'ExerciseSession',
      startTime: iso(w.start),
      endTime: iso(w.end),
      exerciseType: hc.ExerciseType.WEIGHTLIFTING,
      title: w.title,
    },
  ]);
  if (inside.length) {
    await hc.insertRecords([
      {
        recordType: 'HeartRate',
        startTime: iso(inside[0][0]),
        endTime: iso(Math.max(inside[inside.length - 1][0], inside[0][0] + 1000)),
        samples: inside.map(([t, bpm]) => ({ time: iso(t), beatsPerMinute: Math.round(bpm) })),
      },
    ]);
  }
}
