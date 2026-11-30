const { test } = require('node:test');
const assert = require('node:assert/strict');
const { JSDOM } = require('jsdom');
const { readFileSync } = require('node:fs');
const { randomUUID } = require('node:crypto');
const template = readFileSync('src/main/resources/templates/app.html', 'utf8');
const moneySource = readFileSync('src/main/resources/static/js/money.js', 'utf8');
const appSource = readFileSync('src/main/resources/static/js/app.js', 'utf8');

async function until(predicate) {
  for (let attempt = 0; attempt < 100; attempt++) {
    if (predicate()) return;
    await new Promise(resolve => setTimeout(resolve, 10));
  }
  assert.fail('Workspace did not reach the expected state');
}

function workspace(page, handler, role = 'MANAGER', query = '') {
  const dom = new JSDOM(template, { url: `http://localhost/${page}${query}`, runScripts: 'outside-only' });
  const window = dom.window;
  window.document.body.dataset.page = page;
  window.document.body.dataset.role = role;
  window.document.querySelector('meta[name="_csrf"]').content = 'test-csrf-token';
  window.document.querySelector('meta[name="_csrf_header"]').content = 'X-CSRF-TOKEN';
  window.HTMLDialogElement.prototype.showModal = function () { this.open = true; };
  window.HTMLDialogElement.prototype.close = function () { this.open = false; };
  window.crypto.randomUUID = randomUUID;
  const calls = [];
  window.fetch = async (url, options = {}) => {
    calls.push({ url, options });
    const result = await handler(url, options);
    return { ok: true, status: 200, headers: { get: () => null }, text: async () => JSON.stringify(result) };
  };
  window.eval(moneySource);
  window.eval(appSource);
  return { dom, window, calls, document: window.document };
}

test('customer navigation requests the next page and searches on the server', async () => {
  const ui = workspace('customers', url => {
    const query = new URL(url, 'http://localhost').searchParams;
    const second = query.get('page') === '1';
    const search = query.get('search');
    return { items: [{ id: second ? 1 : 2, firstName: second ? 'Alex' : 'Jamie', lastName: 'Example', email: 'person@example.com' }], page: second ? 1 : 0, size: 25, totalItems: 26, totalPages: 2 };
  });
  try {
    await until(() => ui.document.querySelector('[data-page-next]'));
    ui.document.querySelector('[data-page-next]').click();
    await until(() => ui.document.querySelector('#customer-table').textContent.includes('Alex'));
    assert.ok(ui.calls.some(call => call.url.includes('page=1')));
    const search = ui.document.querySelector('#customer-search');
    search.value = 'Jamie';
    search.dispatchEvent(new ui.window.Event('input'));
    await until(() => ui.calls.some(call => call.url.includes('search=Jamie')));
  } finally { ui.dom.window.close(); }
});

test('reports display exact server totals and the server reconciliation verdict', async () => {
  const ui = workspace('reports', () => ({
    trial_balance: [{ name: 'Cash', account_code: '1000', account_class: 'ASSET', debits: '9007199254740993.01', credits: '0.00' }],
    reconciliation: { total_debits: '9007199254740993.01', total_credits: '9007199254740993.00', difference: '0.01', balanced: false },
    summary: { deposits: '9007199254740993.01', withdrawals: '0.00', transfers: '0.00', transaction_count: 1 },
    volume: [], top_customers: []
  }));
  try {
    await until(() => ui.document.querySelector('#report-content').textContent.includes('Review required'));
    assert.ok(ui.document.querySelector('#report-content').textContent.includes('$9,007,199,254,740,993.01'));
    assert.ok(ui.document.querySelector('#report-content').textContent.includes('$9,007,199,254,740,993.00'));
  } finally { ui.dom.window.close(); }
});

