#!/usr/bin/env node
/**
 * Zero-dependency ES5 & DOM isolation test suite for `EXAM_MODE_JS` in `MockExamSession.kt`.
 *
 * Extracts the exact `internal val EXAM_MODE_JS` Kotlin raw string, verifies:
 *  1. Zero Kotlin raw-string template interpolation hazards (`$identifier` or `${...}`).
 *  2. Valid ES5 syntax (no `let`, `const`, `=>`, template literals, or `class ` declarations).
 *  3. 33 realistic multi-question ExamSIDE DOM, inline-selection & hydration scenarios ensuring
 *     strictly 1 question is visible per slot, Q2–Q4/promos/related links/Check Answer controls
 *     stay hidden, MCQ options bind directly in-list with capture-phase handler blocking, spoilers
 *     are locked/scrubbed during active exams, and solutions auto-expand during review.
 */
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const sessionPath = path.resolve(__dirname, '../app/src/main/java/com/xnotes/ui/mock/MockExamSession.kt');
const kt = fs.readFileSync(sessionPath, 'utf8');

const partMatches = [...kt.matchAll(/internal val EXAM_MODE_JS_PART(\d+) = """\n([\s\S]*?)\n"""\.trimIndent\(\)/g)];
let rawJs = '';
if (partMatches.length > 0) {
  partMatches.sort((a, b) => Number(a[1]) - Number(b[1]));
  for (const pm of partMatches) {
    const partBytes = Buffer.byteLength(pm[2], 'utf8');
    assert.ok(partBytes < 55000, `EXAM_MODE_JS_PART${pm[1]} is ${partBytes} UTF-8 bytes; stay well below the 65,535-byte JVM CONSTANT_Utf8 limit`);
  }
  rawJs = partMatches.map((pm) => pm[2]).join('\n');
} else {
  const m = kt.match(/internal val EXAM_MODE_JS = """\n([\s\S]*?)\n"""\.trimIndent\(\)/);
  assert.ok(m, 'Could not locate `internal val EXAM_MODE_JS` in MockExamSession.kt');
  rawJs = m[1];
  const utf8Bytes = Buffer.byteLength(rawJs, 'utf8');
  assert.ok(utf8Bytes < 62000, `EXAM_MODE_JS is ${utf8Bytes} UTF-8 bytes; stay well below the 65,535-byte JVM CONSTANT_Utf8 limit`);
}

// 1. Kotlin interpolation hazard check
const interpMatch = rawJs.match(/\$[A-Za-z_{]/);
assert.equal(interpMatch, null, `Unexpected Kotlin template interpolation hazard in EXAM_MODE_JS: ${interpMatch?.[0]}`);

// 2. Strict ES5 token check (outside single-quoted strings & regex literals)
const stripped = rawJs
  .replace(/\/\/[^\n]*/g, '')
  .replace(/'(?:\\.|[^'\\])*'/g, "''");
