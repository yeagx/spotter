import Constants from 'expo-constants';
import { Platform } from 'react-native';

// Where release APKs are published. Must match the GitHub repo the releases go to.
export const GITHUB_REPO = 'yeagx/spotter';

export const APP_VERSION = Constants.expoConfig?.version ?? '0.0.0';

// iPhone builds are an unsigned IPA that people sign themselves (AltStore, SideStore,
// Sideloadly), and iOS lets no app install another, so an update can't be a one-tap
// download: it opens the website's iPhone section, which links the new IPA and Spotter's
// AltStore/SideStore source (/altstore.json). With the source added, AltStore or
// SideStore offers each new version itself and updates Spotter in place, data kept.
export const IOS_INSTALL_PAGE = 'https://spotter-eg.vercel.app/#ios';

// The Wear OS watch app is its own APK on the same release (Spotter-wear-vX.Y.Z.apk).
// A phone can't install onto a watch by itself; the website's Wear OS section shows how
// (Wear Installer 2, or ADB over Wi-Fi).
export const WEAR_INSTALL_PAGE = 'https://spotter-eg.vercel.app/#wear';

type Version = [number, number, number];

// Tags are vMAJOR.MINOR.PATCH and match app.json's version.
export function parseVersion(s: string): Version | null {
  const m = s.trim().match(/^v?(\d+)\.(\d+)\.(\d+)$/);
  return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : null;
}

export function isNewer(candidate: string, current: string): boolean {
  const a = parseVersion(candidate);
  const b = parseVersion(current);
  if (!a || !b) return false;
  for (let i = 0; i < 3; i++) {
    if (a[i] !== b[i]) return a[i] > b[i];
  }
  return false;
}

// `watchUrl`: the release also has a watch APK (Android only).
export type Release = { version: string; notes: string; url: string; watchUrl?: string };

export type UpdateResult = { status: 'latest' } | { status: 'available'; release: Release };

type GitHubRelease = {
  tag_name: string;
  body: string | null;
  html_url: string;
  assets: { name: string; browser_download_url: string }[];
};

// Asks GitHub for the latest release and compares it with this build.
// Throws when GitHub can't be reached, so the screen can say so.
export async function checkForUpdate(): Promise<UpdateResult> {
  const res = await fetch(`https://api.github.com/repos/${GITHUB_REPO}/releases/latest`, {
    headers: { Accept: 'application/vnd.github+json' },
  });
  if (res.status === 404) return { status: 'latest' }; // nothing published yet
  if (!res.ok) throw new Error(`GitHub responded ${res.status}`);
  const latest = (await res.json()) as GitHubRelease;
  if (!isNewer(latest.tag_name, APP_VERSION)) return { status: 'latest' };
  const apks = latest.assets.filter((a) => a.name.toLowerCase().endsWith('.apk'));
  const watch = apks.find((a) => a.name.toLowerCase().includes('-wear-'));
  const apk = apks.find((a) => a !== watch);
  return {
    status: 'available',
    release: {
      version: latest.tag_name.replace(/^v?/, 'v'),
      notes: plainNotes(latest.body ?? ''),
      url: Platform.OS === 'ios' ? IOS_INSTALL_PAGE : (apk?.browser_download_url ?? latest.html_url),
      ...(Platform.OS === 'android' && watch ? { watchUrl: watch.browser_download_url } : {}),
    },
  };
}

// Release notes are Markdown; show them as calm plain text.
function plainNotes(md: string) {
  return md
    .replace(/\r/g, '')
    .replace(/^#+\s*/gm, '')
    .replace(/^\s*[-*]\s+/gm, '· ')
    .replace(/\*\*|__|`/g, '')
    .replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
    .trim();
}
