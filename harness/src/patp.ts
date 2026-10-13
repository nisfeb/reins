// Canonical @p: a ship name exactly as Hoon prints it (scot %p), the same
// syllables, words and dashes. The text is parsed to its number and printed
// again; only a name that comes back unchanged is canonical. Lists from
// hoon.hoon's +po.
const PRE = 'dozmarbinwansamlitsighidfidlissogdirwacsabwissibrigsoldopmodfoglidhopdardorlorhodfolrintogsilmir'
  + 'holpaslacrovlivdalsatlibtabhanticpidtorbolfosdotlosdilforpilramtirwintadbicdifrocwidbisdasmidlop'
  + 'rilnardapmolsanlocnovsitnidtipsicropwitnatpanminritpodmottamtolsavposnapnopsomfinfonbanmorworsip'
  + 'ronnorbotwicsocwatdolmagpicdavbidbaltimtasmalligsivtagpadsaldivdactansidfabtarmonranniswolmispal'
  + 'lasdismaprabtobrollatlonnodnavfignomnibpagsopralbilhaddocridmocpacravripfaltodtiltinhapmicfanpat'
  + 'taclabmogsimsonpinlomrictapfirhasbosbatpochactidhavsaplindibhosdabbitbarracparloddosbortochilmac'
  + 'tomdigfilfasmithobharmighinradmashalraglagfadtopmophabnilnosmilfopfamdatnoldinhatnacrisfotribhoc'
  + 'nimlarfitwalrapsarnalmoslandondanladdovrivbacpollaptalpitnambonrostonfodponsovnocsorlavmatmipfip';
const SUF = 'zodnecbudwessevpersutletfulpensytdurwepserwylsunrypsyxdyrnuphebpeglupdepdysputlughecryttyvsydnex'
  + 'lunmeplutseppesdelsulpedtemledtulmetwenbynhexfebpyldulhetmevruttylwydtepbesdexsefwycburderneppur'
  + 'rysrebdennutsubpetrulsynregtydsupsemwynrecmegnetsecmulnymtevwebsummutnyxrextebfushepbenmuswyxsym'
  + 'selrucdecwexsyrwetdylmynmesdetbetbeltuxtugmyrpelsyptermebsetdutdegtexsurfeltudnuxruxrenwytnubmed'
  + 'lytdusnebrumtynseglyxpunresredfunrevrefmectedrusbexlebduxrynnumpyxrygryxfeptyrtustyclegnemfermer'
  + 'tenlusnussyltecmexpubrymtucfyllepdebbermughuttunbylsudpemdevlurdefbusbeprunmelpexdytbyttyplevmyl'
  + 'wedducfurfexnulluclennerlexrupnedlecrydlydfenwelnydhusrelrudneshesfetdesretdunlernyrsebhulrylludrem'
  + 'lysfynwerrycsugnysnyllyndyndemluxfedsedbecmunlyrtesmudnytbyrsenwegfyrmurtelreptegpecnelnevfes';

const index = (list: string, syl: string): number => {
  for (let i = 0; i < 256; i++) if (list.startsWith(syl, i * 3)) return i;
  return -1;
};
const syl = (list: string, i: number) => list.slice(i * 3, i * 3 + 3);

// a ship is at most 128 bits: eight 16-bit words
function parse(p: string): bigint | null {
  if (!/^~[a-z-]{3,}$/.test(p)) return null;
  const letters = p.slice(1).replaceAll('-', '');
  if (letters.length === 3) {
    const s = index(SUF, letters);
    return s < 0 ? null : BigInt(s);
  }
  if (letters.length % 6 !== 0 || letters.length > 48) return null;
  let n = 0n;
  for (let i = 0; i < letters.length; i += 6) {
    const hi = index(PRE, letters.slice(i, i + 3)), lo = index(SUF, letters.slice(i + 3, i + 6));
    if (hi < 0 || lo < 0) return null;
    n = (n << 16n) | BigInt(hi * 256 + lo);
  }
  return n;
}

// as Hoon's +rend for %p prints it
function render(n: bigint): string {
  if (n < 256n) return '~' + syl(SUF, Number(n));
  let rep = '';
  for (let imp = 0; n > 0n; imp++, n >>= 16n) {
    const log = Number(n & 0xffffn);
    rep = syl(PRE, log >> 8) + syl(SUF, log & 0xff) + (imp % 4 === 0 ? (imp === 0 ? '' : '--') : '-') + rep;
  }
  return '~' + rep;
}

export function isCanonicalPatp(p: unknown): boolean {
  if (typeof p !== 'string') return false;
  const n = parse(p);
  return n !== null && render(n) === p;
}
