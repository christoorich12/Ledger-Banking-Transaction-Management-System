'use strict';
const page = document.body.dataset.page;
const role = document.body.dataset.role;
const canWrite = role !== 'AUDITOR';
const content = document.querySelector('#content');
const dialog = document.querySelector('#dialog');
const titles = {overview:'Overview',customers:'Customers',accounts:'Accounts',transactions:'Transactions',statements:'Statements',reports:'Reports','audit-logs':'Audit logs',settings:'Settings'};
const paths = {
  overview:'<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
  customers:'<circle cx="9" cy="8" r="3"/><path d="M3 21v-3a6 6 0 0 1 12 0v3M16 5a3 3 0 0 1 0 6m2 4a5 5 0 0 1 3 5"/>',
  accounts:'<rect x="3" y="5" width="18" height="15" rx="2"/><path d="M3 9h18m-5 6h2M7 5V3"/>',
  transactions:'<path d="M3 7h17m-4-4 4 4-4 4M21 17H4m4-4-4 4 4 4"/>',
  statements:'<path d="M6 3h9l4 4v14H6zM14 3v5h5M9 12h7m-7 4h7"/>',
  reports:'<path d="M4 20V10h4v10m2 0V4h4v16m2 0v-7h4v7"/>',
  audit:'<path d="m12 3 8 3v6c0 5-8 9-8 9s-8-4-8-9V6z"/><path d="m8 12 3 3 5-6"/>',
  settings:'<circle cx="12" cy="12" r="3"/><path d="m9 3-1 3-3 1-2 3 2 3-1 3 3 2 3-1 3 2 3-2v-3l3-2-1-3-3-1-1-3z"/>',
  logout:'<path d="M9 4H4v16h5m5-13 5 5-5 5m-7-5h12"/>',
  arrow:'<path d="M5 12h14m-5-5 5 5-5 5"/>',
  plus:'<path d="M12 5v14M5 12h14"/>',
  cash:'<rect x="2" y="5" width="20" height="14" rx="2"/><circle cx="12" cy="12" r="3"/><path d="M5 9v6m14-6v6"/>'
};
const icon = name => `<svg class="icon" viewBox="0 0 24 24" aria-hidden="true">${paths[name] || paths.accounts}</svg>`;
document.querySelectorAll('[data-icon]').forEach(el => el.innerHTML = icon(el.dataset.icon));
document.querySelector(`[data-nav="${page}"]`)?.classList.add('active');
document.querySelector('#breadcrumb-page').textContent = titles[page];
document.title = `${titles[page]} · Ledger.`;
const esc = value => String(value ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const money = value => new Intl.NumberFormat('en-CA',{style:'currency',currency:'CAD'}).format(value ?? 0);
const number = value => new Intl.NumberFormat('en-CA').format(value ?? 0);
const date = value => new Date(value).toLocaleDateString('en-CA',{month:'short',day:'numeric',year:'numeric',timeZone:'America/Toronto'});
const datetime = value => new Date(value).toLocaleString('en-CA',{dateStyle:'medium',timeStyle:'short',timeZone:'America/Toronto'});
const localISO = value => new Intl.DateTimeFormat('en-CA',{year:'numeric',month:'2-digit',day:'2-digit',timeZone:'America/Toronto'}).format(value);
const today = localISO(new Date());
const monthStart = today.slice(0,8) + '01';
let toastTimer, modalSubmit;
async function api(url, options={}) {
  const headers = {'Accept':'application/json',...options.headers};
  if(options.body) headers['Content-Type']='application/json';
  if(options.method && options.method !== 'GET') headers[document.querySelector('meta[name="_csrf_header"]').content] = document.querySelector('meta[name="_csrf"]').content;
  const response = await fetch('/api' + url,{...options,headers});
  if(response.status === 401) { location.href='/login'; throw new Error('Your session expired. Please sign in again.'); }
  if(!response.ok) {
    const error = await response.json().catch(() => ({}));
    throw new Error(error.detail || `The request could not be completed (${response.status}).`);
  }
  return response.status===204 || response.headers.get('content-length')==='0' ? null : response.text().then(text => text ? JSON.parse(text) : null);
}
function toast(message,error=false) {
  const el=document.querySelector('#toast');el.textContent=message;el.className='toast' + (error?' error':'');el.hidden=false;
  clearTimeout(toastTimer);toastTimer=setTimeout(() => el.hidden=true,6000);
}
function heading(title,description,actions='') { return `<div class="page-heading"><div><h1>${title}</h1><p>${description}</p></div><div class="heading-actions">${actions}</div></div>`; }
function button(text,action,primary=false) { return `<button class="button ${primary?'primary':''}" data-action="${action}">${icon('plus')}${text}</button>`; }
function stat(title,value,note,ico='accounts') { return `<article class="stat"><div class="stat-top">${title}${icon(ico)}</div><div class="stat-value">${value}</div><div class="stat-note">${note}</div></article>`; }
function panel(title,subtitle,body,extra='') { return `<section class="panel"><div class="panel-header"><div><h2 class="panel-title">${title}</h2>${subtitle?`<p class="panel-subtitle">${subtitle}</p>`:''}</div>${extra}</div>${body}</section>`; }
function table(headers,rows,empty='No records yet. Your activity will appear here.') { return `<div class="table-wrap"><table><thead><tr>${headers.map(h=>`<th scope="col">${h}</th>`).join('')}</tr></thead><tbody>${rows.length ? rows.join('') : `<tr><td colspan="${headers.length}" class="empty"><strong>A clean slate.</strong>${empty}</td></tr>`}</tbody></table></div>`; }
function badge(status) { return `<span class="pill ${String(status).toLowerCase()}">${esc(status[0]+status.slice(1).toLowerCase())}</span>`; }
function transactionRows(rows) { return rows.map(t=>`<tr><td class="mono" title="${esc(t.reference)}">${esc(t.reference.slice(0,11).toUpperCase())}</td><td><span class="type-label"><span class="type-symbol ${t.transactionType.toLowerCase()}">${t.transactionType==='DEPOSIT'?'↙':t.transactionType==='TRANSFER'?'⇄':'↗'}</span>${t.transactionType[0]+t.transactionType.slice(1).toLowerCase()}</span></td><td class="muted">${date(t.createdAt)}</td><td class="amount ${t.transactionType==='DEPOSIT'?'positive':t.transactionType==='WITHDRAWAL'?'negative':''}">${t.transactionType==='DEPOSIT'?'+':t.transactionType==='WITHDRAWAL'?'−':''}${money(t.amount)}</td><td>${badge('COMPLETED')}</td></tr>`); }
function transactionTable(rows) { return table(['Reference','Type','Date','Amount (CAD)','Status'],transactionRows(rows),'Create a deposit, withdrawal, or transfer to get started.'); }
async function overview() {
  const [d,transactions]=await Promise.all([api('/dashboard'),api('/transactions')]);
  const values=d.monthly_deposits.map(m=>Number(m.amount));
  const max=Math.max(...values,100);
  const chart=`<div class="chart" role="img" aria-label="Monthly deposit amounts in CAD: ${d.monthly_deposits.map(m=>`${esc(m.month)} ${money(m.amount)}`).join(', ')}"><div class="chart-axis">${[1,.75,.5,.25,0].map(v=>`<span>${max*v>=1000 ? '$'+number(Math.round(max*v/1000))+'k' : '$'+number(Math.round(max*v))}</span>`).join('')}</div><div class="chart-plot">${d.monthly_deposits.map(m=>`<div class="bar-group"><div class="bar" style="height:${Number(m.amount)/max*100}%"><span class="bar-value">${money(m.amount)}</span></div><span class="bar-label">${esc(m.month)}</span></div>`).join('')}</div></div>`;
  content.innerHTML=heading('Banking overview','A clear picture of your banking activity.',`<span class="date-label">${date(new Date())}</span>${canWrite?button('New transaction','transfer',true):''}`)
    +`<div class="stats">${stat('Total deposits',money(d.total_deposits),'<span>●</span> Current customer balances','cash')}${stat('Active accounts',number(d.active_accounts),'Open and ready to transact','accounts')}${stat('Transactions today',number(d.daily_transactions),number(d.transactions)+' transactions all time','transactions')}${stat('Customers',number(d.customers),'Across all customer accounts','customers')}</div>`
    +`<div class="overview-grid">${panel('Deposit activity','Cash deposits over the last six months',chart,'<span class="chart-legend"><span class="live-dot"></span> Deposits</span>')}<section class="panel quick-actions"><span class="eyebrow">Keep things moving</span><h2>Good banking.<br>Starts here.</h2><p>Every transaction recorded.<br>Every balance accounted for.</p>${canWrite?`<button class="button primary" data-action="deposit">Make a deposit ${icon('arrow')}</button><button class="button" data-action="transfer">Transfer funds ${icon('arrow')}</button><button class="button" data-action="customer">Add a customer ${icon('arrow')}</button>`:`<a class="button" href="/reports">View financial reports ${icon('arrow')}</a>`}</section></div>`
    +panel('Recent transactions','The latest movements across your accounts',transactionTable(transactions.slice(0,5))+`<div class="table-footer"><span>Showing ${Math.min(transactions.length,5)} recent transactions</span><span><span class="live-dot"></span> Balanced entries · CAD</span></div>`,`<a class="panel-link" href="/transactions">View all ${icon('arrow')}</a>`);
}
let customerCache=[];
async function customers() {
  customerCache=await api('/customers');
  content.innerHTML=heading('Customers','The people behind every account.',canWrite?button('Add customer','customer',true):'')+panel('Customer directory','Contact details and account relationships',`<div class="filters"><label class="search">Search customers<input id="customer-search" type="search" placeholder="Search name or email…"></label><span class="muted" id="customer-count"></span></div><div id="customer-table"></div>`);
  renderCustomers('');
  document.querySelector('#customer-search').addEventListener('input',event=>renderCustomers(event.target.value));
}
function renderCustomers(search) {
  const rows=customerCache.filter(c=>(c.firstName+' '+c.lastName+' '+c.email).toLowerCase().includes(search.toLowerCase()));
  document.querySelector('#customer-count').textContent=`${rows.length} customers`;
  document.querySelector('#customer-table').innerHTML=table(['Customer','Email address','Phone','Actions'],rows.map(c=>`<tr><td>${esc(c.firstName)} ${esc(c.lastName)}<small class="muted" style="display:block;margin-top:4px;font-size:9px">Customer #${c.id}</small></td><td class="muted">${esc(c.email)}</td><td class="muted">${esc(c.phone)||'—'}</td><td><div class="row-actions"><a class="text-button" href="/accounts?customerId=${c.id}">View accounts</a>${canWrite?`<button class="text-button" data-action="edit-customer" data-id="${c.id}">Edit</button>`:''}</div></td></tr>`),'No customers match this search.');
}
let accountCache=[];
async function accounts() {
  const customerId=new URLSearchParams(location.search).get('customerId');
  accountCache=await api('/accounts'+(customerId?'?customerId='+encodeURIComponent(customerId):''));
  content.innerHTML=heading('Accounts','Balances with a complete ledger behind them.',canWrite?button('Open account','account',true):'')+panel(customerId?'Customer accounts':'All accounts','Available balances · Canadian dollars',`${customerId?'<div class="filters"><a class="text-button" href="/accounts">← Show all accounts</a></div>':''}`+table(['Account number','Customer','Type','Balance (CAD)','Status','Actions'],accountCache.map(a=>`<tr><td class="mono">${esc(a.accountNumber)}</td><td>${esc(a.customerName)}</td><td class="muted">${a.accountType==='CHEQUING'?'Chequing':'Savings'}</td><td class="amount">${money(a.balance)}</td><td>${badge(a.status)}</td><td><div class="row-actions"><a class="text-button" href="/statements?accountId=${a.id}">Statement</a>${role==='MANAGER'&&a.status!=='CLOSED'?`<button class="text-button" data-action="${a.status==='ACTIVE'?'freeze':'activate'}" data-id="${a.id}">${a.status==='ACTIVE'?'Freeze':'Activate'}</button><button class="text-button negative" data-action="close" data-id="${a.id}">Close</button>`:''}</div></td></tr>`)));
}
async function transactions() {
  const rows=await api('/transactions');
  content.innerHTML=heading('Transactions','Move money with confidence. Every entry stays in balance.')+(canWrite?`<div class="transaction-options">${[['deposit','Deposit','↙','Record cash received into a customer account.'],['withdraw','Withdrawal','↗','Pay out funds from an active account.'],['transfer','Transfer','⇄','Move funds between two customer accounts.']].map(([action,title,symbol,desc])=>`<button class="operation-card" data-action="${action}"><span class="type-symbol">${symbol}</span><h2>${title}</h2><p>${desc}</p><span class="panel-link">Start ${action==='withdraw'?'withdrawal':action} ${icon('arrow')}</span></button>`).join('')}</div>`:'')+panel('Transaction history','Latest 200 completed transactions · All amounts in CAD',transactionTable(rows));
}
let statementRows=[];
async function statements() {
  const all=await api('/accounts');
  const selected=new URLSearchParams(location.search).get('accountId');
  content.innerHTML=heading('Account statements','A complete history, with a running balance for every entry.','<button class="button" id="export-statement">Download CSV</button>')+panel('Account activity','Statement dates use Eastern time. Running balances include all earlier entries.',`<form class="filters" id="statement-filter"><label style="min-width:220px">Account<select name="accountId" required>${all.map(a=>`<option value="${a.id}" ${String(a.id)===selected?'selected':''}>${esc(a.accountNumber)} · ${esc(a.customerName)}</option>`).join('')}</select></label><label>From<input name="from" type="date" value="${monthStart}" required></label><label>To<input name="to" type="date" value="${today}" required></label><button class="button primary">Apply dates</button></form><div id="statement-table"></div>`);
  const form=document.querySelector('#statement-filter');
  const update=async()=>{
    if(!all.length) { document.querySelector('#statement-table').innerHTML='<div class="empty">Open an account to view its statement.</div>';return; }
    const q=new FormData(form);
    statementRows=await api(`/accounts/${q.get('accountId')}/statement?from=${q.get('from')}&to=${q.get('to')}`);
    document.querySelector('#statement-table').innerHTML=table(['Date','Reference','Description','Movement (CAD)','Running balance'],statementRows.map(r=>`<tr><td class="muted">${date(r.created_at)}</td><td class="mono" title="${esc(r.reference)}">${esc(r.reference.slice(0,11).toUpperCase())}</td><td>${esc(r.description)||esc(r.transaction_type)}</td><td class="amount ${Number(r.amount)>=0?'positive':'negative'}">${Number(r.amount)>=0?'+':''}${money(r.amount)}</td><td class="amount">${money(r.running_balance)}</td></tr>`),'No transactions fall within this date range.');
  };
  form.addEventListener('submit',e=>{e.preventDefault();update().catch(e=>toast(e.message,true));});
  document.querySelector('#export-statement').onclick=()=>{
    if(!statementRows.length) {toast('There are no entries to export.',true);return;}
    const quote=value=>'"'+String(value??'').replace(/^[=+@\-]/,"'$&").replace(/"/g,'""')+'"';
    const csv=[['Date','Reference','Description','Movement CAD','Running balance CAD'],...statementRows.map(r=>[r.created_at,r.reference,r.description,r.amount,r.running_balance])].map(row=>row.map(quote).join(',')).join('\r\n');
    const url=URL.createObjectURL(new Blob([csv],{type:'text/csv;charset=utf-8'}));const a=document.createElement('a');a.href=url;a.download='ledger-statement.csv';a.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
  };
  await update();
}
async function reports() {
  content.innerHTML=heading('Financial reports','Reconciled views of the numbers that matter.')+`<section class="panel"><form class="filters" id="report-filter"><label>From<input type="date" name="from" value="${monthStart}" required></label><label>To<input type="date" name="to" value="${today}" required></label><button class="button primary">Apply dates</button></form></section><div id="report-content" style="margin-top:22px"></div>`;
  const form=document.querySelector('#report-filter');
  const update=async()=>{
    const params=new URLSearchParams(new FormData(form));const r=await api('/reports/summary?'+params);
    const debits=r.trial_balance.reduce((sum,row)=>sum+Number(row.debits),0);const credits=r.trial_balance.reduce((sum,row)=>sum+Number(row.credits),0);
    document.querySelector('#report-content').innerHTML=`<div class="stats">${stat('Cash deposits',money(r.summary.deposits),'Selected date range','cash')}${stat('Cash withdrawals',money(r.summary.withdrawals),'Selected date range','transactions')}${stat('Transfers',money(r.summary.transfers),'Selected date range','transactions')}${stat('Transactions',number(r.summary.transaction_count),'Selected date range','reports')}</div>`
      +panel('Trial balance','All-time ledger totals · Date filter applies to activity summaries below',table(['GL account','Class','Debits (CAD)','Credits (CAD)'],r.trial_balance.map(row=>`<tr><td>${esc(row.name)} <small class="muted">${esc(row.account_code)}</small></td><td class="muted">${esc(row.account_class)}</td><td class="amount">${money(row.debits)}</td><td class="amount">${money(row.credits)}</td></tr>`))+`<div class="table-footer"><span>Total debits ${money(debits)} · Total credits ${money(credits)}</span><span class="positive">${Math.abs(debits-credits)<.005?'✓ Balanced':'Review required'}</span></div>`)
      +`<div class="report-grid">${panel('Daily transaction volume','Selected date range',table(['Day','Type','Count','Amount (CAD)'],r.volume.map(v=>`<tr><td>${esc(v.day)}</td><td>${esc(v.transaction_type)}</td><td>${number(v.transaction_count)}</td><td>${money(v.total_amount)}</td></tr>`)))}${panel('Highest-balance customers','Current balances · All time',table(['Customer','Balance (CAD)'],r.top_customers.map(c=>`<tr><td>${esc(c.name)}</td><td>${money(c.balance)}</td></tr>`)))}</div>`;
  };form.onsubmit=e=>{e.preventDefault();update().catch(e=>toast(e.message,true));};await update();
}
async function audit() {
  const rows=await api('/audit-logs');
  content.innerHTML=heading('Audit logs','An accountable record of employee activity.')+panel('Activity trail','Latest 500 events · Eastern time · Append-only history',table(['Timestamp','Employee','Action','Record','Details'],rows.map(r=>`<tr><td class="muted">${datetime(r.created_at)}</td><td>${esc(r.username)}</td><td class="mono">${esc(r.action)}</td><td class="muted">${esc(r.entity_type)} #${r.entity_id}</td><td>${esc(r.details)}</td></tr>`)));
}
async function settings() {
  const rows=await api('/employees');
  content.innerHTML=heading('Settings','Manage access to your banking workspace.',button('Add employee','employee',true))+panel('Employees & permissions','Manager access only',table(['Employee','Role','Status','Actions'],rows.map(r=>`<tr><td>${esc(r.username)}</td><td>${esc(r.role)}</td><td>${badge(r.enabled?'ACTIVE':'CLOSED')}</td><td><button class="text-button" data-action="employee-status" data-id="${r.id}" data-enabled="${!r.enabled}">${r.enabled?'Disable':'Enable'}</button></td></tr>`)))+`<div class="report-grid">${panel('Workspace preferences','Version one defaults','<div class="settings-intro">Currency: CAD<br>Reporting time zone: America/Toronto<br>Account types: Chequing and Savings<br>Balances: derived from the double-entry ledger</div>')}${panel('Role permissions','Enforced by the server','<div class="settings-intro"><strong>Teller</strong> · Customers, accounts and transactions<br><strong>Manager</strong> · Teller access, status controls, employees, reports and audit<br><strong>Auditor</strong> · Read-only customer, account, statement, report and audit access</div>')}</div>`;
}
const routes={overview,customers,accounts,transactions,statements,reports,'audit-logs':audit,settings};
async function load() { await routes[page](); }
function input(name,label,type='text',value='',attrs='') { return `<label>${label}<input name="${name}" type="${type}" value="${esc(value)}" ${attrs}></label>`; }
function select(name,label,options) { return `<label>${label}<select name="${name}" required>${options}</select></label>`; }
function openModal(title,fields,onSubmit,submitLabel='Save changes') {
  document.querySelector('#dialog-title').textContent=title;
  document.querySelector('#dialog-fields').innerHTML=fields;
  document.querySelector('#form-error').hidden=true;
  document.querySelector('#dialog-submit').textContent=submitLabel;
  modalSubmit=onSubmit;dialog.showModal();
}
document.querySelector('#dialog-close').onclick=()=>dialog.close();
document.querySelector('#dialog-cancel').onclick=()=>dialog.close();
document.querySelector('#dialog-form').onsubmit=async e=>{
  e.preventDefault();const submit=document.querySelector('#dialog-submit');submit.disabled=true;
  document.querySelector('#form-error').hidden=true;
  try { await modalSubmit(Object.fromEntries(new FormData(e.target)));dialog.close();toast('Saved. Your workspace is up to date.');await load(); }
  catch(error) { if(dialog.open) {const el=document.querySelector('#form-error');el.textContent=error.message;el.hidden=false;}else toast(error.message,true); }
  finally {submit.disabled=false;}
};
async function action(type,element) {
  if(type==='customer'||type==='edit-customer') {
    const c=type==='edit-customer'?await api('/customers/'+element.dataset.id):{};
    openModal(c.id?'Edit customer':'Add a customer',input('firstName','First name','text',c.firstName,'required maxlength="100"')+input('lastName','Last name','text',c.lastName,'required maxlength="100"')+input('email','Email address','email',c.email,'required maxlength="255"')+input('phone','Phone number','tel',c.phone,'maxlength="30"'),data=>api('/customers'+(c.id?'/'+c.id:''),{method:c.id?'PUT':'POST',body:JSON.stringify(data)}),c.id?'Save changes':'Add customer');
  } else if(type==='account') {
    const all=await api('/customers');if(!all.length) {toast('Add a customer before opening an account.',true);return;}
    openModal('Open an account',select('customerId','Customer',all.map(c=>`<option value="${c.id}">${esc(c.firstName)} ${esc(c.lastName)} · ${esc(c.email)}</option>`).join(''))+select('accountType','Account type','<option value="CHEQUING">Chequing</option><option value="SAVINGS">Savings</option>')+'<p class="notice">New accounts start at $0.00 CAD. Record a deposit to add funds.</p>',data=>api('/accounts',{method:'POST',body:JSON.stringify({...data,customerId:Number(data.customerId)})}),'Open account');
  } else if(['deposit','withdraw','transfer'].includes(type)) {
    const all=(await api('/accounts')).filter(a=>a.status==='ACTIVE');
    if(!all.length || (type==='transfer'&&all.length<2)) {toast('This operation needs '+(type==='transfer'?'two active accounts.':'an active account.'),true);return;}
    const options=all.map(a=>`<option value="${a.id}">${esc(a.accountNumber)} · ${esc(a.customerName)} · ${money(a.balance)}</option>`).join('');
    const key=crypto.randomUUID();
    openModal(type==='deposit'?'Make a deposit':type==='withdraw'?'Make a withdrawal':'Transfer funds',
      select(type==='transfer'?'fromAccountId':'accountId',type==='transfer'?'From account':'Account',options)+(type==='transfer'?select('toAccountId','To account',options):'')+input('amount','Amount (CAD)','number','','required min="0.01" step="0.01" max="99999999999999999.99"')+'<label>Description<textarea name="description" maxlength="500" placeholder="What is this transaction for?"></textarea></label><p class="notice">Your transaction and both ledger entries are saved together. Retries in this form use the same request key.</p>',
      data=>{
        if(type==='transfer'&&data.fromAccountId===data.toAccountId) throw new Error('Choose two different accounts.');
        const payload={...data};['accountId','fromAccountId','toAccountId'].forEach(k=>{if(k in payload) payload[k]=Number(payload[k]);});
        // Send money as a decimal string so the browser never rounds it through binary floating point.
        return api('/transactions/'+type,{method:'POST',headers:{'Idempotency-Key':key},body:JSON.stringify(payload)});
      },type==='transfer'?'Transfer funds':'Post '+(type==='withdraw'?'withdrawal':'deposit'));
  } else if(['freeze','activate','close'].includes(type)) {
    const account=await api('/accounts/'+element.dataset.id);
    openModal(type[0].toUpperCase()+type.slice(1)+' account',`<p class="section-note">Account ${esc(account.accountNumber)} · ${esc(account.customerName)}<br>Current balance: ${money(account.balance)}</p><p class="notice">${type==='close'?'Closing is permanent and requires a zero balance.':type==='freeze'?'Frozen accounts cannot deposit, withdraw, or transfer.':'This account will be able to transact again.'}</p>`,()=>api(`/accounts/${account.id}/${type}`,{method:'PATCH'}),'Confirm '+type);
  } else if(type==='employee') {
    openModal('Add an employee',input('username','Username','text','','required pattern="[a-zA-Z0-9._-]{3,80}" autocomplete="off"')+input('password','Initial password','password','','required minlength="12" maxlength="72" autocomplete="new-password"')+select('role','Role','<option value="TELLER">Teller</option><option value="MANAGER">Manager</option><option value="AUDITOR">Auditor</option>'),data=>api('/employees',{method:'POST',body:JSON.stringify(data)}),'Add employee');
  } else if(type==='employee-status') {
    const enabled=element.dataset.enabled==='true';
    openModal(enabled?'Enable employee':'Disable employee',`<p class="section-note">${enabled?'Restore access for':'Remove access from'} employee #${element.dataset.id}?</p>`,()=>api('/employees/'+element.dataset.id,{method:'PATCH',body:JSON.stringify({enabled})}),'Confirm');
  }
}
document.addEventListener('click',e=>{const el=e.target.closest('[data-action]');if(el) action(el.dataset.action,el).catch(e=>toast(e.message,true));});
load().catch(error=>{content.innerHTML=heading(titles[page],'')+`<div class="notice error" role="alert">${esc(error.message)} <button class="text-button" onclick="location.reload()">Try again</button></div>`;});
