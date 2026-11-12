import { test } from 'node:test';
import assert from 'node:assert/strict';
import { Labeler, cleanLabel, labelPrompt, labelWorthy, sdkLabelAsk, LABEL_MODEL } from '../src/labels.js';

const tick = () => new Promise(r => setTimeout(r, 0));

test('an answer is cleaned into a label, or refused', () => {
  assert.equal(cleanLabel('It carries on, so the label stays.\n\n"Task Parking."'), 'task parking');
  assert.equal(cleanLabel('Label: session labels'), 'session labels');
  assert.equal(cleanLabel('-'), null);
  assert.equal(cleanLabel(''), null);
  assert.equal(cleanLabel('I think this session is about many different things at once'), null);
});

test('what the harness sends, and slash commands, are not the user\'s purpose', () => {
  assert.equal(labelWorthy('add a park button'), true);
  assert.equal(labelWorthy('/stop-task abc'), false);
  assert.equal(labelWorthy('[reins] This session is about to be closed'), false);
  assert.equal(labelWorthy('Status check on reins task 0v1: ...'), false);
  assert.equal(labelWorthy('   '), false);
});

test('the prompt carries the current label, the reply and the last messages', () => {
  const p = labelPrompt(['first', 'second'], 'task parking', 'done, tests pass');
  assert.match(p, /Current label: task parking/);
  assert.match(p, /done, tests pass/);
  assert.match(p, /1\. first\n/);
  assert.match(p, /Newest user message: second$/);
  assert.match(labelPrompt(['x'], '', ''), /\(none yet\)/);
});

test('a label is emitted when it changes, and only then', async () => {
  const answers = ['task parking', 'task parking', '-', 'Release v0.2.66'];
  const prompts: string[] = [];
  const out: string[] = [];
  const l = new Labeler(async p => { prompts.push(p); return answers.shift() ?? '-'; }, x => out.push(x));
  l.heard('I need to park tasks'); await tick();
  l.said('Parked column added.');
  l.heard('also the backlog'); await tick();
  l.heard('/model opus'); await tick();           // not asked about
  l.heard('hmm'); await tick();                   // a dash keeps the label
  l.heard('release'); await tick();
  assert.deepEqual(out, ['task parking', 'release v0.2.66']);
  assert.equal(prompts.length, 4);
  assert.match(prompts[1], /Current label: task parking/);
  assert.match(prompts[1], /Parked column added/);
});

test('one question at a time; a message meanwhile asks again; a failure is quiet', async () => {
  let release: (s: string) => void = () => {};
  let calls = 0;
  const out: string[] = [];
  const l = new Labeler(() => { calls++; return new Promise<string>(r => { release = r; }); }, x => out.push(x));
  l.heard('one'); l.heard('two'); await tick();
  assert.equal(calls, 1);
  release('first label'); await tick();
  assert.equal(calls, 2);
  release('second label'); await tick();
  assert.deepEqual(out, ['first label', 'second label']);
  const bad = new Labeler(async () => { throw new Error('no'); }, x => out.push(x));
  bad.heard('x'); await tick();
  l.stop(); l.heard('three'); await tick();
  assert.equal(calls, 2);
});

test('the SDK ask runs one small-model turn with no tools and keeps no transcript', async () => {
  let seen: any = null;
  const fake = (a: any) => { seen = a; return (async function* () {
    yield { type: 'assistant' }; yield { type: 'result', subtype: 'success', result: 'session labels' };
  })(); };
  const ask = sdkLabelAsk(fake, async () => ({ CLAUDE_CONFIG_DIR: '/acct' }));
  assert.equal(await ask('the prompt'), 'session labels');
  assert.equal(seen.prompt, 'the prompt');
  assert.equal(seen.options.model, LABEL_MODEL);
  assert.deepEqual(seen.options.tools, []);
  assert.deepEqual(seen.options.settingSources, []);
  assert.equal(seen.options.persistSession, false);
  assert.deepEqual(seen.options.mcpServers, {});
  assert.equal(seen.options.strictMcpConfig, true);
  assert.equal(seen.options.maxTurns, 1);
  assert.equal(seen.options.env.CLAUDE_CONFIG_DIR, '/acct');
});