assert.equal(/\b(?:const|let|class)\b/.test(stripped), false, 'Found non-ES5 keyword (const/let/class) in EXAM_MODE_JS');
assert.equal(/=>/.test(stripped), false, 'Found non-ES5 arrow function in EXAM_MODE_JS');
assert.equal(/`/.test(rawJs), false, 'Found template literal backtick in EXAM_MODE_JS');
assert.equal(rawJs.includes('card || document.body'), false, 'EXAM_MODE_JS must not fall back to document.body');
for (const sm of rawJs.matchAll(/(?:querySelector(?:All)?|closest)\(\s*(['"])(.*?)\1\s*\)/g)) {
  assert.equal(/(?::not\(|>| [is]\])/.test(sm[2]), false, `Unsupported JS selector in EXAM_MODE_JS: ${sm[2]}`);
}

// Compile as a standalone JS function
const examModeFn = new Function('window', 'document', 'MutationObserver', 'setTimeout', 'clearTimeout', `return (${rawJs});`);

// 3. Lightweight faithful DOM shim
class ClassList {
  constructor(el) {
    this.el = el;
    this.set = new Set();
  }
  _syncFromAttr(val) {
    this.set = new Set(String(val || '').trim().split(/\s+/).filter(Boolean));
  }
  _syncToAttr() {
    this.el._attrs.class = [...this.set].join(' ');
    this.el._notify('attributes', 'class');
  }
  add(...names) {
    let changed = false;
    for (const n of names) if (n && !this.set.has(n)) { this.set.add(n); changed = true; }
    if (changed) this._syncToAttr();
  }
  remove(...names) {
    let changed = false;
    for (const n of names) if (this.set.delete(n)) changed = true;
    if (changed) this._syncToAttr();
  }
  contains(n) { return this.set.has(n); }
  toString() { return [...this.set].join(' '); }
}

function splitTopLevel(str, sep) {
  const out = [];
  let depth = 0, quote = '', cur = '';
  for (let i = 0; i < str.length; i++) {
    const ch = str[i];
    if (quote) { cur += ch; if (ch === quote && str[i - 1] !== '\\') quote = ''; continue; }
    if (ch === '"' || ch === "'") { quote = ch; cur += ch; continue; }
    if (ch === '[' || ch === '(') { depth++; cur += ch; continue; }
    if (ch === ']' || ch === ')') { depth--; cur += ch; continue; }
    if (ch === sep && depth === 0) { out.push(cur.trim()); cur = ''; continue; }
    cur += ch;
  }
  if (cur.trim()) out.push(cur.trim());
  return out;
}

function matchesSimple(el, sel) {
  if (!el || !sel) return false;
  if (sel === '*') return true;
  let rest = sel;
  const tagM = rest.match(/^[A-Za-z][A-Za-z0-9]*/);
  if (tagM) {
    if (el.tagName !== tagM[0].toUpperCase()) return false;
    rest = rest.slice(tagM[0].length);
  }
  while (rest.length > 0) {
    if (rest[0] === '.') {
      const cm = rest.match(/^\.([A-Za-z0-9_-]+)/);
      if (!cm || !el.classList.contains(cm[1])) return false;
      rest = rest.slice(cm[0].length);
    } else if (rest[0] === '#') {
      const im = rest.match(/^#([A-Za-z0-9_-]+)/);
      if (!im || el.id !== im[1]) return false;
      rest = rest.slice(im[0].length);
    } else if (rest[0] === '[') {
      const am = rest.match(/^\[([A-Za-z0-9_-]+)(?:([*^$]?=)(?:"([^"]*)"|'([^']*)'|([^\]]*)))?\]/);
      if (!am) return false;
      const attr = am[1];
      const op = am[2];
      const val = am[3] ?? am[4] ?? am[5] ?? '';
      const has = Object.prototype.hasOwnProperty.call(el._attrs, attr);
      if (!has) return false;
      const actual = String(el._attrs[attr]);
      if (op === '=' && actual !== val) return false;
      if (op === '*=' && !actual.includes(val)) return false;
      if (op === '^=' && !actual.startsWith(val)) return false;
      if (op === '$=' && !actual.endsWith(val)) return false;
      rest = rest.slice(am[0].length);
    } else {
      return false;
    }
  }
  return true;
}

function matchesSelector(el, selector) {
  for (const group of splitTopLevel(selector, ',')) {
    const parts = splitTopLevel(group, ' ').filter(Boolean);
    if (parts.length === 0) continue;
    if (!matchesSimple(el, parts[parts.length - 1])) continue;
    let cur = el.parentElement;
    let pi = parts.length - 2;
    while (pi >= 0 && cur) {
      if (matchesSimple(cur, parts[pi])) pi--;
      cur = cur.parentElement;
    }
    if (pi < 0) return true;
  }
  return false;
}

class TextNode {
  constructor(text, owner) {
    this.nodeType = 3;
    this.data = String(text);
    this.ownerDocument = owner;
    this.parentElement = null;
  }
  get textContent() { return this.data; }
  set textContent(v) { this.data = String(v); }
  get nodeValue() { return this.data; }
}

class Element {
  constructor(tag, owner, attrs = {}, children = []) {
    this.nodeType = 1;
    this.tagName = tag.toUpperCase();
    this.ownerDocument = owner;
    this._attrs = {};
    this.classList = new ClassList(this);
    this.style = {
      _vars: {},
      setProperty(k, v) { this._vars[k] = String(v); this[k] = String(v); },
      removeProperty(k) { delete this._vars[k]; delete this[k]; },
    };
    this.childNodes = [];
    this.parentElement = null;
    this.open = false;
    this.clicks = 0;
    for (const [k, v] of Object.entries(attrs)) {
      if (k === 'class' || k === 'className') {
        this._attrs.class = String(v);
        this.classList._syncFromAttr(v);
      } else if (k === 'id') {
        this._attrs.id = String(v);
      } else if (k === 'style') {
        if (v && typeof v === 'object') Object.assign(this.style, v);
        else if (typeof v === 'string') {
          this._attrs.style = v;
          const dm = v.match(/display\s*:\s*([^;]+)/i);
          if (dm) this.style.display = dm[1].trim();
        }
      } else if (k === 'onClick') {
        this._onClick = v;
      } else {
        this._attrs[k] = String(v);
      }
    }
    for (const ch of children) {
      if (ch === null || ch === undefined || ch === false) continue;
      if (typeof ch === 'string' || typeof ch === 'number') this.appendChild(new TextNode(ch, owner));
      else this.appendChild(ch);
    }
  }
  get id() { return this._attrs.id || ''; }
  set id(v) { this._attrs.id = String(v); }
  get className() { return this.classList.toString(); }
  set className(v) {
    this._attrs.class = String(v || '');
    this.classList._syncFromAttr(v);
    this._notify('attributes', 'class');
  }
  get children() { return this.childNodes.filter(n => n.nodeType === 1); }
  get nextElementSibling() {
    if (!this.parentElement) return null;
    const kids = this.parentElement.children;
    const i = kids.indexOf(this);
    return i >= 0 && i + 1 < kids.length ? kids[i + 1] : null;
  }
  get previousElementSibling() {
    if (!this.parentElement) return null;
    const kids = this.parentElement.children;
    const i = kids.indexOf(this);
    return i > 0 ? kids[i - 1] : null;
  }
  get textContent() {
    return this.childNodes.map(n => n.textContent).join('');
  }
  set textContent(v) {
    this.childNodes = v === '' ? [] : [new TextNode(v, this.ownerDocument)];
    this._notify('childList');
  }
  get innerText() { return this.textContent; }
  appendChild(node) {
    if (node.parentElement) {
      const idx = node.parentElement.childNodes.indexOf(node);
      if (idx >= 0) node.parentElement.childNodes.splice(idx, 1);
    }
    node.parentElement = this;
    this.childNodes.push(node);
    this._notify('childList');
    return node;
  }
  removeChild(node) {
    const idx = this.childNodes.indexOf(node);
    if (idx >= 0) {
      this.childNodes.splice(idx, 1);
      node.parentElement = null;
      this._notify('childList');
    }
    return node;
  }
  getAttribute(k) {
    return Object.prototype.hasOwnProperty.call(this._attrs, k) ? this._attrs[k] : null;
  }
  setAttribute(k, v) {
    this._attrs[k] = String(v);
    if (k === 'class') this.classList._syncFromAttr(v);
    this._notify('attributes', k);
  }
  removeAttribute(k) {
    if (Object.prototype.hasOwnProperty.call(this._attrs, k)) {
      delete this._attrs[k];
      if (k === 'class') this.classList._syncFromAttr('');
      this._notify('attributes', k);
    }
  }
  contains(other) {
    let cur = other;
    while (cur) {
      if (cur === this) return true;
      cur = cur.parentElement;
    }
    return false;
  }
  closest(sel) {
    let cur = this;
    while (cur && cur.nodeType === 1) {
      if (matchesSelector(cur, sel)) return cur;
      cur = cur.parentElement;
    }
    return null;
  }
  _walk(fn) {
    for (const ch of this.children) {
      fn(ch);
      ch._walk(fn);
    }
  }
  querySelectorAll(sel) {
    const out = [];
    this._walk(el => { if (matchesSelector(el, sel)) out.push(el); });
    return out;
  }
  querySelector(sel) {
    return this.querySelectorAll(sel)[0] || null;
  }
  compareDocumentPosition(other) {
    if (this === other) return 0;
    if (this.contains(other)) return 16 | 4;
    if (other.contains(this)) return 8 | 2;
    const order = [];
    this.ownerDocument.documentElement._walk(n => order.push(n));
    const a = order.indexOf(this);
    const b = order.indexOf(other);
    if (a < 0 || b < 0) return 1;
    return a < b ? 4 : 2;
  }
  click() {
    this.clicks++;
    if (this._onClick) this._onClick();
  }
  _notify(type, attrName) {
    this.ownerDocument._emitMutation({ type, target: this, attributeName: attrName });
  }
}

function createEnv({ title = 'ExamSIDE', pathname = '/past-years/jee/question/sample-q1', readyState, getComputedStyle, buildBody }) {
  const listeners = new Map();
  const bubbleListeners = new Map();
  const observers = [];
  const timers = new Map();
  let nextTimer = 1;
  let now = 1000;

  const doc = {
    title,
    readyState,
    documentElement: null,
    head: null,
    body: null,
    createElement(tag) { return new Element(tag, doc); },
    getElementById(id) { return doc.documentElement.querySelector(`#${id}`); },
    querySelector(sel) { return doc.documentElement.querySelector(sel); },
    querySelectorAll(sel) { return doc.documentElement.querySelectorAll(sel); },
    addEventListener(type, fn, capture) {
      const map = capture ? listeners : bubbleListeners;
      if (!map.has(type)) map.set(type, []);
      map.get(type).push(fn);
    },
    dispatchEvent(ev) {
      ev.defaultPrevented = false;
      ev.stopped = false;
      ev.immediateStopped = false;
      ev.preventDefault = () => { ev.defaultPrevented = true; };
      ev.stopPropagation = () => { ev.stopped = true; };
      ev.stopImmediatePropagation = () => { ev.immediateStopped = true; ev.stopped = true; };
      for (const fn of listeners.get(ev.type) || []) {
        if (ev.immediateStopped) break;
        fn(ev);
      }
      if (!ev.stopped) {
        for (const fn of bubbleListeners.get(ev.type) || []) {
          if (ev.immediateStopped) break;
          fn(ev);
        }
      }
      return !ev.defaultPrevented;
    },
    _emitMutation(rec) {
      for (const obs of observers) obs._handle(rec);
    },
  };
  const h = (tag, attrsOrChild, ...rest) => {
    if (attrsOrChild && typeof attrsOrChild === 'object' && !(attrsOrChild instanceof Element) && !(attrsOrChild instanceof TextNode) && !Array.isArray(attrsOrChild)) {
      return new Element(tag, doc, attrsOrChild, rest.flat());
    }
    return new Element(tag, doc, {}, [attrsOrChild, ...rest].flat());
  };
  doc.documentElement = new Element('html', doc);
  doc.head = new Element('head', doc);
  doc.body = new Element('body', doc);
  doc.documentElement.appendChild(doc.head);
  doc.documentElement.appendChild(doc.body);
  buildBody(h, doc);

  const readyEvents = [];
  const secEvents = [];
  const optionToggles = [];
  const optionElims = [];
  const win = {
    location: { pathname },
    ...(getComputedStyle ? { getComputedStyle } : {}),
    NitepadMock: {
      onQuestionReady(json) { readyEvents.push(JSON.parse(json)); },
      onSecurityEvent(k, d) { secEvents.push({ k, d }); },
      onOptionToggle(letter, seq) { optionToggles.push({ letter, seq }); },
      onOptionEliminate(letter, seq) { optionElims.push({ letter, seq }); },
    },
  };

  class FakeMutationObserver {
    constructor(cb) { this.cb = cb; this.target = null; this.opts = null; }
    observe(target, opts) { this.target = target; this.opts = opts || {}; observers.push(this); }
    _handle(rec) {
      if (!this.target || !this.target.contains(rec.target)) return;
      if (rec.type === 'attributes' && this.opts.attributeFilter && !this.opts.attributeFilter.includes(rec.attributeName)) return;
      this.cb([rec]);
    }
  }

  const fakeSetTimeout = (fn, delay = 0) => {
    const id = nextTimer++;
    timers.set(id, { fn, runAt: now + delay });
    return id;
  };
  const fakeClearTimeout = (id) => { timers.delete(id); };
  const advanceTimers = (ms) => {
    const target = now + ms;
    while (true) {
      let earliest = null;
      for (const [id, t] of timers.entries()) {
        if (t.runAt <= target && (!earliest || t.runAt < earliest.t.runAt)) earliest = { id, t };
      }
      if (!earliest) break;
      timers.delete(earliest.id);
      now = earliest.t.runAt;
      earliest.t.fn();
    }
    now = target;
  };

  const run = examModeFn(win, doc, FakeMutationObserver, fakeSetTimeout, fakeClearTimeout);
  const isNodeHidden = (el) => {
    if (!el) return true;
    if (doc.documentElement.classList.contains('nitepad-exam-pending')) return true;
    let cur = el;
    while (cur && cur !== doc.documentElement) {
      if (cur.classList.contains('nitepad-mock-hidden') || cur.getAttribute('data-np-hide') === '1') return true;
      if (cur.getAttribute('hidden') !== null || (cur.style && cur.style.display === 'none')) return true;
      if (typeof win.getComputedStyle === 'function') {
        const cs = win.getComputedStyle(cur);
        if (cs && cs.display === 'none') return true;
      }
      if (doc.documentElement.classList.contains('nitepad-exam-locked') &&
        (cur.classList.contains('nitepad-exam-spoiler') || cur.getAttribute('data-np-spoiler') === '1')) return true;
      if (doc.documentElement.classList.contains('nitepad-exam-revealed') &&
        (cur.classList.contains('nitepad-exam-stale') || cur.getAttribute('data-np-stale') === '1')) return true;
      cur = cur.parentElement;
    }
    return false;
  };
  const visibleText = () => {
    if (doc.documentElement.classList.contains('nitepad-exam-pending')) return '';
    const parts = [];
    const walk = (n) => {
      if (n.nodeType === 3) { parts.push(n.data); return; }
      if (['SCRIPT', 'STYLE', 'NOSCRIPT', 'TEMPLATE', 'SVG', 'NAV', 'ASIDE'].includes(n.tagName)) return;
      if ((n.tagName === 'HEADER' || n.tagName === 'FOOTER') &&
        (n.parentElement === doc.body || !n.closest('.nitepad-mock-card'))) return;
      if (isNodeHidden(n)) return;
      for (const ch of n.childNodes) walk(ch);
    };
    walk(doc.body);
    return parts.join(' ').replace(/\s+/g, ' ').trim();
  };

  return { doc, win, h, run, readyEvents, secEvents, optionToggles, optionElims, advanceTimers, isNodeHidden, visibleText };
}

function examGoalPromo(h) {
  return h('div', { id: 'promo-top' },
    h('h3', 'JEE Main Ultimate Online Test Series - 2027'),
    h('p', '459 Tests 10,155 Questions'),
    h('a', { href: 'https://room.examgoal.com/tests/series/tsr-1' }, 'Check Out'),
  );
}

function freeTestCard(h) {
  return h('div', { class: 'free-test' },
    h('div', 'Free chapter test'),
    h('div', 'Test yourself on Chemical Bonding'),
    h('a', { href: '/past-years/jee/jee-main/chemistry/bonding/test?n=25&from=question' }, 'Start a 25-question test'),
  );
}

