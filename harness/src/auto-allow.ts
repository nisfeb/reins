// Auto-allow: a permission request no one answers within the machine's
// autoAllowSeconds (harness.json, set from the app's harness settings) is
// allowed by the harness itself, so a session never sits stuck on a card
// nobody is looking at. Allowed once, never always. A question
// (AskUserQuestion) is answered with AUTO_NO_ANSWER for each question, so
// the model goes on with its own judgment. An answer from the ship, the
// turn ending or the session ending first cancels the timer.
import { ANSWERS_ANSWER, ANSWERS_OFFER, CONFIRM_OFFER, splitAlways, splitAnswers } from './driver.js';

export const AUTO_NO_ANSWER = 'No answer came in time. Go on with your best judgment.';

/** The answer reqId that allows [reqId]: itself, or for a question, itself with an answer to each question. */
export function autoAnswer(reqId: string, tool: string, input: string): string {
  if (tool !== 'AskUserQuestion' || !reqId.split('+').includes(ANSWERS_OFFER.slice(1))) return reqId;
  let qs: unknown;
  try { qs = JSON.parse(input)?.questions; } catch { /* none */ }
  const asked = Array.isArray(qs) ? qs.map((q: any) => q?.question).filter((q: unknown): q is string => typeof q === 'string') : [];
  if (!asked.length) return reqId;
  const answers = Object.fromEntries(asked.map(q => [q, AUTO_NO_ANSWER]));
  return reqId + ANSWERS_ANSWER + Buffer.from(JSON.stringify(answers), 'utf8').toString('base64url');
}

/** How long [seconds] is, said briefly: "45 s", "2 min", "1 min 30 s". */
export function waitLabel(seconds: number): string {
  const m = Math.floor(seconds / 60), s = seconds % 60;
  return m === 0 ? `${s} s` : s === 0 ? `${m} min` : `${m} min ${s} s`;
}

export class AutoAllow {
  // per session key, its open requests' timers by reqId
  private timers = new Map<string, Map<string, NodeJS.Timeout>>();

  constructor(
    private seconds: () => number | null,
    private allow: (key: string, answer: string, tool: string, waited: number) => void,
    // a second, in ms (tests shorten it)
    private unitMs = 1000,
  ) {}

  /** A request was put to the ship: allowed after the wait, unless answered first. */
  asked(key: string, reqId: string, tool: string, input: string): void {
    const s = this.seconds();
    if (!s) return;
    // a confirm the user's own grant asks for is theirs alone to answer
    if (reqId.split('+').includes(CONFIRM_OFFER.slice(1))) return;
    const mine = this.timers.get(key) ?? new Map<string, NodeJS.Timeout>();
    this.timers.set(key, mine);
    clearTimeout(mine.get(reqId));
    const t = setTimeout(() => {
      mine.delete(reqId);
      if (!mine.size) this.timers.delete(key);
      this.allow(key, autoAnswer(reqId, tool, input), tool, s);
    }, s * this.unitMs);
    t.unref();
    mine.set(reqId, t);
  }

  /** The ship answered [answer] (a reqId, maybe with :always or answers on it). */
  answered(key: string, answer: string): void {
    const { reqId } = splitAlways(splitAnswers(answer).reqId);
    const mine = this.timers.get(key);
    const t = mine?.get(reqId);
    if (!mine || !t) return;
    clearTimeout(t);
    mine.delete(reqId);
    if (!mine.size) this.timers.delete(key);
  }

  /** The session's turn or the session itself ended: its requests went with it. */
  dropped(key: string): void {
    for (const t of this.timers.get(key)?.values() ?? []) clearTimeout(t);
    this.timers.delete(key);
  }

  /** Auto-allow was turned off: nothing open is allowed any more. */
  clear(): void {
    for (const key of [...this.timers.keys()]) this.dropped(key);
  }

  /** Requests waiting on a timer, for tests. */
  open(key: string): number { return this.timers.get(key)?.size ?? 0; }
}
