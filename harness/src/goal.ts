// Goal mode: a session keeps working on a goal across turns until a judge
// says it is done, it needs its owner, or its turn budget runs out.
//
//   /goal [turns=N] TEXT   set a goal: TEXT goes to the session as its turn
//   /goal                  say how the goal stands
//   /goal resume           ask the judge again now (after a pause)
//   /goal stop             drop the goal; the session stays
//   /ship [NOTES]          a goal: take this session's work all the way out
//
// When every turn of the session is over, a small model (the judge) reads
// the goal and the session's last reply and answers one of:
//   DONE: why        the goal ends
//   CONTINUE: what   the "what" goes to the session as its next turn
//   BLOCKED: what    the goal pauses on a question for the owner
// A pause (BLOCKED, an interrupt, a judge that could not answer, a harness
// restart) keeps the goal: the owner's next turn, once it ends, asks the
// judge again, and so does /goal resume. Each verdict goes into the log as
// a note, so the log says why the session kept going.
import { errLine } from './reports.js';

export const JUDGE_MODEL = 'sonnet';
export const GOAL_TURNS_DEFAULT = 20;
export const GOAL_TURNS_MAX = 100;
const REPLY_MAX = 6000;     // of the session's last reply, its end
// a long brief is fine: the judge reads it beside at most REPLY_MAX of reply
export const GOAL_MAX = 16000;

export type GoalCommand =
  | { start: { goal: string; turns: number } }
  | { stop: true } | { status: true } | { resume: true } | { error: string };

// The owner's one approval for everything between finished work and its
// release. What it leaves out, a session must still ask about.
export const SHIP_GOAL = [
  'Ship the work done in this session. Follow this repository\'s own instructions for each step, and skip a step it has no use for:',
  '1. Commit what is left and open a pull request, or use the one already open.',
  '2. Review the whole diff once more and fix what you find.',
  '3. Wait for CI. Fix what fails and wait again.',
  '4. Merge.',
  '5. If this repository makes releases, cut one the documented way, and wait until its build has succeeded and it is published.',
  '6. If it documents how a release reaches its own machines, do that, and check that each one runs it.',
  'This message is my approval for all of those steps, for this work only: do not stop to ask between them.',
  'It does not cover a force-push, skipping a hook or a check, merging or releasing with a check failing, changing work that is not from this session, or writing to a production server or data store. Stop and ask for those, unless my notes below name them.',
  'At the end say what was merged, released and updated, with the evidence, and what is left, if anything.',
].join('\n');
const SHIP_TURNS = 30;   // CI and a release build are mostly waiting

export function goalCommand(text: string): GoalCommand | null {
  const ship = /^\/ship(?:\s+([\s\S]*))?$/.exec(text.trim());
  if (ship) {
    const notes = (ship[1] ?? '').trim();
    const goal = notes ? `${SHIP_GOAL}\n\nMy notes: ${notes}` : SHIP_GOAL;
    if (goal.length > GOAL_MAX) return { error: '/ship: the notes are too long' };
    return { start: { goal, turns: SHIP_TURNS } };
  }
  const m = /^\/goal(?:\s+([\s\S]*))?$/.exec(text.trim());
  if (!m) return null;
  let rest = (m[1] ?? '').trim();
  if (!rest) return { status: true };
  if (rest === 'stop') return { stop: true };
  if (rest === 'resume') return { resume: true };
  let turns = GOAL_TURNS_DEFAULT;
  const t = /^turns=(\S+)\s*/.exec(rest);
  if (t) {
    const n = Number(t[1]);
    if (!Number.isInteger(n) || n < 1 || n > GOAL_TURNS_MAX) return { error: `/goal: turns must be 1 to ${GOAL_TURNS_MAX}` };
    turns = n;
    rest = rest.slice(t[0].length).trim();
  }
  if (!rest) return { error: '/goal: say what the goal is, as in /goal turns=10 make the tests pass' };
  if (rest.length > GOAL_MAX) return { error: `/goal: not set, the goal is ${rest.length} characters and the most is ${GOAL_MAX}` };
  return { start: { goal: rest, turns } };
}