function mcqCard(h, num, shift, stem, correctLetter, expText, badge = 'MCQ (Single Correct Answer)+4−1') {
  return h('div', { id: `q-${num}`, class: 'question-card' },
    h('div', { class: 'q-header' },
      h('span', { id: `num-${num}` }, String(num)),
      h('div', { id: `meta-${num}` }, shift),
      h('div', { id: `badge-${num}` }, badge),
    ),
    h('div', { id: `stem-${num}` }, stem),
    h('div', { class: 'options' },
      ...['A', 'B', 'C', 'D'].map(L =>
        h('button', { id: `opt-${num}-${L}`, 'data-option': L, 'data-correct': L === correctLetter ? 'true' : 'false' },
          `${L} Option ${L} text`,
          h('span', 'Correct'),
          h('span', 'Your answer'),
        ),
      ),
    ),
    h('div', { id: `exp-box-${num}`, class: 'exp' },
      h('h2', 'Explanation'),
      h('p', expText),
    ),
  );
}

let passed = 0;
function test(name, fn) {
  fn();
  passed++;
  console.log(`  PASS  ${name}`);
}

console.log(`Testing EXAM_MODE_JS (${rawJs.length} bytes) from MockExamSession.kt...`);

test('1. Standard 4-Q JEE Main MCQ page isolates strictly Q1 (running)', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('h1', 'Chemical Bonding'),
        examGoalPromo(h),
        mcqCard(h, 1, 'JEE Main 2025 (Online) 22nd January Evening Shift', 'Arrange dipole moments.', 'C', 'Q1 secret explanation (C).'),
        freeTestCard(h),
        mcqCard(h, 2, 'JEE Main 2024 (Online) 9th April Evening Shift', 'Bond angles among BF3.', 'B', 'Q2 secret explanation.'),
        mcqCard(h, 3, 'JEE Main 2024 (Online) 9th April Morning Shift', 'Central atom hybridization.', 'A', 'Q3 secret explanation.'),
        mcqCard(h, 4, 'JEE Main 2024 (Online) 8th April Evening Shift', 'Shape of carbocation.', 'D', 'Q4 secret explanation.'),
        h('div', 'Chemical Bonding by paper'),
      ));
    },
  });
  env.run(false, true, true, 1);
  const last = env.readyEvents.at(-1);
  assert.equal(last.isolated, true);
  assert.equal(last.visibleMarkers, 1);
  assert.deepEqual(last.options, ['C']);
  assert.match(last.badge, /MCQ \(Single Correct Answer\)/);
  const vis = env.visibleText();
  assert.match(vis, /Arrange dipole moments/);
  assert.doesNotMatch(vis, /Bond angles among BF3/);
  assert.doesNotMatch(vis, /Central atom hybridization/);
  assert.doesNotMatch(vis, /Shape of carbocation/);
  assert.doesNotMatch(vis, /Q1 secret explanation/);
  assert.doesNotMatch(vis, /Ultimate Online Test Series/);
  assert.doesNotMatch(vis, /Free chapter test/);
  assert.doesNotMatch(vis, /22nd January Evening Shift/); // hideMeta=true
  assert.doesNotMatch(vis, /Chemical Bonding/);
  assert.equal(env.isNodeHidden(env.doc.getElementById('num-1')), true);
  // data-correct stripped for anti-AI protection
  assert.equal(env.doc.getElementById('opt-1-C').getAttribute('data-correct'), null);
});

test('2. 4-Q JEE Main Numerical page isolates strictly Q1 & hides Answer/Explanation', () => {
  const numCard = (h, n, shift, stem, ans) => h('div', { id: `q-${n}` },
    h('span', String(n)),
    h('div', shift),
    h('div', 'Numerical+4−1'),
    h('p', stem),
    h('div', 'Your answer—'),
    h('div', { id: `ans-${n}` }, h('h2', 'Answer'), h('p', `Correct answer is ${ans}`)),
    h('div', { id: `exp-${n}` }, h('h2', 'Explanation'), h('p', `Steps leading to ${ans}`)),
  );
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        examGoalPromo(h),
        numCard(h, 1, 'JEE Main 2025 (Online) 28th January Evening Shift', 'Sum of digits is 15.', 64),
        freeTestCard(h),
        numCard(h, 2, 'JEE Main 2025 (Online) 24th January Evening Shift', 'Number of functions to 98.', 392),
        numCard(h, 3, 'JEE Main 2025 (Online) 24th January Morning Shift', 'First ten prime numbers.', 5120),
      ));
    },
  });
  env.run(false, true, true, 2);
  const last = env.readyEvents.at(-1);
  assert.equal(last.isolated, true);
  assert.match(last.answer, /64/);
  assert.match(last.badge, /Numerical\+4/);
  const vis = env.visibleText();
  assert.match(vis, /Sum of digits is 15/);
  assert.doesNotMatch(vis, /64/);
  assert.doesNotMatch(vis, /392/);
  assert.doesNotMatch(vis, /5120/);
  assert.doesNotMatch(vis, /Number of functions/);
});

test('3. Split-span Numerical, bare Integer, and Match List badges do not leak Q2–Q3', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q1' },
          h('div', h('span', 'Numerical'), h('span', '+4'), h('span', '−1')),
          h('p', 'Q1 split span numerical stem.'),
        ),
        h('div', { id: 'q2' },
          h('div', h('span', 'Integer')),
          h('p', 'Q2 bare integer stem.'),
        ),
        h('div', { id: 'q3' },
          h('div', h('span', 'Match List')),
          h('p', 'Q3 match list stem.'),
        ),
      ));
    },
  });
  env.run(false, false, true, 3);
  const vis = env.visibleText();
  assert.match(vis, /Q1 split span numerical stem/);
  assert.doesNotMatch(vis, /Q2 bare integer stem/);
  assert.doesNotMatch(vis, /Q3 match list stem/);
});

test('4. "integer" and "numerical" inside Q1 stem do not confuse badge matching or truncate Q1', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        mcqCard(h, 1, 'JEE Main 2025 (Online) 22nd January Evening Shift',
          'Find the smallest positive integer numerical value of k such that the sum converges.', 'A', 'Because k=2 is the positive integer.'),
        mcqCard(h, 2, 'JEE Main 2024 (Online) 9th April Evening Shift', 'Second unrelated question.', 'B', 'Exp 2'),
      ));
    },
  });
  env.run(false, true, true, 4);
  const vis = env.visibleText();
  assert.match(vis, /smallest positive integer numerical value/);
  assert.doesNotMatch(vis, /Second unrelated question/);
});

test('5. Flat-sibling DOM (no per-question wrapper divs) isolates strictly Q1', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('h1', 'Electrostatics'),
        examGoalPromo(h),
        h('div', { class: 'hdr' }, 'JEE Main 2025 (Online) 23rd Jan Morning'),
        h('div', { class: 'bdg' }, 'MCQ (Single Correct Answer)+4−1'),
        h('p', 'Q1 flat stem about Gauss law.'),
        h('div', 'A. E/2  B. E  C. 2E  D. 0'),
        h('h2', 'Explanation'),
        h('p', 'Q1 flat explanation.'),
        h('div', 'Free chapter test'),
        h('div', { class: 'hdr' }, 'JEE Main 2024 (Online) 5th Apr Morning'),
        h('div', { class: 'bdg' }, 'MCQ (Single Correct Answer)+4−1'),
        h('p', 'Q2 flat stem should be hidden.'),
      ));
    },
  });
  env.run(false, true, true, 5);
  const last = env.readyEvents.at(-1);
  assert.equal(last.isolated, true);
  const vis = env.visibleText();
  assert.match(vis, /Q1 flat stem about Gauss law/);
  assert.match(vis, /A\. E\/2/);
  assert.doesNotMatch(vis, /Q1 flat explanation/);
  assert.doesNotMatch(vis, /Q2 flat stem should be hidden/);
  assert.doesNotMatch(vis, /Free chapter test/);
  assert.doesNotMatch(vis, /Electrostatics/);
});

test('6. Tiny header wrapper (< 80 chars) does not fall back to document.body', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('div', { id: 'wrap' },
        h('div', { class: 'tiny-hdr' }, h('span', 'Integer')),
        h('p', 'Tiny header Q1 body text.'),
        h('div', { class: 'tiny-hdr2' }, h('span', 'Integer')),
        h('p', 'Tiny header Q2 leak text.'),
      ));
    },
  });
  env.run(false, false, true, 6);
  const vis = env.visibleText();
  assert.match(vis, /Tiny header Q1 body text/);
  assert.doesNotMatch(vis, /Tiny header Q2 leak text/);
});

test('7. Top ExamGOAL promo wrapped inside Q1 parent container is stripped while Q1 stays', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('section', { id: 'top-bundle' },
          examGoalPromo(h),
          mcqCard(h, 1, 'JEE Main 2025 (Online) 22nd Jan', 'Q1 inside bundle.', 'A', 'Exp1'),
        ),
        mcqCard(h, 2, 'JEE Main 2024 (Online) 1st Feb', 'Q2 outside bundle.', 'B', 'Exp2'),
      ));
    },
  });
  env.run(false, true, true, 7);
  const vis = env.visibleText();
  assert.match(vis, /Q1 inside bundle/);
  assert.doesNotMatch(vis, /Ultimate Online Test Series/);
  assert.doesNotMatch(vis, /Q2 outside bundle/);
});

test('8. Late Next.js hydration (appending Q2–Q4 & stripping className) triggers MutationObserver re-hide', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main', { id: 'main' },
        mcqCard(h, 1, 'JEE Main 2025 (Online) 22nd Jan', 'Q1 hydrated stem.', 'C', 'Exp1'),
      ));
    },
  });
  env.run(false, true, true, 8);
  assert.equal(env.readyEvents.at(-1).isolated, true);
  // Simulate Next.js hydration appending Q2 & Q3 and clobbering className
  const main = env.doc.getElementById('main');
  const q2 = mcqCard(env.h, 2, 'JEE Main 2024 (Online) 2nd Apr', 'Hydrated Q2 sneaked in!', 'A', 'Exp2');
  const q3 = mcqCard(env.h, 3, 'JEE Main 2024 (Online) 3rd Apr', 'Hydrated Q3 sneaked in!', 'B', 'Exp3');
  main.appendChild(q2);
  main.appendChild(q3);
  env.advanceTimers(100);
  assert.doesNotMatch(env.visibleText(), /Hydrated Q2/);
  assert.doesNotMatch(env.visibleText(), /Hydrated Q3/);
  // Now simulate React resetting q2.className
  q2.className = 'question-card';
  q2.removeAttribute('data-np-hide');
  env.advanceTimers(100);
  assert.doesNotMatch(env.visibleText(), /Hydrated Q2/);
  assert.match(env.visibleText(), /Q1 hydrated stem/);
});

