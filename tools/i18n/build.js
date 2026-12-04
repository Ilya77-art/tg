// Makes the game translatable and embeds the dictionaries. Run it again after changing any text in index.html:
//   cd tools/i18n && npm install            (once: acorn, the JavaScript parser)
//   node build.js ../../index.html ../../index.html --dict ru=ru.json [--missing missing.txt] [--keys keys.json]
// 1. wraps new player-facing text in the game script: `text ${x}` -> TR`text ${x}`, 'Text' -> TR('Text')
//    (text wrapped before stays as it is, so running it on a built file changes nothing but new text)
// 2. puts the language runtime (runtime.js) and each dictionary in their own <script> after the loading screen
// 3. lists every key (a run of text between tags, with {0}, {1}... for ${...}) from the code and the page's markup,
//    and checks each dictionary: missing keys (they show in English), keys no text uses, placeholders that don't exist.
// A dictionary entry is "English key": "translation"; @nouns gives item names in every form a count or a case needs,
// @units the short units, @keep the keys that stay as they are. See runtime.js for the placeholder syntax.
const fs = require('fs'), path = require('path'), vm = require('vm'), acorn = require('acorn'), walk = require('acorn-walk');
const args = process.argv.slice(2), [inFile, outFile] = args, opt = k => { const i = args.indexOf(k); return i >= 0 ? args[i + 1] : null; };
const dicts = args.flatMap((a, i) => a === '--dict' ? [args[i + 1]] : []).map(s => { const [lang, file] = s.split('='); return { lang, file, d: JSON.parse(fs.readFileSync(file, 'utf8')) }; });
const html = fs.readFileSync(inFile, 'utf8');

// ---------- the game script ----------
const re = /<script>([\s\S]*?)<\/script>/g; let m, game = null;
while ((m = re.exec(html))) if (m[1].includes('const CONFIG')) game = { start: m.index + 8, src: m[1] };
if (!game) throw new Error('no game script');
const src = game.src, ast = acorn.parse(src, { ecmaVersion: 'latest', sourceType: 'script', locations: true });