export const JUDGE_SYSTEM = [
  'You supervise a coding agent that works toward a goal its owner set. After each of its turns you decide what happens next.',
  'Answer with exactly one line, one of:',
  'DONE: <why, in one sentence>  when the goal is met, as far as the reply shows. Claims of finishing count only when the reply shows the work (tests run and passing, the change made, the release out).',
  'CONTINUE: <the next instruction>  when work remains that the agent can do on its own. Write the instruction to the agent: short, specific, naming what is left. If the agent stopped to ask permission or offer options for something the goal already covers, tell it to go ahead.',
  'BLOCKED: <the question for the owner>  only when the agent truly cannot go on without the owner: a decision the goal does not settle, a secret or login it lacks, or something that would be destructive or public that the goal did not ask for.',
  'Prefer CONTINUE over BLOCKED: the owner wants the work finished, not questions they already answered.',
].join('\n');

export function judgePrompt(goal: string, reply: string, turn: number, turns: number): string {
  const r = reply.trim();
  return [
    `Goal: ${goal}`,
    `Turn ${turn} of at most ${turns} has just ended.`,
    r ? `The agent's last reply (its end, if long):\n${r.length > REPLY_MAX ? `…${r.slice(-REPLY_MAX)}` : r}` : 'The agent said nothing in its last turn.',
  ].join('\n\n');
}

export type Verdict = { kind: 'done' | 'continue' | 'blocked'; text: string };