test('9. Related-question links (/past-years/jee/question/other) are cut off cleanly', () => {
  const env = createEnv({
    pathname: '/past-years/jee/question/current-abc',
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        mcqCard(h, 1, 'JEE Main 2025 (Online) 22nd Jan', 'Only this current Q1.', 'D', 'Exp1'),
        h('div', { id: 'related' },
          h('h3', 'Related'),
          h('a', { href: '/past-years/jee/question/other-xyz' }, 'Another related question'),
        ),
      ));
    },
  });
  env.run(false, true, true, 9);
  const vis = env.visibleText();
  assert.match(vis, /Only this current Q1/);
  assert.doesNotMatch(vis, /Another related question/);
});

test('10. Second Explanation heading without Q2 badge trims before Q2 explanation', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', 'JEE Main 2025 (Online) 22nd Jan'),
        h('div', 'Numerical+4−1'),
        h('p', 'Q1 stem text here.'),
        h('h2', 'Explanation'),
        h('p', 'Q1 explanation.'),
        h('h2', 'Explanation'),
        h('p', 'Q2 leaked explanation without badge.'),
      ));
    },
  });
  env.run(true, false, false, 10);
  const vis = env.visibleText();
  assert.match(vis, /Q1 explanation/);
  assert.doesNotMatch(vis, /Q2 leaked explanation/);
});

test('11. Cloudflare challenge page stays hidden and reports challenge=true', () => {
  const env = createEnv({
    title: 'Just a moment...',
    buildBody: (h, doc) => {
      doc.body.appendChild(h('div', { id: 'cf-browser-verification' }, 'Checking your browser...'));
    },
  });
  env.run(false, true, true, 11);
  const last = env.readyEvents.at(-1);
  assert.equal(last.isolated, false);
  assert.equal(last.challenge, true);
  assert.equal(env.doc.documentElement.classList.contains('nitepad-exam-pending'), true);
});

test('12. Empty/skeleton page never falls back to revealing document.body', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('div', 'Loading skeleton without any question yet...'));
    },
  });
  env.run(false, true, true, 12);
  const last = env.readyEvents.at(-1);
  assert.equal(last.isolated, false);
  assert.equal(last.pending, true);
  assert.equal(env.visibleText(), '');
});

test('13. Anti-automation lock blocks copy/contextmenu/Ctrl+C and scrubs spoiler text after 800ms', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        mcqCard(h, 1, 'JEE Main 2025 (Online) 22nd Jan', 'Protected stem.', 'B', 'TOP_SECRET_SOLUTION_TEXT'),
      ));
    },
  });
  env.run(false, true, true, 13);
  const copyAllowed = env.doc.dispatchEvent({ type: 'copy' });
  const ctxAllowed = env.doc.dispatchEvent({ type: 'contextmenu' });
  const keyAllowed = env.doc.dispatchEvent({ type: 'keydown', key: 'c', ctrlKey: true });
  assert.equal(copyAllowed, false);
  assert.equal(ctxAllowed, false);
  assert.equal(keyAllowed, false);
  assert.ok(env.secEvents.length >= 1);
  // After 800ms delay, spoiler text is scrubbed from DOM so scrapers cannot dump it
  env.advanceTimers(900);
  assert.equal(env.doc.getElementById('exp-box-1').textContent.includes('TOP_SECRET_SOLUTION_TEXT'), false);
  assert.match(env.visibleText(), /Protected stem/);
});

test('14. SOLUTIONS mode (reveal=true) expands details/buttons, reveals explanation, hides Q2 & stale prompt', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q1' },
          h('div', 'JEE Main 2025 (Online) 28th Jan'),
          h('div', 'Numerical+4−1'),
          h('p', 'Solve for x.'),
          h('div', { id: 'stale' }, 'Your answer—'),
          h('button', { id: 'btn-show' }, 'Show Explanation'),
          h('div', { id: 'hidden-wrap', class: 'hidden', 'aria-hidden': 'true' },
            h('div', { id: 'exp' }, h('h2', 'Explanation'), h('p', 'x equals 42.')),
          ),
          h('details', { id: 'det' }, h('summary', 'Hint'), h('p', 'Divide by 2.')),
        ),
        mcqCard(h, 2, 'JEE Main 2024 (Online) 1st Feb', 'Q2 must remain hidden in solutions.', 'A', 'Q2 exp'),
      ));
    },
  });
  env.run(true, false, false, 14);
  assert.equal(env.doc.getElementById('btn-show').clicks, 1);
  assert.equal(env.doc.getElementById('det').open, true);
  assert.equal(env.doc.getElementById('hidden-wrap').classList.contains('hidden'), false);
  const vis = env.visibleText();
  assert.match(vis, /Solve for x/);
  assert.match(vis, /x equals 42/);
  assert.match(vis, /28th Jan/); // hideMeta=false in solutions
  assert.doesNotMatch(vis, /Your answer—/);
  assert.doesNotMatch(vis, /Q2 must remain hidden/);
  // Re-running does not double-click toggle button
  env.run(true, false, false, 14);
  assert.equal(env.doc.getElementById('btn-show').clicks, 1);
});

test('15. Single-question page (no Q2) still isolates cleanly & preserves "1" inside KaTeX/options', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('h1', 'Matrices'),
        examGoalPromo(h),
        h('div', { id: 'only-q' },
          h('span', { id: 'qnum' }, '1'),
          h('div', 'JEE Main 2026 (Online) 21st Jan'),
          h('div', 'Numerical+4−1'),
          h('p', 'Evaluate determinant of ', h('span', { class: 'katex', id: 'kx1' }, '1'), ' plus 1.'),
          h('div', h('h2', 'Answer'), h('p', '2')),
        ),
      ));
    },
  });
  env.run(false, true, true, 15);
  assert.equal(env.readyEvents.at(-1).isolated, true);
  assert.equal(env.isNodeHidden(env.doc.getElementById('qnum')), true);
  assert.equal(env.isNodeHidden(env.doc.getElementById('kx1')), false);
  const vis = env.visibleText();
  assert.match(vis, /Evaluate determinant of 1 plus 1/);
  assert.doesNotMatch(vis, /Ultimate Online Test Series/);
});

test('16. Breadcrumb chip saying "Numerical" before paired Q1 is skipped in favor of paired Q1', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { class: 'crumb' }, h('span', 'Numerical')),
        h('div', { id: 'real-q1' },
          h('div', 'JEE Main 2025 (Online) 28th Jan'),
          h('div', 'Numerical+4−1'),
          h('p', 'Real Q1 stem after breadcrumb.'),
        ),
        h('div', { id: 'real-q2' },
          h('div', 'JEE Main 2025 (Online) 24th Jan'),
          h('div', 'Numerical+4−1'),
          h('p', 'Real Q2 stem hidden.'),
        ),
      ));
    },
  });
  env.run(false, true, true, 16);
  const vis = env.visibleText();
  assert.match(vis, /Real Q1 stem after breadcrumb/);
  assert.doesNotMatch(vis, /Real Q2 stem hidden/);
});

test('17. Semantic <header> & <a> anchors inside card stay visible while site header/nav are hidden', () => {
  const env = createEnv({
    pathname: '/past-years/jee/question/sample-slug-abcdefghijkl',
    buildBody: (h, doc) => {
      doc.body.appendChild(h('header', { id: 'site-hdr' }, h('a', { href: '/' }, 'ExamSIDE Home')));
      doc.body.appendChild(h('div', { id: '__next' },
        h('header', { id: 'next-hdr' }, 'Top Nav Banner'),
        h('main',
          h('article', { id: 'q1' },
            h('header', { id: 'card-hdr' },
              h('a', { id: 'shift-a', href: '/past-years/jee/question/sample-slug-abcdefghijkl' }, 'JEE Main 2025 (Online) 22nd Jan Evening Shift'),
              h('small', { id: 'badge-s' }, 'MCQ (Single Correct Answer) +4 / -1 Easy'),
            ),
            h('p', 'Which molecule is strictly linear in geometry?'),
          ),
          h('article', { id: 'q2' },
            h('header', h('a', { href: '/past-years/jee/question/other-slug-zzzzzzzzzzzz' }, 'JEE Main 2024 1st Feb'), h('small', 'Single Correct MCQ +4 -1')),
            h('p', 'Hidden Q2 inside article header.'),
          ),
        ),
        h('footer', { id: 'site-ftr' }, 'Copyright ExamSIDE'),
      ));
    },
  });
  const ret = JSON.parse(env.run(false, false, true, 17));
  assert.equal(ret.isolated, true);
  assert.equal(env.isNodeHidden(env.doc.getElementById('site-hdr')), true);
  assert.equal(env.isNodeHidden(env.doc.getElementById('next-hdr')), true);
  assert.equal(env.isNodeHidden(env.doc.getElementById('card-hdr')), false);
  const css = env.doc.getElementById('nitepad-mock-exam-style').textContent;
  assert.match(css, /body > header, body > footer/);
  assert.match(css, /\.nitepad-mock-card a \{ pointer-events: none !important; \}/);
  assert.match(css, /html\.nitepad-exam-pending body \{ opacity: 0 !important;/);
  const vis = env.visibleText();
  assert.match(vis, /Which molecule is strictly linear/);
  assert.match(vis, /MCQ \(Single Correct Answer\)/);
  assert.doesNotMatch(vis, /Hidden Q2 inside article header/);
  assert.doesNotMatch(vis, /ExamSIDE Home/);
});

test('18. Wide badge/meta variants & inline badge concatenated on meta element', () => {
  const cases = [
    ['Asked in JEE (Main) 2025 - 24 Jan', 'Single Correct Choice +4/-1 Moderate'],
    ['2024 JEE Advanced Paper 1', 'Multi Correct MCQ (+4, -2) Tough'],
    ['Q1. IIT-JEE 2011', 'Single Digit Integer Type (+4/0) PYQ'],
    ['JEE Main 2025 (Online) 22nd Jan Evening Shift | MCQ (Single Correct Answer) +4 -1 Easy', null],
  ];
  for (let idx = 0; idx < cases.length; idx++) {
    const [meta, badge] = cases[idx];
    const env = createEnv({
      buildBody: (h, doc) => {
        doc.body.appendChild(h('main',
          h('div', { id: 'q1' },
            h('div', meta),
            ...(badge ? [h('div', badge)] : []),
            h('p', `Stem for variant ${idx} with enough text.`),
          ),
          h('div', { id: 'q2' },
            h('div', 'JEE Main 2023 10th Apr'),
            h('div', 'Numerical +4 -1'),
            h('p', `Leak for variant ${idx}.`),
          ),
        ));
      },
    });
    const payload = JSON.parse(env.run(false, false, true, 180 + idx));
    assert.equal(payload.isolated, true, `variant ${idx} failed: ${payload.reason}`);
    assert.ok(payload.badge.length > 0, `variant ${idx} missing badge`);
    assert.doesNotMatch(env.visibleText(), new RegExp(`Leak for variant ${idx}`));
  }
});

test('19. Hidden CSS responsive duplicate (getComputedStyle display:none) is skipped in anchor scan', () => {
  const env = createEnv({
    getComputedStyle: (el) => ({ display: el.classList.contains('desktop-only') ? 'none' : 'block' }),
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q1' },
          h('div', { class: 'mobile-only' }, h('span', 'JEE Main 2025 22nd Jan'), h('span', 'Numerical +4 -1')),
          h('p', 'Compute the equilibrium constant Kc at 298 K.'),
          h('div', { class: 'desktop-only' }, h('span', 'JEE Main 2025 22nd Jan'), h('span', 'Numerical +4 -1')),
        ),
      ));
    },
  });
  const payload = JSON.parse(env.run(false, false, true, 19));
  assert.equal(payload.isolated, true);
  assert.match(env.visibleText(), /equilibrium constant Kc/);
});

