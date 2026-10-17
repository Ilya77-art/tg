// Unit tests for the calculation engine (const E) embedded in Ritm.html.
// Run: node --test 'tests/*.test.js'
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const test = require('node:test');
const assert = require('node:assert/strict');

const html = fs.readFileSync(path.join(__dirname, '..', 'Ritm.html'), 'utf8');
const start = html.indexOf('const E=(()=>{') + 'const E='.length;
const end = html.indexOf('})();const Vault=') + '})()'.length;
assert.ok(start > 20 && end > start, 'engine block not found in Ritm.html');
// Objects from the vm realm have their own prototypes, so tests spread them before deep comparison.
const E = vm.runInNewContext(html.slice(start, end), { crypto: globalThis.crypto });

const MON = '2026-01-05'; // a Monday
function withStudent({ remaining = 5, size = 8, price = 800000, schedule = [{ day: 1, time: '10:00' }], today = MON } = {}) {
  const db = E.emptyData();
  const s = E.addStudentWithBalance(db, { name: 'Тест', packagePrice: price, packageSize: size, remaining, schedule, duration: 60 }, today);
  return { db, s };
}

test('a new student starts with the remaining paid lessons and no debt', () => {
  const { db, s } = withStudent({ remaining: 5 });
  const st = E.studentStats(db, s.id, MON);
  assert.equal(st.paidRemaining, 5);
  assert.equal(st.remaining, 5);
  assert.equal(st.debt, 0);
  assert.equal(E.lessonPrice(s), 100000);
});

test('marking a lesson done spends one lesson exactly once', () => {
  const { db, s } = withStudent({ remaining: 5 });
  const lesson = E.occurrences(db, MON, MON).find(e => e.studentId === s.id);
  assert.ok(lesson && lesson.virtual, 'scheduled lesson is generated from the timetable');
  const stored = E.setEventStatus(db, lesson, 'done');
  assert.equal(E.studentStats(db, s.id, MON).paidRemaining, 4);
  E.setEventStatus(db, stored, 'done');
  assert.equal(E.studentStats(db, s.id, MON).paidRemaining, 4, 'repeating the status does not double-spend');
  E.setEventStatus(db, stored, 'cancelled', false);
  assert.equal(E.studentStats(db, s.id, MON).paidRemaining, 5, 'cancellation without charge returns the lesson');
  E.setEventStatus(db, stored, 'absent', true);
  assert.equal(E.studentStats(db, s.id, MON).paidRemaining, 4, 'charged absence spends the lesson');
  assert.equal(E.occurrences(db, MON, MON).filter(e => e.studentId === s.id).length, 1, 'stored lesson replaces the virtual one');
});

test('partial payments leave a debt, overpayment becomes credit', () => {
  const { db, s } = withStudent({ remaining: 0 });
  db.contracts.push({ id: 'c-feb', studentId: s.id, mode: 'package', count: 4, amount: 400000, start: '2026-02-01', dueDate: '2026-02-01', end: '' });
  db.payments.push({ id: 'p1', studentId: s.id, amount: 150000, date: '2026-02-02', method: 'Перевод' });
  assert.equal(E.studentStats(db, s.id, '2026-02-10').debt, 250000);
  db.payments.push({ id: 'p2', studentId: s.id, amount: 300000, date: '2026-02-05', method: 'Перевод' });
  const st = E.studentStats(db, s.id, '2026-02-10');
  assert.equal(st.debt, 0);
  assert.equal(st.credit, 50000);
  assert.equal(E.contractInfo(db, db.contracts[1], '2026-02-10').paid, 400000);
});

test('moving a lesson marks the original and creates a planned copy', () => {
  const { db, s } = withStudent();
  const lesson = E.occurrences(db, MON, MON).find(e => e.studentId === s.id);
  const moved = E.moveEvent(db, lesson, '2026-01-07', '12:30');
  assert.equal(moved.status, 'planned');
  assert.equal(moved.date, '2026-01-07');
  assert.equal(db.events.find(e => e.id === moved.originId).status, 'moved');
  assert.equal(E.studentStats(db, s.id, MON).paidRemaining, 5, 'moving does not spend the lesson');
});

