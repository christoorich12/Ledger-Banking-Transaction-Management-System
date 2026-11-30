'use strict';

// Monetary API values are decimal strings. Group integer dollars with BigInt;
// never round cents through JavaScript's binary floating-point representation.
globalThis.LedgerMoney = Object.freeze({
  toMinorUnits(value) {
    const match = /^(-?)(\d+)(?:\.(\d{1,2}))?$/.exec(String(value));
    if (!match || (typeof value === 'number' && !Number.isSafeInteger(value))) throw new TypeError('Invalid CAD amount');
    const cents = BigInt(match[2]) * 100n + BigInt((match[3] ?? '').padEnd(2, '0'));
    return match[1] ? -cents : cents;
  },
  fromMinorUnits(value) {
    const negative = value < 0n;
    const absolute = negative ? -value : value;
    return `${negative ? '-' : ''}${absolute / 100n}.${String(absolute % 100n).padStart(2, '0')}`;
  },
  format(value = '0') {
    const text = String(value ?? '0');
    if (typeof value === 'number' && !Number.isSafeInteger(value)) {
      throw new TypeError('Money must be supplied as an exact decimal string');
    }
    const match = /^(-?)(\d+)(?:\.(\d{1,2}))?$/.exec(text);
    if (!match) throw new TypeError('Invalid CAD amount');
    const dollars = new Intl.NumberFormat('en-CA', { maximumFractionDigits: 0 }).format(BigInt(match[2]));
    const cents = (match[3] ?? '').padEnd(2, '0');
    const negative = match[1] && (BigInt(match[2]) !== 0n || cents !== '00');
    return `${negative ? '-' : ''}$${dollars}.${cents}`;
  },
  isNegative(value) {
    return String(value).startsWith('-') && !/^-0+(?:\.0+)?$/.test(String(value));
  }
});
