const { test } = require('node:test');
const assert = require('node:assert/strict');
require('../../main/resources/static/js/money.js');
const money = globalThis.LedgerMoney;

test('preserves cents beyond the safe integer range', () => {
  assert.equal(money.format('9007199254740993.01'), '$9,007,199,254,740,993.01');
  assert.equal(money.format('99999999999999999.99'), '$99,999,999,999,999,999.99');
  assert.equal(money.toMinorUnits('9007199254740993.01'), 900719925474099301n);
  assert.equal(money.fromMinorUnits(-900719925474099301n), '-9007199254740993.01');
});
test('formats negative amounts and zero without rounding', () => {
  assert.equal(money.format('-1234.05'), '-$1,234.05');
  assert.equal(money.format('0.1'), '$0.10');
  assert.equal(money.format('-0.00'), '$0.00');
  assert.equal(money.isNegative('-0.01'), true);
  assert.equal(money.isNegative('-0.00'), false);
});
test('rejects excess precision and already rounded browser numbers', () => {
  assert.throws(() => money.format('1.001'), TypeError);
  assert.throws(() => money.format(9007199254740993), TypeError);
});
