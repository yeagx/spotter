// What's new, shown once on the first open after an update. Newest first.
//
// Add an entry only when a release brings something people would want to know about;
// a fixes-only release gets no entry and the app says nothing. Keep each item to a
// title and one plain line, in Spotter's voice: short, no hype, no emoji.
// An entry for a version above app.json's is never shown, so notes can be written ahead.

export type WhatsNewItem = { title: string; line: string };
export type WhatsNewEntry = { version: string; items: WhatsNewItem[] };

export const WHATS_NEW: WhatsNewEntry[] = [
  {
    version: '1.9.0',
    items: [
      {
        title: 'Spotter on your watch',
        line: 'Leave your phone in the locker. Spotter on a Wear OS watch runs the whole session, with rest buzzes and heart rate, and syncs when you’re back.',
      },
      {
        title: 'Continue anywhere',
        line: 'Start on the phone and carry on from the watch, or the other way round. Nothing logs twice and nothing gets lost.',
      },
      {
        title: 'Heart rate, kept',
        line: 'Sessions from the watch show your average and top heart rate, and can go to Health Connect. Profile → Watch.',
      },
    ],
  },
  {
    version: '1.8.0',
    items: [
      {
        title: 'Spotter on iPhone',
        line: 'The whole app on iPhone too: widgets, the workout on the lock screen, check-ins from Apple Health, music and Focus mode.',
      },
      {
        title: 'Waves that follow the song',
        line: 'On Android, the music strip’s bars can move with the music itself. Open the player once to turn it on.',
      },
    ],
  },
  {
    version: '1.7.2',
    items: [
      {
        title: 'A fuller widget',
        line: 'The Today widget fills its space with your exercises, and a long day fades out at the bottom instead of turning pages.',
      },
      {
        title: 'Opens from the widget',
        line: 'Tap any Spotter widget and the app grows out of it, on phones whose launcher supports it.',
      },
    ],
  },
  {
    version: '1.7.1',
    items: [
      {
        title: 'Music, no special access',
        line: 'Play, pause and skip from the workout without Notification access, so Spotter installs cleanly. Tap the strip for previous and next.',
      },
      {
        title: 'Focus you can feel',
        line: 'A crisp click as Do Not Disturb turns on with your session, a soft one as it turns off.',
      },
      {
        title: 'Any day’s card',
        line: 'Tap a day you trained on Today’s week strip to save or share its session card.',
      },
      {
        title: 'The widget turns pages',
        line: 'A long day no longer gets cut off. Tap 1 / 2 at the bottom of the Today widget for the rest.',
      },
      {
        title: 'Smoother picking',
        line: 'The exercise library and swap list open and tick without stutter.',
      },
    ],
  },
  {
    version: '1.7.0',
    items: [
      {
        title: 'Your music, in the workout',
        line: 'What’s playing in Spotify, YouTube or any player shows above your button, with its controls. Turn it on in Profile.',
      },
      {
        title: 'Focus mode',
        line: 'Do Not Disturb while you train, off again when you finish. Your rest timer still comes through. In Profile.',
      },
      {
        title: 'Leave mid-session',
        line: 'Back takes you anywhere in the app. The session keeps running, and Resume brings you to the same set.',
      },
      {
        title: 'Moving phones',
        line: 'Back up everything to one file in Profile, then restore it on the new phone.',
      },
      {
        title: 'Cards that fit',
        line: 'Session and month cards now share whole in any chat, with the time you trained up top.',
      },
    ],
  },
  {
    version: '1.6.1',
    items: [
      {
        title: 'Updates come to you',
        line: 'When a new version is out, Spotter sends a notification and the dot is waiting on Today. No need to check.',
      },
    ],
  },
  {
    version: '1.6.0',
    items: [
      {
        title: 'Progress photos',
        line: 'Add front, side and back photos when you check in. Body shows your first next to your latest; Compare puts any two side by side.',
      },
      {
        title: 'Your set, on the lock screen',
        line: 'While you train, the next set and when rest ends sit on your lock screen. Log set ticks it without unlocking.',
      },
      {
        title: 'Ready-made plans',
        line: 'Full Body, Upper / Lower or Push / Pull / Legs in one tap, from Edit split. Change anything after.',
      },
    ],
  },
  {
    version: '1.5.0',
    items: [
      {
        title: 'Not everything is kg × reps',
        line: 'Treadmill and bike log minutes and distance, a plank logs seconds, crunches just reps. Bests and history follow.',
      },
      {
        title: 'Do another one first',
        line: 'Swap in a workout now lists the rest of today’s session too. Pick one and it moves up; this one comes right after.',
      },
      {
        title: 'Your order',
        line: 'Edit day has Reorder. Move the cardio to the start and every workout follows it.',
      },
    ],
  },
  {
    version: '1.4.0',
    items: [
      {
        title: 'A bigger library',
        line: '79 more exercises, each with a demo: overhead cable extension, deadlift, pec deck, shrugs, chin-up and the rest of the basics.',
      },
      {
        title: 'Your own demos',
        line: 'A custom exercise takes a photo, GIF or short clip from your gallery. It plays silent, on a loop, like the rest.',
      },
      {
        title: 'Swap for today',
        line: 'Machine taken? Tap the arrows beside an exercise in a workout and pick another. Your plan stays as it is.',
      },
      {
        title: 'A note that stays',
        line: 'Seat 4, narrow grip. Write it once on any exercise and it’s there every time you train it.',
      },
      {
        title: 'Plates, worked out',
        line: 'On barbell lifts the workout shows what goes on each side. Tap it to change the bar.',
      },
      {
        title: 'How a lift is going',
        line: 'Each exercise page has its trend and your last sessions, set by set.',
      },
      {
        title: 'A card for today',
        line: 'Finish a session and share it as a card: what you moved, each top set, new bests in red.',
      },
      {
        title: 'From your scale',
        line: 'On Check in, Fill from Health Connect brings in your latest weigh-in. Android only.',
      },
      {
        title: 'A little more feel',
        line: 'Ticks draw themselves, numbers run up, charts draw in, and the app taps back when you press.',
      },
    ],
  },
  {
    version: '1.3.0',
    items: [
      {
        title: 'Rest that finds you',
        line: 'When a rest ends with your phone locked or in a pocket, a short sound and a buzz tell you. Choose sound, vibrate or off in Profile.',
      },
      {
        title: 'Your rest, your call',
        line: 'Set the rest between sets and between exercises in Profile → Rest timer.',
      },
      {
        title: 'A day that slipped by',
        line: 'Didn’t make it in? That day stays open until the week ends. On a rest day it becomes your session; on a training day it waits under today’s.',
      },
      {
        title: 'What it works',
        line: 'Every exercise shows exactly what it targets, when you pick it and while you train. Search finds muscles too: try "quads".',
      },
      {
        title: 'Fewer sets is fine',
        line: 'Tap a set number in a workout to remove that set, ticked or not. Your plan stays as it is.',
      },
    ],
  },
  {
    version: '1.2.0',
    items: [
      {
        title: 'Updates find you',
        line: 'Spotter checks for a new version once a day. When there is one, a small dot shows on your picture; the update waits in Profile.',
      },
    ],
  },
  {
    version: '1.1.0',
    items: [
      {
        title: 'Home screen widgets',
        line: 'Today, your month, a best lift, body and a one-tap Start. Hold your home screen and add them from Widgets.',
      },
    ],
  },
];