test('20. Adjacent same-type responsive duplicates merge without merging Q1 and Q2', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q1' },
          h('div', { class: 'hdr' },
            h('span', { class: 'sm-meta' }, 'JEE Main 2025 22nd Jan'),
            h('span', { class: 'lg-meta' }, 'JEE Main 2025 (Online) 22nd Jan Shift 1'),
            h('span', 'MCQ (Single Correct Answer) +4 -1'),
          ),
          h('p', 'Q1 unique stem with responsive duplicate meta.'),
        ),
        h('div', { id: 'q2' },
          h('div', { class: 'hdr' }, h('span', 'JEE Main 2024 8th Apr'), h('span', 'Numerical +4 -1')),
          h('p', 'Q2 must remain hidden.'),
        ),
      ));
    },
  });
  const payload = JSON.parse(env.run(false, false, true, 20));
  assert.equal(payload.isolated, true);
  assert.match(env.visibleText(), /Q1 unique stem/);
  assert.doesNotMatch(env.visibleText(), /Q2 must remain hidden/);
});

test('21. Unpaired m0 absorbs complementary marker separated by a wide toolbar', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q1' },
          h('div', 'JEE Main 2025 22nd Jan'),
          h('span', 'Bookmark'),
          h('span', 'Share'),
          h('span', 'Report'),
          h('span', 'Note'),
          h('span', 'Timer'),
          h('span', 'Tag'),
          h('div', 'Numerical +4 -1'),
          h('p', 'Q1 body stays intact after wide toolbar.'),
        ),
      ));
    },
  });
  const payload = JSON.parse(env.run(false, false, true, 21));
  assert.equal(payload.isolated, true);
  assert.match(env.visibleText(), /Q1 body stays intact/);
  assert.match(payload.badge, /Numerical/);
});

test('22. Pre-stem soft stop inside Q1 header is hidden in place & same-Q canonical link is ignored', () => {
  const env = createEnv({
    pathname: '/past-years/jee/question/old-slug-fhm7hpl8kq1snuk9',
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q1' },
          h('div', 'JEE Main 2025 22nd Jan'),
          h('a', { id: 'hdr-test', href: '/test?n=25&from=header' }, 'Practice'),
          h('div', 'MCQ (Single Correct Answer) +4 -1'),
          h('a', { id: 'hdr-canon', href: '/past-years/jee/question/new-canonical-slug-fhm7hpl8kq1snuk9' }, 'Permalink'),
          h('p', 'Real Q1 stem right after header soft stops.'),
        ),
        h('a', { id: 'next-q', href: '/past-years/jee/question/other-question-1111222233334444' }, 'Next Question'),
      ));
    },
  });
  const payload = JSON.parse(env.run(false, false, true, 22));
  assert.equal(payload.isolated, true);
  assert.equal(env.isNodeHidden(env.doc.getElementById('hdr-test')), true);
  assert.equal(env.isNodeHidden(env.doc.getElementById('next-q')), true);
  assert.match(env.visibleText(), /Real Q1 stem right after header soft stops/);
});

test('23. Script/style/noscript/svg/template text is excluded from normText and visible count', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q1' },
          h('script', 'window.__NEXT_DATA__ = "Free chapter test Ultimate Online Test Series";'),
          h('style', '.x { content: "JEE Main 2024"; }'),
          h('svg', h('text', '100px')),
          h('div', 'JEE Main 2025 22nd Jan'),
          h('div', 'Numerical +4 -1'),
          h('p', 'Real stem unaffected by inline script JSON.'),
        ),
      ));
    },
  });
  const payload = JSON.parse(env.run(false, false, true, 23));
  assert.equal(payload.isolated, true);
  assert.match(env.visibleText(), /Real stem unaffected by inline script JSON/);
});

test('24. readyState === "loading" returns pending dom_loading and recovers when interactive', () => {
  const env = createEnv({
    readyState: 'loading',
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', h('div', 'JEE Main 2025 22nd Jan'), h('div', 'Numerical +4 -1'), h('p', 'Loaded stem content here.')),
      ));
    },
  });
  const p1 = JSON.parse(env.run(false, false, true, 24));
  assert.equal(p1.isolated, false);
  assert.equal(p1.pending, true);
  assert.equal(p1.reason, 'dom_loading');
  assert.equal(env.doc.documentElement.classList.contains('nitepad-exam-pending'), true);

  env.doc.readyState = 'interactive';
  const p2 = JSON.parse(env.run(false, false, true, 24));
  assert.equal(p2.isolated, true);
  assert.match(env.visibleText(), /Loaded stem content here/);
});

test('25. Tier 3 anchorless <article> fallback reveals 1 question & trims/fails closed on multi-question', () => {
  const single = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('div', { id: '__next' },
        h('nav', 'Site nav'),
        h('article', { id: 'art1' },
          h('p', 'An unanchored question whose exam header text was redesigned completely.'),
          h('button', { 'data-option': 'A' }, 'A First'),
          h('button', { 'data-option': 'B' }, 'B Second'),
          h('div', h('h2', 'Explanation'), h('p', 'Hidden secret solution.')),
          h('div', h('h3', 'Similar questions'), h('p', 'Other problem')),
        ),
      ));
    },
  });
  const ps = JSON.parse(single.run(false, false, true, 25));
  assert.equal(ps.isolated, true);
  assert.equal(ps.tier, 3);
  assert.equal(ps.reason, 'anchorless_article');
  const vis = single.visibleText();
  assert.match(vis, /unanchored question/);
  assert.doesNotMatch(vis, /Hidden secret solution/);
  assert.doesNotMatch(vis, /Similar questions/);

  const multi = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('p', 'Question one with enough length to qualify as a real physics stem.'),
        h('button', { 'data-option': 'A' }, 'A Q1-A'),
        h('button', { 'data-option': 'B' }, 'B Q1-B'),
        h('p', 'Question two with its own options.'),
        h('button', { 'data-option': 'A' }, 'A Q2-A'),
        h('button', { 'data-option': 'B' }, 'B Q2-B'),
      ));
    },
  });
  const pm = JSON.parse(multi.run(false, false, true, 26));
  // Either cleanly trimmed before Q2-A or failed closed as multi_unanchored — Q2-A/Q2-B must NEVER be visible.
  assert.doesNotMatch(multi.visibleText(), /Q2-A/);
  if (pm.isolated) assert.match(multi.visibleText(), /Q1-A/);
  else assert.equal(pm.reason, 'multi_unanchored');
});

test('26. Direct JSON return matches bridge payload & failed passes are never suppressed', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('div', { class: 'skeleton' }, 'Loading...'));
    },
  });
  const r1 = JSON.parse(env.run(false, false, true, 27));
  const r2 = JSON.parse(env.run(false, false, true, 27));
  assert.equal(r1.isolated, false);
  assert.equal(r1.reason, 'no_anchors');
  assert.equal(r2.reason, 'no_anchors');
  assert.equal(env.readyEvents.length, 2, 'Failed passes must not suppress bridge emission');
  assert.deepEqual(env.readyEvents[1], r2);
});

test('27. empty_card guard fails closed on <5 visible chars and succeeds with media', () => {
  const emptyEnv = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div',
          h('div', 'JEE Main 2025 22nd Jan'),
          h('div', 'Hi'),
        ),
      ));
    },
  });
  const pe = JSON.parse(emptyEnv.run(false, true, true, 28));
  assert.equal(pe.isolated, false);
  assert.ok(pe.reason === 'empty_card' || pe.reason === 'no_card');

  const imgEnv = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div',
          h('div', 'JEE Main 2025 22nd Jan'),
          h('img', { src: 'https://cdn.examgoal.net/q.png', alt: 'diagram' }),
        ),
      ));
    },
  });
  const pi = JSON.parse(imgEnv.run(false, true, true, 29));
  assert.equal(pi.isolated, true);
});