const WORD = /[A-Za-z]{2,}/;
const outsideTags = s => s.replace(/<[^>]*>/g, ' ');
const attrText = s => [...s.matchAll(/(?:aria-label|title|alt|placeholder)="([^"]*)"/g)].map(a => a[1]).join(' ');
function looksLikeText(s) {
  if (!WORD.test(s)) return false;
  if (/#include|gl_|void main|\bvec[234]\b|uniform /.test(s)) return false;                                      // shaders
  if (/^(#[0-9a-f]{3,8}|rgba?\(|hsla?\(|data:|https?:|\.\/|[\w-]+\.(js|png|css|webmanifest|svg|mp3|json)$)/i.test(s)) return false;
  if (/^[\w-]+:$|^[XYZ]{3}$|^[a-z]+\/[\w.+-]+$|^url\(/.test(s)) return false;                                        // id prefixes, mime types
  if (/^[\w$-]+$/.test(s))                                                                                           // one word: only Capitalised or CAPS
    return (/^[A-Z][A-Za-z]+(-[A-Z][a-z]+)?$/.test(s) && !/^(Escape|Enter|Space|Tab|Arrow\w+|Key\w|Digit\d|Shift\w*|Control\w*|Alt\w*|Meta\w*|Backspace|PageUp|PageDown|Fredoka|Nunito|Math|Date|Infinity|NaN|Object|Array|String|Number|Boolean|JSON|Promise|Blob|Image|Audio|Error|SharedArrayBuffer|Telegram|WebApp|POST|GET|HEAD|Content|Type)$/.test(s)) || /^[A-Z]{2,}$/.test(s);
  if (/^(\s*[\w-]+="[^"]*")+\s*$/.test(s)) return false;                                                            // attribute fragments
  if (/^\s+[\w-]+\s*$/.test(s) && !/^\s+[A-Z]/.test(s)) return false;                                             // ' gate', ' off': class fragments
  if (/^[a-z][\w-]*(\s+[a-z][\w-]*)+$/.test(s) && /-/.test(s)) return false;                                        // 'btn ghost-x': class lists
  if (/^[\s.#>\[\]=:"'\w-]+$/.test(s) && /[\[.#>]/.test(s) && !/ [a-z]+ [a-z]+|[A-Z][a-z]+ [a-z]{2,}/.test(s)) return false;              // selectors
  if (/^(\d|translate|scale|rotate|matrix|cubic-bezier|linear-gradient|radial-gradient|conic-gradient|calc|var\(|[\d.]+(px|em|%|s|ms|deg))/.test(s) && !/[A-Za-z]{3,}\s+[A-Za-z']{3,}/.test(s)) return false;
  if (/^[a-z-]+:[^ ]/.test(s) && !/ [a-z]{3,} [a-z]{3,}/.test(s)) return false;                                      // css "a:b;c:d"
  return true;
}
function readable(raw) {   // what a reader sees of a string or template: outside tags, plus the human attributes
  if (/<(svg|path|circle|ellipse|rect|g|defs|linearGradient|radialGradient|stop|polygon|polyline|line)[\s>]/.test(raw) && !WORD.test(outsideTags(raw).replace(/\{\d+\}/g, '')) && !WORD.test(attrText(raw))) return '';
  return (outsideTags(raw) + ' ' + attrText(raw)).replace(/\{\d+\}/g, ' ').replace(/\s+/g, ' ').trim();
}
const API = /^(\$|\$\$|querySelector|querySelectorAll|getElementById|closest|matches|add|remove|toggle|contains|addEventListener|removeEventListener|setAttribute|getAttribute|hasAttribute|removeAttribute|createElement|createElementNS|matchMedia|get|set|has|del|getItem|setItem|removeItem|setProperty|getPropertyValue|dispatchEvent|postMessage|register|fetch|sendBeacon|open|Blob|KeyboardEvent|Event|CustomEvent|isVersionAtLeast|requestAnimationFrame|toLowerCase|split|startsWith|endsWith|includes|indexOf|replace|test|match|padStart|join|track|mark|onEvent|offEvent|load|log|warn|error|info|PW|TR)$/;
const calleeName = c => c.type === 'Identifier' ? c.name : c.type === 'MemberExpression' && !c.computed ? c.property.name : '';
const NOT_SHOWN_KEYS = new Set(['id', 'kind', 'type', 'icon', 'area', 'item', 'decal', 'page', 'hat', 'album', 'weather', 'cls', 'key', 'act', 'tab', 'mood', 'shape', 'sp', 'state', 'next', 'at', 'side', 'target', 'tag', 'easing', 'fill', 'composite', 'direction', 'event', 'mode', 'endpoint', 'manifest', 'worker', 'sdk', 'src', 'font', 'color', 'ground', 'crop', 'pic', 'emote', 'anim', 'sound', 'track', 'gfx', 'lang', 'ring', 'stroke', 'e', 'step', 'cur', 'pose', 'face', 'look']);

// tables of words the code itself turns into text (the dictionary's @nouns covers them), and class names
const SKIP_VARS = new Set(['PLURAL', 'ORD', 'EG_VERB', 'CODE_PRE', 'cls']);
const inSkipVar = anc => anc.some(a => a.type === 'VariableDeclarator' && a.id.type === 'Identifier' && SKIP_VARS.has(a.id.name));
const found = [], have = [];   // have: text wrapped already (a file built before)
walk.ancestor(ast, {
  TaggedTemplateExpression(node) {
    if (node.tag.type !== 'Identifier' || node.tag.name !== 'TR') return;
    const q = node.quasi.quasis; let key = q[0].value.cooked; for (let i = 1; i < q.length; i++) key += '{' + (i - 1) + '}' + q[i].value.cooked;
    have.push({ node, key });
  },
  CallExpression(node) {
    if (node.callee.type === 'Identifier' && node.callee.name === 'TR' && node.arguments[0] && node.arguments[0].type === 'Literal' && typeof node.arguments[0].value === 'string') have.push({ node, key: node.arguments[0].value });
  },
  Literal(node, anc) {
    if (typeof node.value !== 'string' || !looksLikeText(node.value) || !readable(node.value)) return;
    const parent = anc[anc.length - 2], gp = anc[anc.length - 3];
    if (parent.type === 'Property' && parent.key === node) return;
    if (parent.type === 'Property' && parent.value === node && !parent.computed && NOT_SHOWN_KEYS.has(parent.key.name || parent.key.value) && !/ /.test(node.value)) return;
    if (inSkipVar(anc)) return;
    if (parent.type === 'MemberExpression' && parent.property === node) return;
    if (parent.type === 'SwitchCase') return;
    if (parent.type === 'BinaryExpression' && /^(===|!==|==|!=|in)$/.test(parent.operator)) return;
    if (parent.type === 'ExpressionStatement' && parent.directive) return;
    if ((parent.type === 'CallExpression' || parent.type === 'NewExpression') && parent.arguments.includes(node) && API.test(calleeName(parent.callee))) return;
    if (parent.type === 'ArrayExpression' && gp && gp.type === 'CallExpression' && API.test(calleeName(gp.callee))) return;
    if (parent.type === 'AssignmentExpression' && parent.left.type === 'MemberExpression' && /^(className|id|type|rel|href|src|crossOrigin|lang|key|dataset|cssText)$/.test(parent.left.property.name)) return;
    found.push({ node, kind: 'lit', key: node.value });
  },
  TemplateLiteral(node, anc) {
    const parent = anc[anc.length - 2];
    if (parent.type === 'TaggedTemplateExpression' || inSkipVar(anc)) return;
    if (/^(\s*[\w-]+="[^"]*")+\s*$/.test(node.quasis.map(q => q.value.cooked).join('{0}'))) return;
    let key = node.quasis[0].value.cooked; for (let i = 1; i < node.quasis.length; i++) key += '{' + (i - 1) + '}' + node.quasis[i].value.cooked;
    // one lowercase word next to a placeholder ("sell {0} {1}") is text too; glued to one ("stk{0}") it is a class name
    const text = readable(key), oneWord = /(^|\s)[a-z]{2,}\s+\{\d+\}|\{\d+\}\s+[a-z]{2,}(\s|$)/.test(outsideTags(key));
    // ...and so is one word with a colon or a slash next to a placeholder: "New: {0}", "{0} picks/s"
    if (!text || !(looksLikeText(text) || oneWord && /^[a-z]+$/.test(text) || /^[A-Za-z]{2,}[:/][a-z]*$/.test(text))) return;
    if (parent.type === 'CallExpression' && parent.arguments.includes(node) && /^(querySelector|querySelectorAll|\$|\$\$|closest|matchMedia|setProperty|getElementById|get|set|getItem|setItem|track)$/.test(calleeName(parent.callee))) return;
    if (parent.type === 'AssignmentExpression' && parent.left.type === 'MemberExpression' && /^(className|id|cssText|src|href)$/.test(parent.left.property.name)) return;
    found.push({ node, kind: 'tpl', key });
  },
});

// ---------- wrap ----------
let out = src;
for (const f of [...found].sort((a, b) => b.node.start - a.node.start)) {
  if (f.kind === 'tpl') out = out.slice(0, f.node.start) + 'TR' + out.slice(f.node.start);
  else out = out.slice(0, f.node.start) + 'TR(' + out.slice(f.node.start, f.node.end) + ')' + out.slice(f.node.end);
}

// ---------- keys: the same runs the runtime looks up ----------
const runtime = fs.readFileSync(path.join(__dirname, 'runtime.js'), 'utf8');
const ctx = { localStorage: { getItem: () => null }, navigator: { languages: ['en'] }, document: { getElementById: () => null, documentElement: {}, body: null }, NodeFilter: {} };
vm.createContext(ctx); vm.runInContext(runtime, ctx);
const keys = new Map(), addKeys = (s, where) => { const set = new Set(); ctx.i18nCompile(s, set); for (const k of set) { if (!keys.has(k)) keys.set(k, []); keys.get(k).push(where); } };
const lines = src.split('\n');
for (const f of found) addKeys(f.key, 'L' + f.node.loc.start.line + ': ' + lines[f.node.loc.start.line - 1].trim().slice(0, 160));
for (const f of have) addKeys(f.key, 'L' + f.node.loc.start.line + ': ' + lines[f.node.loc.start.line - 1].trim().slice(0, 160));
for (const p of src.matchAll(/PW\([^,()]+(?:\([^()]*\))?[^,()]*, '([^']+)', '([^']+)'\)/g)) { const k = p[1] + '|' + p[2]; if (!keys.has(k)) keys.set(k, ['PW']); }
// the markup above the scripts
const body = html.slice(html.indexOf('<body'), html.indexOf('<script', html.indexOf('<body'))).replace(/<!--[\s\S]*?-->/g, '').replace(/<style[\s\S]*?<\/style>/g, '').replace(/<textarea[\s\S]*?<\/textarea>/g, '');
const ENT = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: '\u00a0', middot: '·', hellip: '…', times: '×', rsquo: '’', lsquo: '‘', ldquo: '“', rdquo: '”', mdash: '—', ndash: '–' };
const decode = s => s.replace(/&(#x?[0-9a-f]+|\w+);/gi, (a, e) => e[0] === '#' ? String.fromCodePoint(e[1] === 'x' ? parseInt(e.slice(2), 16) : +e.slice(1)) : ENT[e] ?? a);
for (const tok of body.split(/(<[^>]*>)/)) {
  if (!tok) continue;
  if (tok[0] === '<') { for (const a of tok.matchAll(/(?:aria-label|title|alt|placeholder)="([^"]*)"/g)) addKeys(decode(a[1]), 'html attr'); }
  else addKeys(decode(tok), 'html');
}

// ---------- dictionaries ----------
const phs = s => [...s.matchAll(/\{(\d+)\}/g)].length ? Math.max(...[...s.matchAll(/\{(\d+)\}/g)].map(x => +x[1])) + 1 : 0;
let report = `${found.length} sites wrapped now (${found.filter(f => f.kind === 'tpl').length} templates), ${have.length} wrapped before, ${keys.size} keys\n`;
const keep = new Set();
for (const D of dicts) {
  for (const k of D.d['@keep'] || []) keep.add(k);
  const missing = [...keys.keys()].filter(k => D.d[k] == null && !keep.has(k));
  const unused = Object.keys(D.d).filter(k => k[0] !== '@' && !keys.has(k));
  const bad = [];
  for (const [k, v] of Object.entries(D.d)) {
    if (k[0] === '@' || typeof v !== 'string') continue;
    const n = k.includes('|') && !/\{/.test(k) ? 0 : phs(k);
    for (const x of v.matchAll(/\{(\d+)([|~:][^}]*)?\}/g)) {
      if (+x[1] >= n) bad.push(`${k} -> ${v}: {${x[1]}} is not in the key`);
      if (x[2] && x[2][0] === '~' && parseInt(x[2].slice(1), 10) >= n) bad.push(`${k} -> ${v}: ${x[2]} counts a missing placeholder`);
      if (x[2] && x[2][0] === '|' && x[2].split('|').length !== 4) bad.push(`${k} -> ${v}: {${x[1]}${x[2]}} needs three forms`);
    }
    if (k.includes('|') && !/\{/.test(k) && v.split('|').length !== 3) bad.push(`${k} -> ${v}: needs three forms`);
  }
  if (D.d['@nouns']) for (const [id, f] of Object.entries(D.d['@nouns'])) for (const c of id.startsWith('ord') ? ['nom', 'acc', 'gen'] : ['nom', 'acc', 'few', 'many', 'pl', 'apl']) if (!f[c]) bad.push(`noun ${id}: no ${c}`);
  report += `${D.lang}: ${Object.keys(D.d).length} entries, ${missing.length} missing, ${unused.length} unused, ${bad.length} bad\n`;
  if (unused.length) report += '  unused: ' + unused.slice(0, 40).map(k => JSON.stringify(k)).join(', ') + '\n';
  if (bad.length) report += '  bad:\n    ' + bad.join('\n    ') + '\n';
  if (opt('--missing')) fs.writeFileSync(opt('--missing'), missing.map(k => JSON.stringify(k) + '\t' + keys.get(k)[0]).join('\n') + '\n');
  if (missing.length) report += '  missing (first 30):\n    ' + missing.slice(0, 30).map(k => JSON.stringify(k)).join('\n    ') + '\n';
}
if (opt('--keys')) fs.writeFileSync(opt('--keys'), JSON.stringify(Object.fromEntries([...keys].map(([k, w]) => [k, w.slice(0, 3)])), null, 1));
process.stdout.write(report);

// ---------- write ----------
if (outFile && outFile !== '-') {
  let doc = html.slice(0, game.start) + out + html.slice(game.start + src.length);
  // a file built before: its dictionaries and runtime are replaced
  doc = doc.replace(/<script type="application\/json" id="lang-[a-z]+">[\s\S]*?<\/script>\n/g, '').replace(/<script>\n\/\* -{10} Language\.[\s\S]*?<\/script>\n/, '');
  const at = doc.indexOf('<script', doc.indexOf('<div id="load"'));
  const blocks = dicts.map(D => { const d = { ...D.d }; delete d['@keep']; return `<script type="application/json" id="lang-${D.lang}">${JSON.stringify(d).replace(/</g, '\\u003c')}</script>\n`; }).join('');
  doc = doc.slice(0, at) + blocks + `<script>\n${runtime}</script>\n` + doc.slice(at);
  fs.writeFileSync(outFile, doc);
  console.log('wrote', outFile, (doc.length / 1e6).toFixed(2) + ' MB');
}
