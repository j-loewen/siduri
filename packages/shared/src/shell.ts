/**
 * The contract between the web app and the Siduri apps for Windows and Android (clients/), which
 * show the web app from the server. App and server are updated separately, so this may only grow:
 * add message types and optional fields, never change or remove them. Apps ignore types they
 * don't know.
 */

/** Set by the apps as `window.siduriApp`, before the page loads. */
export interface SiduriApp {
  platform: 'windows' | 'android';
  version: string;
}

/** Opening this address takes the user to the app's connect page. The apps intercept it. */
export const CHANGE_SERVER_URL = 'siduri://change-server';

export interface ShellAlarm {
  /** Unique within the batch, and the same each time the list is sent. */
  key: string;
  /** Device time (ms). */
  at: number;
  title: string;
  body: string;
}

/** Web app → Android app, sent as JSON through `window.siduriNative`. */
export type ShellMessage =
  /** Keeps the screen on. */
  | { type: 'keepAwake'; on: boolean }
  /**
   * All alarms of a batch that still stand, replacing the ones sent before. Those in the past are
   * not rung again; a notification whose key is no longer in the list is taken away.
   */
  | { type: 'alarms'; batchId: string; alarms: ShellAlarm[] }
  /** Asks for the permissions alarms need. */
  | { type: 'enableAlarms' }
  /** Removes the alarms of all batches. */
  | { type: 'clearAlarms' }
  /** Fetches a file from the server with the user's session and lets them save it. */
  | { type: 'download'; path: string; name: string }
  /** Colour of the system bars. */
  | { type: 'theme'; dark: boolean; color: string };

/** Android app → web app. Sent in reply to `alarms` and `enableAlarms`, and when it changes. */
export interface ShellReply {
  type: 'alarmStatus';
  /** The app may show notifications and ring on time. */
  ok: boolean;
}
