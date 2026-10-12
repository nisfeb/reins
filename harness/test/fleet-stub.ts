import { mkdtempSync, writeFileSync, readFileSync, existsSync, mkdirSync, chmodSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

export function stub(opts: { busy?: boolean; noCompiled?: boolean; resetFails?: boolean; claimDelay?: number; noSnaps?: boolean } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'reins-fleet-'));
  const home = join(dir, 'home'); mkdirSync(join(home, 'claims'), { recursive: true });
  if (!opts.noSnaps) {   // the set has been built on this machine
    mkdirSync(join(home, 'snaps', 'reins'), { recursive: true });
    writeFileSync(join(home, 'snaps', 'reins', opts.noCompiled ? 'golden.tar.zst' : 'compiled.tar.zst'), '');
  }
  writeFileSync(join(dir, 'sets.conf'), '# set kernel port ships\nreins  stock  8131  fus dux\n');
  if (opts.busy) writeFileSync(join(home, 'claims', 'reins'), 'orrery-3\n');   // held by someone else
  const log = join(dir, 'log');
  const bin = join(dir, 'fleet');
  writeFileSync(bin, `#!/bin/bash
echo "$*" >> ${log}
[[ $1 == --as ]] && shift 2
case $1 in
  claim) ${opts.claimDelay ? `sleep ${opts.claimDelay}; ` : ''}echo "$3" > ${home}/claims/$2 ;;   # like the real CLI: no holder check
  release) rm -f ${home}/claims/$2 ;;
  reset) ${opts.resetFails ? 'echo "reset broke" >&2; exit 1' : opts.noCompiled ? '[[ -n $3 ]] && { echo "no snapshot" >&2; exit 1; } || true' : 'true'} ;;
esac
`);
  chmodSync(bin, 0o755);
  return { bin, home, log: () => existsSync(log) ? readFileSync(log, 'utf8').trim().split('\n') : [] };
}