test('overlaps finds events that share time on the same day', () => {
  const events = [{ id: 'a', date: MON, time: '10:00', duration: 60, status: 'planned' }, { id: 'b', date: MON, time: '12:00', duration: 30, status: 'planned' }];
  assert.deepEqual(E.overlaps(events, { id: 'x', date: MON, time: '10:30', duration: 45 }).map(e => e.id), ['a']);
  assert.equal(E.overlaps(events, { id: 'x', date: MON, time: '11:00', duration: 60 }).length, 0);
  assert.equal(E.overlaps([{ ...events[0], status: 'cancelled' }], { id: 'x', date: MON, time: '10:00', duration: 60 }).length, 0);
});

test('financials count received money and actual spending only', () => {
  const { db, s } = withStudent();
  db.payments.push({ id: 'p', studentId: s.id, amount: 500000, date: '2026-01-10' });
  db.expenses.push({ id: 'e1', title: 'Продукты', amount: 120000, date: '2026-01-11', category: 'Продукты', planned: false });
  db.expenses.push({ id: 'e2', title: 'Отпуск', amount: 900000, date: '2026-01-20', category: 'Отдых', planned: true });
  assert.deepEqual({ ...E.financials(db, '2026-01-01', '2026-01-31') }, { received: 500000, earned: 0, spent: 120000, net: 380000 });
});

test('forecast balance equals money now plus future receipts minus future spending', () => {
  const { db } = withStudent({ remaining: 2 });
  db.settings.openingBalance = 1000000;
  db.settings.balanceDate = MON;
  db.expenses.push({ id: 'e', title: 'Аренда', amount: 300000, date: '2026-01-20', category: 'Жильё', planned: true });
  const f = E.forecast(db, '2026-01-31', 'base', MON);
  assert.ok(f.cash > 0, 'renewal after the paid lessons is expected');
  assert.equal(f.spending, 300000);
  assert.equal(f.balance, 1000000 + f.cash - f.spending);
  const cautious = E.forecast(db, '2026-01-31', 'cautious', MON);
  assert.ok(cautious.cash <= f.cash, 'cautious scenario never expects more');
});

test('diary score maps answers 1..5 to 1..100 with weights', () => {
  assert.equal(E.diaryScore({ mood: 5, energy: 5 }, { mood: 1, energy: 1 }), 100);
  assert.equal(E.diaryScore({ mood: 1, energy: 1 }, { mood: 1, energy: 1 }), 1);
  assert.equal(E.diaryScore({ mood: 5, energy: 1 }, { mood: 3, energy: 1 }), 75);
  assert.equal(E.diaryScore({ mood: 5 }, { mood: 0 }), null, 'zero weight hides the question');
});

test('validateData rejects broken backups', () => {
  const { db, s } = withStudent();
  assert.doesNotThrow(() => E.validateData(structuredClone(db)));
  const dup = structuredClone(db); dup.students.push({ ...dup.students[0] });
  assert.throws(() => E.validateData(dup), /идентификатор/);
  const negative = structuredClone(db); negative.payments.push({ id: 'p', studentId: s.id, amount: -1, date: MON });
  assert.throws(() => E.validateData(negative), /сумма/);
  const orphan = structuredClone(db); orphan.payments.push({ id: 'p', studentId: 'nobody', amount: 100, date: MON });
  assert.throws(() => E.validateData(orphan), /без ученика/);
  assert.throws(() => E.validateData({ version: 2 }), /формат/);
});

test('removing a student removes their records', () => {
  const { db, s } = withStudent();
  db.payments.push({ id: 'p', studentId: s.id, amount: 100, date: MON });
  db.notes.push({ id: 'n', studentId: s.id, date: MON, text: 'Заметка' });
  const removed = E.removeStudent(db, s.id);
  assert.deepEqual({ ...removed }, { contracts: 1, payments: 1, events: 0, notes: 1 });
  assert.equal(db.students.length, 0);
});

test('report contains notes from the period only', () => {
  const { db, s } = withStudent();
  db.notes.push({ id: 'n1', studentId: s.id, date: '2026-01-10', topic: 'Дроби', success: '', difficulty: '', homework: '', engagement: '', recommendations: '', text: '' });
  db.notes.push({ id: 'n2', studentId: s.id, date: '2026-03-01', topic: 'Проценты', success: '', difficulty: '', homework: '', engagement: '', recommendations: '', text: '' });
  const text = E.report(db, s.id, '2026-01-01', '2026-01-31');
  assert.match(text, /Дроби/);
  assert.doesNotMatch(text, /Проценты/);
});