test('account pickers can load another page without loading the entire directory', async () => {
  const ui = workspace('accounts', url => {
    if (url.startsWith('/api/customers')) {
      const second = url.includes('page=1');
      return { items: [{ id: second ? 26 : 1, firstName: second ? 'Second page' : 'First page', lastName: 'Customer', email: 'person@example.com' }], page: second ? 1 : 0, size: 25, totalItems: 26, totalPages: 2 };
    }
    return { items: [], page: 0, size: 25, totalItems: 0, totalPages: 0 };
  });
  try {
    await until(() => ui.document.querySelector('[data-action="account"]'));
    ui.document.querySelector('[data-action="account"]').click();
    await until(() => ui.document.querySelector('[data-lookup-next]') && !ui.document.querySelector('[data-lookup-next]').disabled);
    ui.document.querySelector('[data-lookup-next]').click();
    await until(() => ui.document.querySelector('select[name="customerId"]').textContent.includes('Second page'));
  } finally { ui.dom.window.close(); }
});

test('manager reversal sends its reason, CSRF token and idempotency key', async () => {
  const ui = workspace('transactions', (url, options) => options.method === 'POST' ? { id: 2 } : [
    { id: 1, reference: 'TX-original', transactionType: 'DEPOSIT', amount: '100.01', createdAt: '2026-11-30T12:00:00Z', reversalOf: null }
  ]);
  try {
    await until(() => ui.document.querySelector('[data-action="reverse"]'));
    ui.document.querySelector('[data-action="reverse"]').click();
    ui.document.querySelector('textarea[name="reason"]').value = 'Duplicate receipt';
    ui.document.querySelector('#dialog-form').dispatchEvent(new ui.window.Event('submit', { bubbles: true, cancelable: true }));
    await until(() => ui.calls.some(call => call.options.method === 'POST'));
    const call = ui.calls.find(call => call.options.method === 'POST');
    assert.equal(call.url, '/api/transactions/1/reverse');
    assert.equal(JSON.parse(call.options.body).reason, 'Duplicate receipt');
    assert.equal(call.options.headers['X-CSRF-TOKEN'], 'test-csrf-token');
    assert.match(call.options.headers['Idempotency-Key'], /^[a-f0-9-]{36}$/);
    await until(() => !ui.document.querySelector('#dialog').open);
  } finally { ui.dom.window.close(); }
});

test('overview plots exact decimal data using bounded geometry ratios', async () => {
  const ui = workspace('overview', url => url === '/api/transactions' ? [] : {
    monthly_deposits: [{ month: 'Nov', amount: '9007199254740993.01' }],
    total_deposits: '9007199254740993.01', active_accounts: 1, daily_transactions: 1, transactions: 1, customers: 1
  });
  try {
    await until(() => ui.document.querySelector('.bar'));
    assert.equal(ui.document.querySelector('.bar').style.height, '100%');
    assert.equal(ui.document.querySelector('.bar-value').textContent, '$9,007,199,254,740,993.01');
    assert.ok(ui.document.querySelector('.stat-value').textContent.includes('9,007,199,254,740,993.01'));
  } finally { ui.dom.window.close(); }
});

test('statement lookup retains an account selected outside the first page', async () => {
  const account = { id: 42, accountNumber: '1000000042', customerName: 'Selected Customer', balance: '9007199254740993.01' };
  const ui = workspace('statements', url => {
    if (url.startsWith('/api/accounts/42/statement')) return [{
      reference: 'TX-statement', transaction_type: 'WITHDRAWAL', description: 'Exact statement',
      created_at: '2026-11-30T12:00:00Z', amount: '-0.01', running_balance: '9007199254740993.01'
    }];
    if (url === '/api/accounts/42') return account;
    return { items: [{ ...account, id: 1, customerName: 'Other Customer' }], page: 0, size: 25, totalItems: 42, totalPages: 2 };
  }, 'MANAGER', '?accountId=42');
  try {
    await until(() => ui.document.querySelector('#statement-table').textContent.includes('Exact statement'));
    assert.equal(ui.document.querySelector('select[name="accountId"]').value, '42');
    assert.ok(ui.document.querySelector('#statement-table').textContent.includes('$9,007,199,254,740,993.01'));
    assert.ok(ui.document.querySelector('#statement-table').textContent.includes('-$0.01'));
  } finally { ui.dom.window.close(); }
});
