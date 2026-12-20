# Spotter for Wear OS

A standalone watch app for the case where the phone is **far away** (locker, bag). The
watch runs a whole session on its own and syncs when the two meet again. With the phone
nearby, the phone's lock-screen card (Log set / Skip rest) already shows on the watch.

Code: `wear/` (Kotlin, Compose for Wear OS). Phone side: `modules/spotter-wear` (Expo
module) and `src/lib/wear*.ts`, `src/db/wearSync.ts`.

## 1. Audit: what the watch must respect

Read from `src/app/workout/[id].tsx`, `src/db/sessions.ts`, `src/db/plan.ts`,
`src/lib/plates.ts`, `src/lib/scheme.ts`, `src/lib/tracking.ts`, `src/state/liveSession.ts`.

| Rule | Phone today | Watch |
|---|---|---|
| **Set types** (`exercise.tracking`) | `weight`: kg × reps (blank kg = bodyweight, 0). `reps`: reps only. `time`: seconds. `cardio`: minutes + optional distance (km with kg, mi with lb). | Same four. Crown changes the focused number. |
| **Stored values** | `set_log.kg` (always kg), `reps`, `duration_sec`, `distance_m`; unused fields 0/null. | Same. Watch converts lb → kg before logging. |
| **Units** | `profile.units` kg/lb, display only. 1 lb = 1/2.2046226218 kg. | From the snapshot. Crown step 2.5 kg / 5 lb, 1 rep, 5 s, 0.5 min, 0.1 km. |
| **Rep ranges** | `reps_min`–`reps_max` (8–12); `target_sec_min/max` for time/cardio. | Shown under the name: "3 sets · 8–12 reps". |
| **Pre-fill** | Same set from the last session with that exercise, else its last set, else the bottom of the range with blank kg. | Same, from `last` in the snapshot. |
| **Carry weight down** | First time on a lift, a ticked weight fills later blank kg rows. | Same. |
| **Rest** | After a set: `profile.rest_sets_sec` ?? exercise `rest_sec`. After an exercise's last set: `rest_exercises_sec` ?? that. None after the session's last set. +15 s, Skip. | Same rules, +15 s / Skip, two buzzes at the end, 3-2-1 ticks. |
| **Exercise order** | Plan order (`day_exercise.position`), changed per session in `session_order`. | Shown in session order. Reorder isn't on the watch; it keeps the phone's order. |
| **Next set** | The open exercise's first unticked set, else the next open exercise (wraps). | Same. |
| **One-day swaps** | `session_swap(day_exercise_id → exercise_id)`. A ticked exercise can't be replaced. | Swap from the library list on the watch, same rule. |
| **Custom exercises** | `is_custom = 1`, UUID ids, own tracking, no demo. | In the snapshot like any other. No demos on the watch. |
| **Notes** | `exercise.note`, one per exercise, edited on the phone. | Shown on the set screen, read only. |
| **Plate math** | Barbell only. Bars 20/15/10 kg or 45/35/25 lb, plates 25…1.25 kg / 45…2.5 lb, per-exercise bar in meta `bar:<units>:<id>`. | Same algorithm, tap to show, tap the bar to cycle. Bar choices come from the snapshot. |
| **Fewer sets** | Add set / remove any set (`session_sets`, re-indexes later sets). | + set, − set (only an unticked last set), so set indexes never shift under the other device. Untick allowed. |
| **New best** | Beats every earlier session and today's sets (`beats()` per tracking). | Same, from `best` in the snapshot. "new best." in red. |
| **Leave / resume** | Session stays open; UI state in meta `workout_ui`. | Leave with Back; Today shows Resume; state on disk. |
| **Finish** | `endSession`: no sets = discarded, else `finished_at`. | Same. |

## 2. Data snapshot (phone → watch)

A Data Layer `DataItem` at `/spotter/snapshot`, JSON in an Asset (no 100 KB limit).
Pushed when data changes (debounced 2 s), on app open, and from Profile → Watch.