test('28. promoLinks climb stops at <500 chars and h2/h3 without swallowing Q1 stem', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q1' },
          h('div', 'JEE Main 2025 22nd Jan'),
          h('div', 'Numerical +4 -1'),
          h('div', { id: 'body-wrap' },
            h('p', 'Calculate the dipole moment of the symmetric molecule shown above in Debye.'),
            h('span', { id: 'promo-chip' }, h('a', { href: 'https://room.examgoal.com/try' }, 'Try ExamGOAL')),
          ),
        ),
      ));
    },
  });
  const payload = JSON.parse(env.run(false, false, true, 30));
  assert.equal(payload.isolated, true);
  assert.equal(env.isNodeHidden(env.doc.getElementById('promo-chip')), true);
  assert.match(env.visibleText(), /Calculate the dipole moment/);
});

test('29. Unpaired Q1 meta with unknown badge text is still picked over paired Q2 (never leaks Q2)', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q1' },
          h('div', 'JEE Main 2025 (Online) 22nd Jan'),
          h('div', 'Novel Format Beta'),
          h('p', 'Q1 stem with unrecognized badge text must win over Q2.'),
        ),
        h('div', { id: 'q2' },
          h('div', 'JEE Main 2023 10th Apr'),
          h('div', 'Numerical +4 -1'),
          h('p', 'Q2 must stay completely hidden.'),
        ),
      ));
    },
  });
  const payload = JSON.parse(env.run(false, false, true, 31));
  assert.equal(payload.isolated, true);
  assert.match(env.visibleText(), /Q1 stem with unrecognized badge/);
  assert.doesNotMatch(env.visibleText(), /Q2 must stay completely hidden/);
});

test('30. Live test hides Check Answer, solution controls, details, action buttons, and non-heading answers; reveal restores them', () => {
  const build = (h, doc) => {
    doc.body.appendChild(h('main',
      h('div', { id: 'q-1', class: 'question-card' },
        h('div', 'JEE Main 2025 (Online) 22nd Jan'),
        h('div', 'MCQ (Single Correct Answer)+4−1'),
        h('p', { id: 'stem-p' }, 'Which compound has zero dipole moment? ', h('a', { id: 'fig-link', href: '#fig' }, 'Fig. 1'), h('button', { id: 'inline-chk' }, 'Check Answer')),
        h('div', { class: 'options' },
          h('button', { id: 'oA', 'data-option': 'A' }, 'A NH3'),
          h('button', { id: 'oB', 'data-option': 'B', 'data-correct': 'true' }, 'B BF3'),
          h('button', { id: 'oC', 'data-option': 'C' }, 'C H2O'),
          h('button', { id: 'oD', 'data-option': 'D' }, 'D SO2'),
        ),
        h('div', { id: 'action-row' },
          h('button', { id: 'btn-check' }, 'Check Answer'),
          h('button', { id: 'btn-check2' }, 'Check'),
          h('button', { id: 'btn-show' }, 'Show Answer'),
          h('div', { id: 'btn-role', role: 'button' }, 'View Solution'),
          h('a', { id: 'lnk-sol', href: '#sol' }, 'Show Explanation'),
          h('button', { id: 'btn-bm', 'aria-label': 'Bookmark question' }, h('svg', '★')),
          h('button', { id: 'btn-icon' }, h('svg', '⋮')),
          h('button', { id: 'btn-rep' }, 'Report Error'),
          h('button', { id: 'btn-custom' }, 'See Key'),
        ),
        h('div', { id: 'bare-check' }, 'Check Answer'),
        h('span', { id: 'stat-chip' }, 'Accuracy: 64%'),
        h('div', { id: 'nonhead-ans' }, h('div', 'Answer'), h('p', 'B')),
        h('p', { id: 'inline-ans' }, 'Correct Answer: B'),
        h('details', { id: 'det-sol', open: true },
          h('summary', { id: 'sum-sol' }, 'Solution'),
          h('p', 'BF3 is trigonal planar.'),
        ),
      ),
    ));
  };
  const live = createEnv({ buildBody: build });
  live.doc.getElementById('det-sol').open = true;
  const pLive = JSON.parse(live.run(false, true, true, 40, true));
  assert.equal(pLive.isolated, true);
  assert.deepEqual(pLive.boundOptions, ['A', 'B', 'C', 'D']);
  for (const id of ['inline-chk', 'btn-check', 'btn-check2', 'btn-show', 'btn-role', 'lnk-sol', 'btn-bm', 'btn-icon', 'btn-rep', 'btn-custom', 'action-row', 'bare-check', 'stat-chip', 'nonhead-ans', 'inline-ans', 'det-sol']) {
    assert.equal(live.isNodeHidden(live.doc.getElementById(id)), true, `Expected #${id} hidden in live test`);
  }
  assert.equal(live.doc.getElementById('det-sol').open, false);
  // Stem paragraph & inline figure link & all 4 options must stay visible
  assert.equal(live.isNodeHidden(live.doc.getElementById('stem-p')), false);
  assert.equal(live.isNodeHidden(live.doc.getElementById('fig-link')), false);
  for (const id of ['oA', 'oB', 'oC', 'oD']) assert.equal(live.isNodeHidden(live.doc.getElementById(id)), false);
  const vis = live.visibleText();
  assert.match(vis, /Which compound has zero dipole moment/);
  assert.doesNotMatch(vis, /Check Answer|Show Answer|View Solution|Bookmark|Report|Accuracy|Correct Answer:|trigonal planar|See Key/i);

  // In reveal mode (Solutions), details open & expand buttons get clicked, options are not bound inline
  const rev = createEnv({ buildBody: build });
  const pRev = JSON.parse(rev.run(true, false, false, 41, false));
  assert.equal(pRev.isolated, true);
  assert.deepEqual(pRev.boundOptions, []);
  assert.equal(rev.doc.getElementById('det-sol').open, true);
  assert.equal(rev.isNodeHidden(rev.doc.getElementById('det-sol')), false);
  assert.equal(rev.doc.getElementById('btn-show').clicks, 1);
  assert.equal(rev.doc.getElementById('btn-role').clicks, 1);
  assert.equal(rev.doc.getElementById('oB').getAttribute('data-np-opt'), null);
});

test('31. Inline option tap blocks ExamSIDE handlers, fires onOptionToggle, preserves radio labels, and syncs selection/accent', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q-1', class: 'question-card' },
          h('div', 'JEE Main 2025 23rd Jan'),
          h('div', 'MCQ (Single Correct Answer)+4−1'),
          h('p', 'Select the noble gas from the options listed below.'),
          h('form', { id: 'opt-form' },
            h('label', { id: 'lbl-A' }, h('input', { id: 'r-A', type: 'radio', value: 'A' }), 'A Oxygen'),
            h('label', { id: 'lbl-B', 'data-correct': 'true', 'data-state': 'checked' }, h('input', { id: 'r-B', type: 'radio', value: 'B' }), 'B Argon'),
            h('label', { id: 'lbl-C' }, h('input', { id: 'r-C', type: 'radio', value: 'C' }), 'C Nitrogen'),
            h('label', { id: 'lbl-D' }, h('input', { id: 'r-D', type: 'radio', value: 'D' }), 'D Chlorine'),
          ),
        ),
      ));
    },
  });
  let siteClicked = 0;
  env.doc.addEventListener('click', () => { siteClicked++; }, false);
  const payload = JSON.parse(env.run(false, true, true, 50, true));
  assert.equal(payload.isolated, true);
  assert.deepEqual(payload.boundOptions, ['A', 'B', 'C', 'D']);
  // Radio inputs themselves are hidden, but form & labels remain visible and bound
  assert.equal(env.isNodeHidden(env.doc.getElementById('opt-form')), false);
  assert.equal(env.isNodeHidden(env.doc.getElementById('r-A')), true);
  assert.equal(env.isNodeHidden(env.doc.getElementById('lbl-B')), false);
  assert.equal(env.doc.getElementById('lbl-B').getAttribute('data-np-opt'), 'B');
  assert.equal(env.doc.getElementById('lbl-B').getAttribute('data-correct'), null);
  assert.equal(env.doc.getElementById('lbl-B').getAttribute('data-state'), null);

  // Clicking option B (even on inner radio target) invokes NitepadMock.onOptionToggle & blocks ExamSIDE bubble listener
  const clickEv = { type: 'click', target: env.doc.getElementById('r-B') };
  assert.equal(env.doc.dispatchEvent(clickEv), false);
  assert.equal(clickEv.stopped, true);
  assert.equal(siteClicked, 0);
  assert.deepEqual(env.optionToggles, [{ letter: 'B', seq: 50 }]);

  // Syncing selection sets data-np-selected and CSS accent variables; persists across same-seq re-apply
  env.win.__npSetSelected(['B'], '#059669');
  assert.equal(env.doc.getElementById('lbl-B').getAttribute('data-np-selected'), '1');
  assert.equal(env.doc.getElementById('lbl-A').getAttribute('data-np-selected'), null);
  assert.equal(env.doc.documentElement.style._vars['--np-opt-sel-border'], '#059669');
  assert.equal(env.doc.documentElement.style._vars['--np-opt-sel-bg'], 'rgba(5,150,105,0.13)');

  env.run(false, false, true, 50, true);
  assert.equal(env.doc.getElementById('lbl-B').getAttribute('data-np-selected'), '1');

  // New seq clears previous selection & null accent clears custom CSS vars (for night invert)
  env.run(false, true, true, 51, true);
  assert.equal(env.doc.getElementById('lbl-B').getAttribute('data-np-selected'), null);
  env.win.__npSetSelected(['C'], null);
  assert.equal(env.doc.getElementById('lbl-C').getAttribute('data-np-selected'), '1');
  assert.equal(env.doc.documentElement.style._vars['--np-opt-sel-border'], undefined);
});

