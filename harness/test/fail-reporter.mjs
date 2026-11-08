// A node:test reporter that writes one JSON line per failed test (its
// file, its name with the names of the suites around it, and why), for
// run.mjs to name every failure in its summary. Suites that fail only
// because a test in them failed are left out: the test is named instead.
export default async function* failures(source) {
  const stack = new Map();   // file -> names by nesting
  for await (const ev of source) {
    if (ev.type !== 'test:start' && ev.type !== 'test:fail') continue;
    const d = ev.data ?? {};
    const file = d.file ?? '';
    const names = stack.get(file) ?? [];
    names.length = d.nesting ?? 0;
    names.push(d.name);
    stack.set(file, names);
    if (ev.type !== 'test:fail' || d.details?.type === 'suite') continue;
    const err = d.details?.error;
    const why = String(err?.cause?.message ?? err?.message ?? err ?? '').split('\n')[0].slice(0, 200);
    yield JSON.stringify({ file, name: names.join(' > '), why, timedOut: err?.failureType === 'testTimeoutFailure' }) + '\n';
  }
}
