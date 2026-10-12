// Line-based unified diff for showing an edit in the client. No file
// context is known, so hunk line numbers count from the snippet's start.
type Op = { t: ' ' | '-' | '+'; s: string };

const CONTEXT = 3;
const MAX_CELLS = 4_000_000;   // LCS table bound; past it, minus-then-plus

function lines(text: string): string[] {
  if (text === '') return [];
  const ls = text.split('\n');
  if (ls.at(-1) === '') ls.pop();
  return ls;
}

function ops(a: string[], b: string[]): Op[] {
  let pre = 0;
  while (pre < a.length && pre < b.length && a[pre] === b[pre]) pre++;
  let suf = 0;
  while (suf < a.length - pre && suf < b.length - pre && a[a.length - 1 - suf] === b[b.length - 1 - suf]) suf++;
  const x = a.slice(pre, a.length - suf), y = b.slice(pre, b.length - suf);
  const mid: Op[] = [];
  if (x.length * y.length > MAX_CELLS) {
    for (const s of x) mid.push({ t: '-', s });
    for (const s of y) mid.push({ t: '+', s });
  } else {
    // lcs[i][j]: LCS length of x[i..] and y[j..]
    const w = y.length + 1;
    const lcs = new Uint32Array((x.length + 1) * w);
    for (let i = x.length - 1; i >= 0; i--)
      for (let j = y.length - 1; j >= 0; j--)
        lcs[i * w + j] = x[i] === y[j] ? lcs[(i + 1) * w + j + 1] + 1
          : Math.max(lcs[(i + 1) * w + j], lcs[i * w + j + 1]);
    let i = 0, j = 0;
    while (i < x.length || j < y.length) {
      if (i < x.length && j < y.length && x[i] === y[j]) { mid.push({ t: ' ', s: x[i] }); i++; j++; }
      else if (i < x.length && (j === y.length || lcs[(i + 1) * w + j] >= lcs[i * w + j + 1])) mid.push({ t: '-', s: x[i++] });
      else mid.push({ t: '+', s: y[j++] });
    }
  }
  return [...a.slice(0, pre).map(s => ({ t: ' ' as const, s })), ...mid,
    ...a.slice(a.length - suf).map(s => ({ t: ' ' as const, s }))];
}

export function unifiedDiff(oldText: string, newText: string, maxLines = 200): { diff: string; truncated: boolean } {
  const all = ops(lines(oldText), lines(newText));
  const changed = all.flatMap((o, i) => (o.t === ' ' ? [] : [i]));
  const out: string[] = [];
  let k = 0;
  while (k < changed.length) {
    const start = Math.max(0, changed[k] - CONTEXT);
    let end = changed[k];
    while (k + 1 < changed.length && changed[k + 1] - end <= 2 * CONTEXT) end = changed[++k];
    k++;
    const stop = Math.min(all.length, end + CONTEXT + 1);
    const before = all.slice(0, start);
    const oldStart = before.filter(o => o.t !== '+').length;
    const newStart = before.filter(o => o.t !== '-').length;
    const body = all.slice(start, stop);
    const oldCount = body.filter(o => o.t !== '+').length;
    const newCount = body.filter(o => o.t !== '-').length;
    out.push(`@@ -${oldCount ? oldStart + 1 : oldStart},${oldCount} +${newCount ? newStart + 1 : newStart},${newCount} @@`);
    for (const o of body) out.push(o.t + o.s);
  }
  return { diff: out.slice(0, maxLines).join('\n'), truncated: out.length > maxLines };
}