test('32. Plain nested div options, 2x2 grid, Match List ordering, stray click blocking, and keyboard Enter/Space', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q-1', class: 'question-card' },
          h('div', 'JEE Main 2025 24th Jan'),
          h('div', 'Match the List MCQ+4−1'),
          h('p', 'Match List I with List II and pick the correct code.'),
          h('div', { id: 'list-i' },
            h('div', { id: 'li-A' }, h('span', 'A'), h('span', 'First prompt')),
            h('div', { id: 'li-B' }, h('span', 'B'), h('span', 'Second prompt')),
            h('div', { id: 'li-C' }, h('span', 'C'), h('span', 'Third prompt')),
            h('div', { id: 'li-D' }, h('span', 'D'), h('span', 'Fourth prompt')),
          ),
          h('div', { id: 'grid-2x2' },
            h('div', { class: 'row' },
              h('div', { id: 'g-A' }, h('div', { class: 'flex' }, h('div', { class: 'badge' }, 'A'), h('span', { id: 'g-A-txt' }, 'A-II, B-I'))),
              h('div', { id: 'g-B' }, h('div', { class: 'flex' }, h('div', { class: 'badge' }, 'B'), h('span', 'A-I, B-II'))),
            ),
            h('div', { class: 'row' },
              h('div', { id: 'g-C' }, h('div', { class: 'flex' }, h('div', { class: 'badge' }, 'C'), h('span', 'A-III, B-IV'))),
              h('div', { id: 'g-D' }, h('div', { class: 'flex' }, h('div', { class: 'badge' }, 'D'), h('span', 'A-IV, B-III'))),
            ),
          ),
          h('div', { id: 'stray-div' }, 'Random ExamSIDE wrapper'),
        ),
      ));
    },
  });
  let siteClicked = 0;
  env.doc.addEventListener('click', () => { siteClicked++; }, false);
  const payload = JSON.parse(env.run(false, true, true, 60, true));
  assert.equal(payload.isolated, true);
  assert.deepEqual(payload.boundOptions, ['A', 'B', 'C', 'D']);
  // Last matching A-D group (the 2x2 answer options) wins over the earlier List I prompt
  assert.equal(env.doc.getElementById('li-A').getAttribute('data-np-opt'), null);
  assert.equal(env.doc.getElementById('g-A').getAttribute('data-np-opt'), 'A');
  assert.equal(env.doc.getElementById('g-D').getAttribute('data-np-opt'), 'D');
  assert.equal(env.doc.getElementById('g-A').getAttribute('tabindex'), '0');

  // Clicking nested span inside g-A toggles A; clicking stray div is blocked with no toggle
  env.doc.dispatchEvent({ type: 'click', target: env.doc.getElementById('g-A-txt') });
  assert.deepEqual(env.optionToggles, [{ letter: 'A', seq: 60 }]);
  const strayEv = { type: 'click', target: env.doc.getElementById('stray-div') };
  assert.equal(env.doc.dispatchEvent(strayEv), false);
  assert.equal(strayEv.stopped, true);
  assert.equal(siteClicked, 0);
  assert.equal(env.optionToggles.length, 1);

  // Keyboard Enter on g-D toggles D
  const keyEv = { type: 'keydown', key: 'Enter', target: env.doc.getElementById('g-D') };
  assert.equal(env.doc.dispatchEvent(keyEv), false);
  assert.deepEqual(env.optionToggles, [{ letter: 'A', seq: 60 }, { letter: 'D', seq: 60 }]);
});

test('33. Fallback when <4 options bind and Numerical badge guard skips (A)-(D) statement lists', () => {
  const partial = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q-1' },
          h('div', 'JEE Main 2025 25th Jan'),
          h('div', 'MCQ (Single Correct Answer)+4−1'),
          h('p', 'All four options are inside a single figure below.'),
          h('img', { src: 'https://cdn.examside.com/q.png' }),
          h('button', { id: 'only-A', 'data-option': 'A' }, 'A First'),
          h('button', { id: 'only-B', 'data-option': 'B' }, 'B Second'),
        ),
      ));
    },
  });
  const pPart = JSON.parse(partial.run(false, true, true, 70, true));
  assert.equal(pPart.isolated, true);
  assert.deepEqual(pPart.boundOptions, []);
  assert.equal(partial.doc.getElementById('only-A').getAttribute('data-np-opt'), null);
  assert.equal(partial.doc.getElementById('only-A').classList.contains('nitepad-exam-nolick'), true);
  assert.equal(partial.isNodeHidden(partial.doc.getElementById('only-A')), false);

  // Numerical question listing (A)-(D) statements must NOT bind them as MCQ options
  const num = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q-1' },
          h('div', 'JEE Main 2025 26th Jan'),
          h('div', 'Numerical +4−1'),
          h('p', 'How many of the following statements are true?'),
          h('div', { id: 'stmts' },
            h('div', { id: 'st-A' }, '(A) Statement one'),
            h('div', { id: 'st-B' }, '(B) Statement two'),
            h('div', { id: 'st-C' }, '(C) Statement three'),
            h('div', { id: 'st-D' }, '(D) Statement four'),
          ),
          h('form', { id: 'num-form' },
            h('input', { type: 'number' }),
            h('button', { type: 'submit' }, 'Check Answer'),
          ),
        ),
      ));
    },
  });
  const pNum = JSON.parse(num.run(false, true, true, 71, true));
  assert.equal(pNum.isolated, true);
  assert.deepEqual(pNum.boundOptions, []);
  assert.equal(num.doc.getElementById('st-A').getAttribute('data-np-opt'), null);
  assert.equal(num.isNodeHidden(num.doc.getElementById('num-form')), true);
});

test('34. Optimistic single/multi MCQ toggle, Kotlin reconciliation, zero-reflow GPU CSS, and cached accent/DOM writes', () => {
  const buildMcq = (h, doc) => {
    doc.body.appendChild(h('main',
      h('div', { id: 'q-1', class: 'question-card' },
        h('div', 'JEE Main 2025 27th Jan'),
        h('div', 'MCQ (Single Correct Answer) +4−1'),
        h('p', 'Which value equals two plus two?'),
        h('div', { id: 'opts' },
          h('div', { id: 'o-A' }, h('span', { id: 'b-A' }, 'A'), h('span', 'Three')),
          h('div', { id: 'o-B' }, h('span', { id: 'b-B' }, 'B'), h('span', 'Four')),
          h('div', { id: 'o-C' }, h('span', { id: 'b-C' }, 'C'), h('span', 'Five')),
          h('div', { id: 'o-D' }, h('span', { id: 'b-D' }, 'D'), h('span', 'Six')),
        ),
      ),
    ));
  };

  // Single-MCQ optimistic toggle
  const single = createEnv({ buildBody: buildMcq });
  const ps = JSON.parse(single.run(false, true, true, 80, true, false));
  assert.deepEqual(ps.boundOptions, ['A', 'B', 'C', 'D']);
  assert.equal(single.doc.getElementById('b-A').getAttribute('data-np-badge'), '1');
  const styleText = single.doc.querySelectorAll('style').map((s) => s.textContent).join('\n');
  assert.ok(!styleText.includes('@keyframes npOptRip'), '520px ripple keyframes must be removed');
  assert.ok(!styleText.includes('filter: grayscale'), 'main-thread grayscale filter must be removed');
  assert.ok(styleText.includes('contain: layout style paint'));
  assert.ok(styleText.includes('prefers-reduced-motion: reduce'));
  assert.ok(styleText.includes('[data-np-opt]::before'));
  assert.ok(styleText.includes('[data-np-opt]::after'));
  assert.ok(styleText.includes('\\00d7'));

  // Press feedback sets data-np-pressed without preventDefault, and clears on >10px scroll/drag
  const oB = single.doc.getElementById('o-B');
  let rectReads = 0;
  oB.getBoundingClientRect = () => { rectReads++; return { left: 10, top: 20, width: 200, height: 50 }; };
  const pd = { type: 'pointerdown', target: oB, clientX: 60, clientY: 45 };
  single.doc.dispatchEvent(pd);
  assert.equal(pd.defaultPrevented, false);
  assert.equal(oB.getAttribute('data-np-pressed'), '1');
  single.doc.dispatchEvent({ type: 'pointermove', target: oB, clientX: 60, clientY: 62 });
  assert.equal(oB.getAttribute('data-np-pressed'), null);

  // Optimistic click immediately marks B selected with zero getBoundingClientRect / reflow pulse, then A replaces B
  single.doc.dispatchEvent({ type: 'click', target: oB, clientX: 60, clientY: 45 });
  assert.equal(oB.getAttribute('data-np-selected'), '1');
  assert.equal(oB.getAttribute('data-np-pulse'), null);
  assert.equal(rectReads, 0, 'option tap must not trigger getBoundingClientRect reflow');

  single.doc.dispatchEvent({ type: 'click', target: single.doc.getElementById('o-A'), clientX: 0, clientY: 0 });
  assert.equal(single.doc.getElementById('o-A').getAttribute('data-np-selected'), '1');
  assert.equal(oB.getAttribute('data-np-selected'), null);

  // Kotlin authoritative reconciliation overrides optimistic state, and accent CSS vars are cached
  let accentWrites = 0;
  const origSetProp = single.doc.documentElement.style.setProperty.bind(single.doc.documentElement.style);
  single.doc.documentElement.style.setProperty = (k, v) => { accentWrites++; origSetProp(k, v); };
  single.win.__npSetSelected(['B'], '#16a34a', []);
  assert.equal(oB.getAttribute('data-np-selected'), '1');
  assert.equal(single.doc.getElementById('o-A').getAttribute('data-np-selected'), null);
  assert.equal(single.doc.documentElement.style._vars['--np-opt-sel-border'], '#16a34a');
  const firstWrites = accentWrites;
  assert.ok(firstWrites > 0);
  // Repeating the same state & accent skips root style writes and option DOM writes
  let attrWrites = 0;
  const origSetAttr = oB.setAttribute.bind(oB);
  oB.setAttribute = (k, v) => { attrWrites++; origSetAttr(k, v); };
  single.win.__npSetSelected(['B'], '#16a34a', []);
  assert.equal(accentWrites, firstWrites, 'unchanged accentHex must not rewrite root CSS vars');
  assert.equal(attrWrites, 0, 'unchanged selection must not rewrite option attributes');

  // Multi-MCQ optimistic toggle retains multiple selections
  const multi = createEnv({ buildBody: buildMcq });
  multi.run(false, true, true, 81, true, true);
  multi.doc.dispatchEvent({ type: 'click', target: multi.doc.getElementById('o-A') });
  multi.doc.dispatchEvent({ type: 'click', target: multi.doc.getElementById('o-C') });
  assert.equal(multi.doc.getElementById('o-A').getAttribute('data-np-selected'), '1');
  assert.equal(multi.doc.getElementById('o-C').getAttribute('data-np-selected'), '1');
  multi.doc.dispatchEvent({ type: 'click', target: multi.doc.getElementById('o-A') });
  assert.equal(multi.doc.getElementById('o-A').getAttribute('data-np-selected'), null);
  assert.equal(multi.doc.getElementById('o-C').getAttribute('data-np-selected'), '1');
});