```json
{
  "v": 1,
  "at": 1795896000000,
  "app": "1.9.0",
  "units": "kg",
  "rest": { "sets": null, "exercises": null },
  "week": [6, 7, 1, 2, 3, 4, 5],
  "days": [
    {
      "id": "6f0c…", "weekday": 6, "name": "Full Body A",
      "items": [
        { "id": "a1…", "ex": "barbell-squat", "sets": 3, "repsMin": 6, "repsMax": 10, "secMin": 30, "secMax": 60, "rest": 120 },
        { "id": "a2…", "ex": "barbell-bench-press", "sets": 3, "repsMin": 6, "repsMax": 10, "secMin": 30, "secMax": 60, "rest": 120 },
        { "id": "a5…", "ex": "plank", "sets": 3, "repsMin": 8, "repsMax": 12, "secMin": 30, "secMax": 60, "rest": 60 }
      ]
    }
  ],
  "exercises": {
    "barbell-squat": { "name": "Barbell Squat", "muscle": "legs", "equipment": "barbell", "tracking": "weight", "note": "belt on from 80" },
    "plank": { "name": "Plank", "muscle": "core", "equipment": "bodyweight", "tracking": "time", "note": null }
  },
  "last": { "barbell-squat": [ { "kg": 80, "reps": 8, "sec": 0, "m": 0 }, { "kg": 80, "reps": 7, "sec": 0, "m": 0 } ] },
  "best": { "barbell-squat": { "kg": 85, "reps": 5, "sec": 0, "m": 0 } },
  "bars": { "barbell-squat": 20 },
  "doneThisWeek": ["6f0c…"],
  "doneToday": [],
  "open": null
}
```

`exercises` carries the whole library (134 names, ~15 KB) so a swap works on the watch.
`open` is the phone's open session, if any:

```json
{
  "id": "4b9e…", "dayId": "6f0c…", "startedAt": 1795899600000,
  "owner": { "device": "phone", "since": 1795899600000 },
  "sets": [ { "id": "c3…", "ex": "barbell-squat", "i": 0, "kg": 80, "reps": 8, "sec": 0, "m": 0, "doneAt": 1795899700000 } ],
  "counts": { "a1…": 4 },
  "swaps": { "a2…": "dumbbell-bench-press" },
  "order": ["a1…", "a5…", "a2…"]
}
```

## 3. Set-log format (watch → phone)

