/* ---------- Language. The game is written in English; another language comes from a dictionary (the JSON block above).
   TR`text ${x}` and TR('text') look text up by its English words, one run at a time between HTML tags: the key is the run
   trimmed, with each ${...} as {0}, {1}... in order. A translation can use {n} as is (an item name there takes its default form),
   {n|one|few|many} for the word that goes with the number {n}, {n~m} for the item name {n} counted by the number {m}
   ("1 клубнику, 2 клубники, 5 клубник"; ~mn counts in the nominative: "1 клубника"), and {n:case} for the name in a case
   (nom, acc, few, many, pl, apl). PW(n, 'day', 'days') picks a word by a count. Text without a translation stays as written. ---------- */
const LANG_KEY = 'momo-berry-garden-v1-lang', LANGS = ['en', 'ru'];
const LANG = (() => {
  let l = ''; try { l = localStorage.getItem(LANG_KEY) || ''; } catch (e) {}
  if (LANGS.includes(l)) return l;
  const n = (navigator.languages && navigator.languages.length ? navigator.languages : [navigator.language || '']).map(x => String(x).toLowerCase());
  return n.some(x => /^(ru|be|kk|ky)\b/.test(x)) ? 'ru' : 'en';
})();
const DICT = (() => { if (LANG === 'en') return null; try { return JSON.parse(document.getElementById('lang-' + LANG).textContent); } catch (e) { return null; } })();
// item names: the English names (singular, plural) and the dictionary's own name all find the forms
const NOUN = new Map();
if (DICT && DICT['@nouns']) for (const f of Object.values(DICT['@nouns'])) { f.en.forEach((s, i) => NOUN.set(s, [f, i ? 'pl' : 'nom'])); NOUN.set(f.nom.toLowerCase(), [f, 'nom']); }
const I18N_WORD = /[A-Za-z]{2,}/;
// which of three plural forms goes with a number, given as a number or as shown ("1,234", "12K", "1.5")
function plForm(v) {
  const m = /^[+-]?(\d+)(\.\d+)?([KMB])?/i.exec(String(v).replace(/[\s,  ]/g, '')); if (!m) return 2;
  if (m[3]) return 2; if (m[2]) return 1;
  const n = +m[1] % 100, d = n % 10; return d === 1 && n !== 11 ? 0 : d >= 2 && d <= 4 && (n < 12 || n > 14) ? 1 : 2;
}
function nounForm(w, how) {
  const s = String(w); if (s.length > 40 || !NOUN.size) return s;
  const e = NOUN.get(s.toLowerCase()); if (!e) return s;
  const r = e[0][how || e[1]] || e[0].nom;
  return s[0] !== s[0].toLowerCase() ? r[0].toUpperCase() + r.slice(1) : r;
}
const PW = (n, one, many) => { const t = DICT && DICT[one + '|' + many]; return t ? t.split('|')[plForm(n)] : n === 1 ? one : many; };
// one run of text (its whitespace kept): the translation with the run's placeholders mapped back to the template's, or the run itself
function i18nRun(s, keys) {
  const m = /^(\s*)([\s\S]*?)(\s*)$/.exec(s), core = m[2];
  if (!I18N_WORD.test(core.replace(/\{\d+\}/g, ''))) return s;
  const map = [], local = core.replace(/\{(\d+)\}/g, (_, n) => { let i = map.indexOf(n); if (i < 0) { i = map.length; map.push(n); } return '{' + i + '}'; });
  if (keys) keys.add(local);
  const tr = DICT && DICT[local]; if (tr == null) return s;
  return m[1] + tr.replace(/\{(\d+)([|~:][^}]*)?\}/g, (_, i, f) => '{' + map[+i] + (f ? f.replace(/^~(\d+)/, (_2, j) => '~' + map[+j]) : ':') + '}') + m[3];
}
// a whole text: the runs between tags, and the words in aria-label/title/alt/placeholder; null when nothing changes
function i18nCompile(key, keys) {
  let out = '', changed = false;
  for (const tok of key.split(/(<[^>]*>)/)) {
    if (!tok) continue;
    const t = tok[0] === '<' ? tok.replace(/((?:aria-label|title|alt|placeholder)=")([^"]*)(")/g, (_, a, v, b) => a + i18nRun(v, keys) + b) : i18nRun(tok, keys);
    if (t !== tok) changed = true; out += t;
  }
  return changed ? out : null;
}
function i18nFill(p, v) {
  return p.replace(/\{(\d+)(?:([|~:])([^}]*))?\}/g, (_, i, op, f) => {
    const x = v[+i]; if (!op) return x;
    if (op === '|') return f.split('|')[plForm(x)] ?? '';
    if (op === ':') return nounForm(x, f);
    const k = plForm(v[parseInt(f, 10)]); return nounForm(x, k === 0 ? (f.endsWith('n') ? 'nom' : 'acc') : k === 1 ? 'few' : 'many');
  });
}
const _i18nT = new WeakMap(), _i18nL = new Map();
function TR(strs, ...v) {
  if (typeof strs === 'string') {
    if (!DICT) return strs;
    let p = _i18nL.get(strs); if (p === undefined) { const c = i18nCompile(strs); p = c === null ? strs : i18nFill(c, []); _i18nL.set(strs, p); }
    return p;
  }
  let p = _i18nT.get(strs);
  if (p === undefined) { p = null; if (DICT) { let k = strs[0]; for (let i = 1; i < strs.length; i++) k += '{' + (i - 1) + '}' + strs[i]; p = i18nCompile(k); } _i18nT.set(strs, p); }
  if (p !== null) return i18nFill(p, v);
  let s = strs[0]; for (let i = 0; i < v.length; i++) s += v[i] + strs[i + 1]; return s;
}
// the page's own markup: text and the reader-facing attributes, once, before the game starts
function i18nDom(root) {
  document.documentElement.lang = LANG; if (!DICT) return;
  document.title = i18nRun(document.title);
  const w = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  for (let n; (n = w.nextNode());) { const pn = n.parentNode.nodeName; if (pn === 'SCRIPT' || pn === 'STYLE' || pn === 'TEXTAREA') continue; const t = i18nRun(n.nodeValue); if (t !== n.nodeValue) n.nodeValue = t; }
  for (const el of root.querySelectorAll('[aria-label],[title],[alt],[placeholder]')) for (const a of ['aria-label', 'title', 'alt', 'placeholder']) { const v = el.getAttribute(a); if (v) { const t = i18nRun(v); if (t !== v) el.setAttribute(a, t); } }
}
i18nDom(document.body);