// the judge's answer: its last line that starts with a verdict word
export function parseJudge(raw: string): Verdict | null {
  const lines = raw.split('\n').map(l => l.trim().replace(/^[*_`#>\s-]+/, '')).filter(Boolean).reverse();
  for (const l of lines) {
    const m = /^(DONE|CONTINUE|BLOCKED)\**\s*[:\-–]\**\s*(.*)$/i.exec(l);
    if (m) return { kind: m[1].toLowerCase() as Verdict['kind'], text: m[2].trim() };
  }
  return null;
}

export function firstTurn(goal: string, turns: number): string {
  return `[reins goal] ${goal}\n\nWork on this until it is done. You have up to ${turns} turns. Don't stop to ask unless you truly cannot go on without me; when it is done, say so plainly and show the evidence.`;
}

export function nextTurn(goal: string, nudge: string, turn: number, turns: number): string {
  return `[reins goal, turn ${turn} of ${turns}] ${nudge || 'Carry on.'}\n\nThe goal: ${goal}`;
}

export interface GoalState { goal: string; turns: number; turn: number; paused?: string }

export interface GoalDeps {
  /** One question to the judge model, as the session's account; null when this session cannot ask. */
  ask(key: string, system: string, prompt: string): Promise<string> | null;
  /** A turn to the session; false when it cannot take one. */
  send(key: string, text: string): boolean;
  /** A note into the session's log. */
  note(key: string, text: string): void;
  /** The goal as it stands, kept so a resumed session keeps it; null drops it. */
  keep?(key: string, g: GoalState | null): void;
  /** The goal cannot go on without the owner: tell them why. */
  raise?(key: string, why: string): void;
}

interface Goal extends GoalState {
  phase: 'working' | 'judging' | 'paused'; reply: string; epoch: number;
  owner: boolean;   // the owner sent a turn since the goal paused
}

export class Goals {
  private byKey = new Map<string, Goal>();
  constructor(private d: GoalDeps) {}

  has(key: string): boolean { return this.byKey.has(key); }
  state(key: string): GoalState | null {
    const g = this.byKey.get(key);
    return g ? { goal: g.goal, turns: g.turns, turn: g.turn, ...(g.phase === 'paused' ? { paused: g.paused ?? 'paused' } : {}) } : null;
  }

  command(key: string, cmd: GoalCommand): void {
    if ('error' in cmd) return this.d.note(key, cmd.error);
    const g = this.byKey.get(key);
    if ('status' in cmd) {
      if (!g) return this.d.note(key, 'no goal set: /goal [turns=N] TEXT sets one');
      return this.d.note(key, `goal, turn ${g.turn} of ${g.turns}, ${g.phase === 'paused' ? `paused (${g.paused}): /goal resume carries on` : g.phase}: ${g.goal}`);
    }
    if ('stop' in cmd) {
      if (!g) return this.d.note(key, 'no goal is set');
      return this.end(g, key, 'goal dropped');
    }
    if ('resume' in cmd) {
      if (!g) return this.d.note(key, 'no goal is set');
      if (g.phase !== 'paused') return this.d.note(key, `the goal is ${g.phase}, not paused`);
      return this.judge(key, g);
    }
    if (g) return this.d.note(key, 'a goal is already set: /goal stop drops it');
    const ng: Goal = { goal: cmd.start.goal, turns: cmd.start.turns, turn: 1, phase: 'working', reply: '', epoch: 0, owner: false };
    if (!this.d.send(key, firstTurn(ng.goal, ng.turns))) return this.d.note(key, 'goal not set: the session cannot take a turn now');
    this.byKey.set(key, ng);
    this.d.keep?.(key, this.state(key));
    this.d.note(key, `goal set, up to ${ng.turns} turns: ${ng.goal}`);
  }

  /** A goal kept from before a restart: back, paused. */
  restore(key: string, s: GoalState): void {
    if (this.byKey.has(key) || !s?.goal) return;
    this.byKey.set(key, { goal: s.goal, turns: s.turns, turn: s.turn, phase: 'paused', paused: 'the harness restarted', reply: '', epoch: 0, owner: false });
    this.d.keep?.(key, this.state(key));
    this.d.note(key, `goal kept across the restart, paused at turn ${s.turn} of ${s.turns}: /goal resume carries on`);
  }

  /** An output block of the session's. */
  output(key: string, content: string): void {
    const g = this.byKey.get(key);
    if (!g) return;
    let o: any;
    try { o = JSON.parse(content); } catch { return; }
    if (typeof o?.text === 'string' && o.text) g.reply = `${g.reply}${o.text}\n`.slice(-REPLY_MAX * 2);
  }

  /** The owner stopped the turn: the goal waits for them. */
  interrupted(key: string): void {
    const g = this.byKey.get(key);
    if (!g || g.phase === 'paused') return;
    this.pause(key, g, 'interrupted');
  }

  /** The owner sent the session a turn. */
  sent(key: string): void {
    const g = this.byKey.get(key);
    if (g?.phase === 'paused') g.owner = true;
  }

  /** Every turn of the session is over. */
  turnEnded(key: string): void {
    const g = this.byKey.get(key);
    if (!g || g.phase === 'judging') return;
    // paused, only a turn the owner sent since carries it on: the end of
    // the turn an interrupt stopped does not
    if (g.phase === 'paused' && !g.owner) return;
    this.judge(key, g);
  }

  /** The session ended. */
  ended(key: string): void { this.byKey.delete(key); }

  stopAll(): void { this.byKey.clear(); }

  private judge(key: string, g: Goal): void {
    g.phase = 'judging';
    const epoch = ++g.epoch;
    const reply = g.reply;
    g.reply = '';
    const live = () => this.byKey.get(key) === g && g.epoch === epoch;
    const ask = async (): Promise<Verdict> => {
      for (let tries = 0; tries < 2; tries++) {
        const asking = this.d.ask(key, JUDGE_SYSTEM, judgePrompt(g.goal, reply, g.turn, g.turns));
        if (!asking) throw new Error('this session cannot reach the judge model');
        const v = parseJudge(await asking);
        if (v) return v;
      }
      throw new Error('no verdict in its answer');
    };
    void ask().then(v => {
      if (!live()) return;
      if (v.kind === 'done') return this.end(g, key, `goal done after ${g.turn} turn${g.turn === 1 ? '' : 's'}${v.text ? `: ${v.text}` : ''}`);
      if (v.kind === 'blocked') {
        this.pause(key, g, `needs you: ${v.text || 'the judge would not say why'}`);
        return this.d.raise?.(key, v.text || 'the goal is paused');
      }
      if (g.turn >= g.turns) {
        this.end(g, key, `goal stopped: its ${g.turns}-turn budget is used up (the judge would go on: ${v.text})`);
        return this.d.raise?.(key, `goal stopped after ${g.turns} turns, not done`);
      }
      g.turn++;
      g.phase = 'working';
      this.d.keep?.(key, this.state(key));
      this.d.note(key, `goal, turn ${g.turn} of ${g.turns}: ${v.text || 'carry on'}`);
      if (!this.d.send(key, nextTurn(g.goal, v.text, g.turn, g.turns))) this.pause(key, g, 'the session could not take the next turn');
    }, e => {
      if (!live()) return;
      this.pause(key, g, `the judge did not answer (${errLine(e)})`);
      this.d.raise?.(key, 'goal paused: the judge did not answer');
    });
  }

  private pause(key: string, g: Goal, why: string): void {
    g.phase = 'paused';
    g.owner = false;
    g.paused = why;
    g.epoch++;
    this.d.keep?.(key, this.state(key));
    this.d.note(key, `goal paused, ${why}. Reply and it carries on when that turn ends, or /goal resume, or /goal stop`);
  }

  private end(g: Goal, key: string, why: string): void {
    if (this.byKey.get(key) === g) this.byKey.delete(key);
    g.epoch++;
    this.d.keep?.(key, null);
    this.d.note(key, why);
  }
}