The watch keeps an **outbox** of operations. Each sync sends the unsent ones as one
`DataItem` at `/spotter/ops/<batch id>`; the phone stores it, applies it, then deletes it
(that's the ack). Every op has its own `op` id, so a batch delivered twice changes nothing.

```json
{
  "batch": "w-01J…",
  "from": "watch",
  "ops": [
    { "op": "o1", "type": "session", "id": "9d2a…", "dayId": "6f0c…", "startedAt": 1795986000000, "device": "watch" },
    { "op": "o2", "type": "set", "id": "e71f…", "session": "9d2a…", "ex": "barbell-squat", "i": 0,
      "kg": 82.5, "reps": 8, "sec": 0, "m": 0, "doneAt": 1795986120000, "at": 1795986120000 },
    { "op": "o3", "type": "unset", "id": "e71f…", "session": "9d2a…", "at": 1795986150000 },
    { "op": "o4", "type": "count", "session": "9d2a…", "item": "a1…", "sets": 4, "at": 1795986160000 },
    { "op": "o5", "type": "swap", "session": "9d2a…", "item": "a2…", "ex": "dumbbell-bench-press", "at": 1795986170000 },
    { "op": "o6", "type": "owner", "session": "9d2a…", "device": "watch", "since": 1795986000000 },
    { "op": "o7", "type": "heart", "session": "9d2a…", "avg": 118, "max": 161,
      "samples": [[1795986000000, 92], [1795986060000, 121]] },
    { "op": "o8", "type": "finish", "session": "9d2a…", "finishedAt": 1795989000000 }
  ]
}
```

## 3b. Live state (both ways)

While a session is open, the device running it sends where it is on every change, as one
small DataItem that's replaced each time: `/spotter/live/phone` and `/spotter/live/watch`.
The other device shows that moment (the set, the rest counting down) and "Continue here"
carries on from it.

- **Phone → watch:** `{ v, at, open, owner }`. `open` is the snapshot's `open` plus `ui`:
  `{ item, restEndsAt, restTotal, restNote, into, lifts }` (the exercise on screen, the
  rest, what it hands over to, numbers on unticked rows). `open` is null once it ends;
  `owner` is the last takeover, so a watch still running it knows the phone took it.
  The watch uses whichever of this and the snapshot has the newer `at`.
- **Watch → phone:** `{ type: "live", at, session, since, item, restEndsAt, restTotal,
  restNote, into, lifts, line, done, total }`, filed in meta `workout_ui`. Deleted when the
  session leaves the watch. Sets still travel as ops (section 3), which are never lost.
- Only the owner sends, so the two can't echo each other.
- On opening, the phone also collects anything still waiting in the Data Layer: Android
  won't start the listener of an app it has force-stopped.

## 4. Handoff rules

1. **One owner.** Each open session has an owner (`phone` or `watch`) and the time it took
   over (`since`). Only the owner logs. The other device shows "on your watch" /
   "on your phone" with a **Continue here** button.
2. **Phone → watch.** The snapshot carries the open session. On the watch, Today shows
   "Continue Full Body A". Continue sets owner = watch (now) and sends it. If the phone
   is reachable it switches its workout screen to "On your watch" at once. If not, the
   phone learns at the next sync.
3. **Watch → phone.** Opening the workout on the phone while the watch owns it asks
   "Continue here?". Yes = owner phone (now), sent to the watch, which then shows
   "Continued on your phone" and stops its timer.
4. **The later takeover wins** (`since`). Neither device ever waits for the other, so
   taking over always works offline. A takeover is stamped at least 1 ms after the one it
   replaces, so two clocks a few seconds apart can't bounce a session back.
   The session carries on from the same moment: same exercise, the rest with the same time
   left, numbers not ticked yet, the heart rate so far. A set ticked just before a
   takeover that lands just after it is merged into the workout on screen.
5. **Both logged while apart.** Sets merge by their unique id: the same id is the same
   set (the newer `at` wins), so nothing duplicates. Two *different* sets in the same slot
   (same session, exercise and set number) are both real: the later one moves to the next
   free set number and the exercise's set count grows. Nothing is lost.
6. **Deletes stick.** An unticked set leaves a tombstone (`set_log_tombstone`), so an old
   copy arriving later can't bring it back.
7. **Finish wins once.** The first `finish` sets `finished_at`. Sets that arrive later for
   a finished session are still saved; it stays finished.
8. **Two sessions started apart** (phone and watch both started a day) stay two sessions.
   One with no sets is discarded, the same as ending an empty session today.
9. **Watch-only sessions** are created on the phone exactly as if the phone ran them
   (`session.device = 'watch'`), so progress, best lifts, new bests, recap cards, widgets
   and backups all include them with no extra code.

## 5. Schema (migration 10)

- `session.device` (`phone` | `watch`, default phone)
- `session_heart` (session_id, avg_bpm, max_bpm, samples_json, timestamps)
- `set_log_tombstone` (id, session_id, deleted_at, timestamps)
- `wear_op` (op id, applied_at), so a replayed op is skipped
- meta `session_owner` = `{ session, device, since }`

## 6. Build milestones

1. Plan (this file).
2. Phone: migration 10, merge code (`src/db/wearSync.ts`), Expo module with the Data Layer
   listener, snapshot push, inbox drain, owner handling on the workout screen and Resume bar.
3. Watch: project, theme, snapshot store, outbox, Today → exercises → set → rest → locked in.
4. Watch: Ongoing Activity, Tile, screen on during sets, rest alarm with vibration.
5. Heart rate (Health Services exercise client) → `session_heart` → Health Connect
   (Profile toggle, off by default).
6. Release: GitHub Action `wear-apk.yml`, update check, What's new, website, parity.

## Signing (once)

Wear OS only pairs Data Layer apps with the **same package and signing key**. The phone
APK is signed by EAS's managed keystore, so the watch must be too:

```sh
npx eas-cli credentials -p android     # Keystore: Download → spotter.jks + passwords
base64 -w0 spotter.jks > spotter.jks.b64
gh secret set WEAR_KEYSTORE_BASE64 < spotter.jks.b64
gh secret set WEAR_KEYSTORE_PASSWORD     # paste the keystore password
gh secret set WEAR_KEY_ALIAS             # paste the key alias
gh secret set WEAR_KEY_PASSWORD          # paste the key password
rm spotter.jks spotter.jks.b64
```

Test builds without these secrets use the debug key: they run, but won't talk to the
release phone app.

## Testing

### Wear OS emulator paired with your phone

1. Install **Android Studio** (it brings the SDK, `adb` and the emulator).
2. **Device Manager → + → Wear OS → Wear OS Large Round** (API 35 or 36). Start it.
3. Phone on USB with USB debugging on, the **Wear OS** app from the Play Store installed.
   In Device Manager, on the emulator: **⋮ → Pair Wearable**, pick your phone, follow it.
4. Phone: install Spotter **v1.9.0** (the release APK, signed by EAS).
5. Watch: it must have the **same key**. Download it once (`npx eas-cli credentials -p android`
   → Keystore → Download), then:
   ```sh
   cd wear
   SPOTTER_KEYSTORE=/path/spotter.jks SPOTTER_KEYSTORE_PASSWORD=… SPOTTER_KEY_ALIAS=… SPOTTER_KEY_PASSWORD=… \
     ./gradlew :app:assembleRelease
   adb -s emulator-5554 install -r app/build/outputs/apk/release/app-release.apk
   ```
   (Or take `Spotter-wear-v1.9.0.apk` from the release.)
6. Open Spotter on the phone with the emulator paired: Profile → Watch says it's
   connected; tap **Send your plan to the watch now**.
7. The emulator has no real heart sensor. Fake one:
   `adb -s emulator-5554 shell am broadcast -a "whs.USE_SYNTHETIC_PROVIDERS" com.google.android.wearable.healthservices`
   then `… -a "whs.synthetic.user.START_WALKING" …`. The crown is **Extended controls → Rotary input**.
8. "Phone far away": an emulator talks to the phone over the USB link, so unplug the phone
   (or turn off its Wi-Fi and Bluetooth). Log a session on the watch, plug back in, and it
   appears on the phone.

### Real watch, quick checklist

- [ ] Profile → Watch on the phone names the watch; Send your plan works.
- [ ] Watch Today shows today's day (or Rest day / the still-open day), Start plays "locked in.".
- [ ] Phone in a bag, Bluetooth off: a whole session on the watch. Crown changes weight in 2.5 kg
      (5 lb) steps, ✓ logs, rest counts down and buzzes twice with the screen off, +15 s and Skip work.
- [ ] A reps-only, a timed (plank) and a cardio exercise all log the right numbers.
- [ ] Notes show under the name; "plates" on a barbell lift shows each side, tap cycles the bar.
- [ ] Add set, remove the last set, swap an exercise, untick a set: all show on the phone later.
- [ ] Swipe back mid-session: the watch face shows the Ongoing Activity; Today offers Resume.
- [ ] Tile "Today's session" shows the day and starts it.
- [ ] Finish: "good session." with minutes, sets, avg bpm. Bluetooth on: the session shows on the
      phone with the same sets, best lifts and new bests, the month recap, widgets; a backup includes it.
- [ ] Start on the phone, then Continue here on the watch: the phone shows "On your watch".
      Continue here on the phone: the watch says "Continued on your phone." No set appears twice.
- [ ] Mid-rest, Continue here both ways: the countdown carries on, only the device that has the
      session buzzes, and the exercise and typed numbers are the same.
- [ ] While the watch runs it, the phone's Resume bar and "On your watch" follow its set and rest;
      Today shows Resume by itself when a session starts on the watch.
- [ ] Profile → Watch → Save to Health Connect on: the watch session and its heart rate are in Health Connect.