test('35. Option elimination button is text-free, toggles data-np-elim without selecting, clears on select, and does not duplicate', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q-1' },
          h('div', 'JEE Main 2025 28th Jan'),
          h('div', 'MCQ (Single Correct Answer) +4−1'),
          h('p', 'Pick the prime number from the choices below.'),
          h('div', { id: 'opts' },
            h('div', { id: 'o-A' }, h('span', 'A'), h('span', 'Four')),
            h('div', { id: 'o-B' }, h('span', 'B'), h('span', 'Six')),
            h('div', { id: 'o-C' }, h('span', 'C'), h('span', 'Seven')),
            h('div', { id: 'o-D' }, h('span', 'D'), h('span', 'Nine')),
          ),
        ),
      ));
    },
  });
  env.run(false, true, true, 90, true, false);
  const eBtns = env.doc.querySelectorAll('[data-np-elim-btn]');
  assert.equal(eBtns.length, 4);
  for (const b of eBtns) assert.equal(b.textContent, '');

  // Select A, then eliminate A -> clears selection and calls onOptionEliminate without extra onOptionToggle
  env.doc.dispatchEvent({ type: 'click', target: env.doc.getElementById('o-A') });
  assert.equal(env.doc.getElementById('o-A').getAttribute('data-np-selected'), '1');
  assert.equal(env.optionToggles.length, 1);

  const elimA = env.doc.querySelectorAll('[data-np-elim-btn="A"]')[0];
  env.doc.dispatchEvent({ type: 'click', target: elimA });
  assert.equal(env.doc.getElementById('o-A').getAttribute('data-np-selected'), null);
  assert.equal(env.doc.getElementById('o-A').getAttribute('data-np-elim'), '1');
  assert.equal(env.optionToggles.length, 1);
  assert.deepEqual(env.optionElims, [{ letter: 'A', seq: 90 }]);

  // Tapping eliminated option A selects it and clears data-np-elim
  env.doc.dispatchEvent({ type: 'click', target: env.doc.getElementById('o-A') });
  assert.equal(env.doc.getElementById('o-A').getAttribute('data-np-selected'), '1');
  assert.equal(env.doc.getElementById('o-A').getAttribute('data-np-elim'), null);

  // Syncing both selected & eliminated via __npSetSelected
  env.win.__npSetSelected(['C'], null, ['B', 'D']);
  assert.equal(env.doc.getElementById('o-C').getAttribute('data-np-selected'), '1');
  assert.equal(env.doc.getElementById('o-B').getAttribute('data-np-elim'), '1');
  assert.equal(env.doc.getElementById('o-D').getAttribute('data-np-elim'), '1');

  // Re-applying isolation does not duplicate [data-np-elim-btn] and preserves state on same seq; reveal removes UI buttons
  env.run(false, false, true, 90, true, false);
  assert.equal(env.doc.querySelectorAll('[data-np-elim-btn]').length, 4);
  assert.equal(env.doc.getElementById('o-B').getAttribute('data-np-elim'), '1');
  env.run(true, false, false, 90, false, false);
  assert.equal(env.doc.querySelectorAll('[data-np-ui="1"]').length, 0);
});

test('36. Reveal mode extracts non-heading Answer/Solution, keeps open <details> open, expands aria-expanded, detects correct class, and tags review options', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q-1', class: 'question-card' },
          h('div', 'JEE Main 2025 29th Jan'),
          h('div', 'MCQ (Single Correct Answer) +4−1'),
          h('p', 'What is the SI unit of force?'),
          h('div', { id: 'opts' },
            h('div', { id: 'o-A', 'data-option': 'A', class: 'opt-item' }, h('span', 'A'), h('span', 'Joule')),
            h('div', { id: 'o-B', 'data-option': 'B', class: 'opt-item correct-option' }, h('span', 'B'), h('span', 'Newton')),
            h('div', { id: 'o-C', 'data-option': 'C', class: 'opt-item incorrect-option' }, h('span', 'C'), h('span', 'Watt')),
            h('div', { id: 'o-D', 'data-option': 'D', class: 'opt-item' }, h('span', 'D'), h('span', 'Pascal')),
          ),
          h('button', { id: 'btn-acc', 'aria-expanded': 'false', 'aria-label': 'Expand detailed solution' }, 'Details'),
          h('button', { id: 'btn-bm' }, 'Bookmark'),
          h('details', { id: 'det-1' },
            h('summary', { id: 'sum-1' }, 'Solution'),
            h('p', 'Force equals mass times acceleration, measured in Newtons.'),
          ),
          h('div', { id: 'ans-box' }, h('div', 'Answer'), h('span', '(b)')),
          h('div', { id: 'sol-box' }, h('div', 'Explanation'), h('p', 'F = m a gives kg m/s^2 = N.')),
        ),
      ));
    },
  });
  const det = env.doc.getElementById('det-1');
  const sum = env.doc.getElementById('sum-1');
  const origSumClick = sum.click.bind(sum);
  sum.click = () => { origSumClick(); det.open = !det.open; };

  const p = JSON.parse(env.run(true, false, false, 95, false, false));
  assert.equal(p.isolated, true);
  assert.equal(p.hasRevOpts, true);
  assert.deepEqual(p.boundOptions, []);
  assert.deepEqual(p.options, ['B']);
  assert.match(p.answer, /\(b\)/i);
  assert.match(p.explanation, /F = m a/);
  assert.equal(env.doc.getElementById('btn-acc').clicks, 1);
  assert.equal(sum.clicks, 0, 'must not click <summary> inside an already-opened <details>');
  assert.equal(det.open, true);
  assert.equal(env.doc.getElementById('btn-bm').getAttribute('data-np-rev-hide'), '1');
  assert.equal(env.doc.getElementById('o-B').getAttribute('data-np-opt'), null);
  assert.equal(env.doc.getElementById('o-B').getAttribute('data-np-rev-opt'), 'B');
  assert.match(p.optionTexts.B, /Newton/);
});

test('37. __npSetReview highlights chosen/correct/wrong/pending options with text-free badges and clean re-apply', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q-1' },
          h('div', 'JEE Main 2025 30th Jan'),
          h('div', 'MCQ (Single Correct Answer) +4−1'),
          h('p', 'Select the lightest halogen.'),
          h('div', { id: 'opts' },
            h('div', { id: 'o-A' }, h('span', 'A'), h('span', 'Fluorine')),
            h('div', { id: 'o-B' }, h('span', 'B'), h('span', 'Chlorine')),
            h('div', { id: 'o-C' }, h('span', 'C'), h('span', 'Bromine')),
            h('div', { id: 'o-D' }, h('span', 'D'), h('span', 'Iodine')),
          ),
        ),
      ));
    },
  });
  env.run(true, false, false, 96, false, false);
  // Wrong pick (B) vs correct (A)
  env.win.__npSetReview(['B'], ['A'], '#2563eb');
  assert.equal(env.doc.getElementById('o-A').getAttribute('data-np-rev'), 'correct');
  assert.equal(env.doc.getElementById('o-B').getAttribute('data-np-rev'), 'wrong');
  assert.equal(env.doc.getElementById('o-C').getAttribute('data-np-rev'), null);
  const tags = env.doc.querySelectorAll('[data-np-rev-tag]');
  assert.equal(tags.length, 2);
  for (const t of tags) assert.equal(t.textContent, '', 'review tags must be CSS-rendered & text-free');

  // Pending key (chosen B, no correct key yet)
  env.win.__npSetReview(['B'], [], '#2563eb');
  assert.equal(env.doc.getElementById('o-B').getAttribute('data-np-rev'), 'chosen');
  assert.equal(env.doc.getElementById('o-A').getAttribute('data-np-rev'), null);

  // Correct pick (A === A)
  env.win.__npSetReview(['A'], ['A'], '#2563eb');
  assert.equal(env.doc.getElementById('o-A').getAttribute('data-np-rev'), 'correct');
  assert.equal(env.doc.querySelectorAll('[data-np-rev-tag]')[0].getAttribute('data-np-rev-tone'), 'correct');
});

test('38. Bridge emit signature tracks answer content changes (not only .length)', () => {
  const env = createEnv({
    buildBody: (h, doc) => {
      doc.body.appendChild(h('main',
        h('div', { id: 'q-1' },
          h('div', 'JEE Main 2025 31st Jan'),
          h('div', 'MCQ (Single Correct Answer) +4−1'),
          h('p', 'Which letter is first?'),
          h('p', { id: 'ans' }, 'Correct Answer: (A)'),
        ),
      ));
    },
  });
  env.run(true, false, false, 97, false, false);
  const before = env.readyEvents.length;
  env.doc.getElementById('ans').childNodes[0].data = 'Correct Answer: (B)';
  env.run(true, false, false, 97, false, false);
  assert.equal(env.readyEvents.length, before + 1, 'same-length answer text change must re-emit');
  assert.match(env.readyEvents[env.readyEvents.length - 1].answer, /\(B\)/);
});

console.log(`\nAll ${passed} EXAM_MODE_JS isolation & security tests passed!`);
