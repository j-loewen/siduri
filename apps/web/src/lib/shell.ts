import { useSyncExternalStore } from 'react';
import { CHANGE_SERVER_URL, type ShellMessage, type ShellReply, type SiduriApp } from '@brew/shared';

/**
 * The Siduri apps for Windows and Android (clients/): they show this web app and add what a
 * browser can't do. Everything app-specific goes through this file; in a browser, all of it is off.
 */

declare global {
  interface Window {
    siduriApp?: SiduriApp;
    /** Android: the message channel to the app. */
    siduriNative?: { postMessage(message: string): void; onmessage: ((event: { data: string }) => void) | null };
  }
}

export const shell: SiduriApp | null = window.siduriApp ?? null;

const native = window.siduriNative ?? null;

/** The app does alarms, downloads and the wake lock itself (Android). */
export const hasNative = native !== null;

export function postToApp(message: ShellMessage) {
  native?.postMessage(JSON.stringify(message));
}

/** Leaves the server and shows the app's connect page. */
export function changeServer() {
  window.location.href = CHANGE_SERVER_URL;
}

let alarmsOk = false;
const listeners = new Set<() => void>();

if (native) {
  native.onmessage = (event) => {
    try {
      const reply = JSON.parse(event.data) as Partial<ShellReply>;
      if (reply.type !== 'alarmStatus') return;
      alarmsOk = reply.ok === true;
      listeners.forEach((l) => l());
    } catch {
      // Ignore malformed messages.
    }
  };
}

/** The app rings for this page, also while the phone is locked. False in browsers and without permission. */
export function useNativeAlarms(): boolean {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l);
      return () => listeners.delete(l);
    },
    () => alarmsOk,
  );
}
