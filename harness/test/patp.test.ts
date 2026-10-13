import test from 'node:test';
import assert from 'node:assert/strict';
import { isCanonicalPatp } from '../src/patp.js';

test('canonical @p: galaxies, stars, planets, moons and comets', () => {
  for (const p of ['~zod', '~nec', '~fes', '~marzod', '~sampel-palnet', '~ricsul-bilwyt',
    '~mister-botter-dozzod-nisfeb', '~doznec-dozzod',
    '~dasres-ragnep-lislyt-ribpyl--mosnyx-bisdem-nidful-marzod']) {
    assert.equal(isCanonicalPatp(p), true, p);
  }
});

test('not canonical: bad syllables, padding, dashes, case, shapes', () => {
  for (const p of ['zod', '~', '~zo', '~doznec', '~dozzod', '~zodzod', '~sampel--palnet', '~sampelpalnet',
    '~sampel-palnet-', '~-sampel-palnet', '~Sampel-palnet', '~sampel-palxet', '~dozzod-sampel',
    '~dasres-ragnep-lislyt-ribpyl-mosnyx-bisdem-nidful-marzod', '~zod ', ' ~zod', '~zod\n',
    '~a-b', '~' + 'sampel-palnet-'.repeat(8) + 'zod', 5 as any, null as any]) {
    assert.equal(isCanonicalPatp(p), false, String(p));
  }
});
