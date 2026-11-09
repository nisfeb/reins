// Rollover: a long session carries on in a fresh one. A transcript that
// has grown for weeks makes every resume slow and heavy (one reached
// 1.2 GB), and most of it no longer matters. The old session is asked for
// a handoff summary, then ends; the new one, in the same directory,
// starts with that summary before its first message. Nothing is copied
// but the summary: the old transcript stays on disk under its id.
import type { DriverSession } from './driver.js';

export const ROLLOVER_MS = 10 * 60_000;   // how long the summary may take
export const ROLLED_NOTE = 'carrying on from an earlier session: its handoff summary comes with your first message';

export const SUMMARY_PROMPT = [
  '[reins] This session is about to be closed, and the work carries on in a fresh session in this same directory. That session starts with nothing but what you write now.',
  'Write the handoff summary it needs, between <handoff> and </handoff> tags:',
  '- the goal, and what the user has asked for and decided, with their standing instructions and preferences;',
  '- the state of the work: what is done, what is in progress and exactly where it stands, and what comes next;',
  '- the branches, worktrees, files, commands, URLs and ids that matter, written out in full;',
  '- anything still running in the background, promised to the user, or waiting on them;',
  '- what was tried and did not work, and what is known but not yet verified.',
  'Be complete and exact rather than short. Do not start new work, and do not use tools except to look up a fact the summary needs.',
].join('\n');

// the last <handoff> block of [text]; with no tags, all of it
export function summaryIn(text: string): string {
  const all = [...text.matchAll(/<handoff>([\s\S]*?)<\/handoff>/g)];
  return (all.length ? all[all.length - 1][1] : text).trim();
}

export function carriedPreamble(summary: string): string {
  return '[reins] This session carries on from an earlier one in this directory, which was closed to start fresh. ' +
    'What follows is the handoff summary it wrote; the user\'s message comes after it.\n\n' +
    `<handoff>\n${summary}\n</handoff>`;
}

// Ask [s] for its handoff summary: the text it says from now until its
// turns are over. Rejects when it ends first, says nothing, or takes
// longer than [limitMs].
export function askSummary(s: DriverSession, limitMs: number = ROLLOVER_MS): Promise<string> {
  return new Promise((resolve, reject) => {
    let text = '';
    const done = (f: () => void) => {
      clearTimeout(timer);
      s.events.off('output', onOutput); s.events.off('turn', onTurn); s.events.off('status', onStatus);
      f();
    };
    const onOutput = ({ content }: { content: string }) => {
      try { const c = JSON.parse(content); if (typeof c?.text === 'string') text += `${c.text}\n`; } catch { /* not ours */ }
    };
    const onTurn = ({ working }: { working: boolean }) => {
      if (working) return;
      const summary = summaryIn(text);
      done(() => summary ? resolve(summary) : reject(new Error('the session wrote no summary')));
    };
    const onStatus = ({ status }: { status: string }) => {
      if (status === 'done' || status === 'failed' || status === 'killed') done(() => reject(new Error('the session ended before its summary')));
    };
    const timer = setTimeout(() => done(() => reject(new Error('the summary took too long; the session was left as it was'))), limitMs);
    timer.unref();
    s.events.on('output', onOutput); s.events.on('turn', onTurn); s.events.on('status', onStatus);
    s.send(SUMMARY_PROMPT);
  });
}
