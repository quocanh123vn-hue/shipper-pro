'use strict';

const assert = require('assert');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const INDEX_PATH = path.resolve(__dirname, '..', 'www', 'index.html');
const html = fs.readFileSync(INDEX_PATH, 'utf8');

const BEGIN_MARK = '// BEGIN BANKPARSER';
const END_MARK = '// END BANKPARSER';
const startIdx = html.indexOf(BEGIN_MARK);
const endIdx = html.indexOf(END_MARK);

assert(startIdx !== -1 && endIdx !== -1 && endIdx > startIdx, 'Missing BEGIN/END BANKPARSER block in www/index.html');

const parserSource = html.slice(startIdx, endIdx + END_MARK.length);
const context = vm.createContext({
  Date,
  Math,
  Number,
  String,
  Array,
  Object,
  Set,
  Map,
  RegExp
});

const wrappedSource = `${parserSource}\n;globalThis.__exports = { KNOWN_BANK_PACKAGES, parseBankNotification, matchBankTransfer, buildBankDedupeKey, bpExtractCodes, bpExtractPhones, bpNormalizePhone };`;
new vm.Script(wrappedSource, { filename: 'bankparser-extracted.js' }).runInContext(context);

const {
  KNOWN_BANK_PACKAGES,
  parseBankNotification,
  matchBankTransfer,
  buildBankDedupeKey,
  bpExtractCodes,
  bpExtractPhones,
  bpNormalizePhone
} = context.__exports;

// (a) Real MB notification sample
{
  const sample = 'TK 09xxx888|GD: +215,000VND 11/12/26 22:00 |SD: 417,320VND|TU: NGUYEN VAN A - 0000000000|ND: QR Nguyen Van A chuyen khoan nhanh qua Zalo C2W66WA5/338807';
  const parsed = parseBankNotification(sample, 'com.mbmobile');
  assert(parsed, 'MB incoming sample must parse');
  assert.strictEqual(parsed.direction, 'in');
  assert.strictEqual(parsed.amountVnd, 215000);
  assert.strictEqual(parsed.txTime, '11/12/26 22:00');
  assert.strictEqual(parsed.content, 'QR Nguyen Van A chuyen khoan nhanh qua Zalo C2W66WA5/338807');
  assert.strictEqual(parsed.bank, 'MB Bank');
  const serialized = JSON.stringify(parsed);
  assert(!serialized.includes('417,320') && !serialized.includes('09xxx888') && !serialized.includes('0000000000'), 'Parsed result must not retain balance, TU account, or TK account');
}

// (b) Outgoing -215,000VND must be ignored
{
  const outSample = 'TK 09xxx888|GD: -215,000VND 11/12/26 22:05 |SD: 202,320VND|ND: Chuyen tien';
  assert.strictEqual(parseBankNotification(outSample, 'com.mbmobile'), null);
}

// (c) ND "SP412 0912345678" extracts SP412 and normalized phone
{
  const codes = bpExtractCodes('SP412 0912345678');
  const phones = bpExtractPhones('SP412 0912345678');
  assert.deepStrictEqual(Array.from(codes), ['SP412']);
  assert.deepStrictEqual(Array.from(phones), ['0912345678']);
  assert.strictEqual(bpNormalizePhone('+84 912.345.678'), '0912345678');
  assert.strictEqual(bpNormalizePhone('84912345678'), '0912345678');
}

// (d) Case-insensitive and spaced/dashed codes: "sp 412", "SP-412"
{
  assert.deepStrictEqual(Array.from(bpExtractCodes('ck don sp 412 nha')), ['SP412']);
  assert.deepStrictEqual(Array.from(bpExtractCodes('thanh toan SP-412')), ['SP412']);
}

const now = 1797001200000;

// (e) Single unpaid customer 215k within 24h -> certain (via=amount)
{
  const orders = [
    { id: 1, address: 'Com Tam', amount: 200, ship: 15, tip: 0, paid: false, code: 'SP10', notes: '12 Le Loi', timestamp: now - 3600 * 1000 }
  ];
  const parsed = { direction: 'in', amountVnd: 215000, txTime: '11/12/26 22:00', content: 'chuyen tien com', bank: 'MB Bank' };
  const res = matchBankTransfer(parsed, orders, now);
  assert.strictEqual(res.status, 'certain');
  assert.strictEqual(res.via, 'amount');
  assert.strictEqual(res.match.orderId, 1);
}

// (f) Two unpaid customers with 215k -> suggest (never auto-tick)
{
  const orders = [
    { id: 1, address: 'Quan A', amount: 200, ship: 15, tip: 0, paid: false, code: 'SP10', notes: '', timestamp: now - 3600 * 1000 },
    { id: 2, address: 'Quan B', amount: 195, ship: 20, tip: 0, paid: false, code: 'SP11', notes: '', timestamp: now - 1800 * 1000 }
  ];
  const parsed = { direction: 'in', amountVnd: 215000, txTime: '11/12/26 22:00', content: 'chuyen tien', bank: 'MB Bank' };
  const res = matchBankTransfer(parsed, orders, now);
  assert.strictEqual(res.status, 'suggest');
  assert.strictEqual(res.via, 'amount');
  assert.strictEqual(res.candidates.length, 2);
}

// (g) Code matches unpaid customer but amount differs -> suggest with diff
{
  const orders = [
    { id: 3, address: 'Tra Sua', amount: 320, ship: 30, tip: 0, paid: false, code: 'SP412', notes: '', timestamp: now - 1000 }
  ];
  const parsed = { direction: 'in', amountVnd: 340000, txTime: '11/12/26 22:10', content: 'SP412 tra sua', bank: 'MB Bank' };
  const res = matchBankTransfer(parsed, orders, now);
  assert.strictEqual(res.status, 'suggest');
  assert.strictEqual(res.via, 'code');
  assert(res.diffText.includes('340k') && res.diffText.includes('350k'), `Expected diffText with 340k/350k, got ${res.diffText}`);
}

// (h) Code belongs to already-paid customer -> unmatched (even if another unpaid order has same amount)
{
  const orders = [
    { id: 4, address: 'Quan Da Thu', amount: 200, ship: 15, tip: 0, paid: true, code: 'SP412', notes: '', timestamp: now - 2000 },
    { id: 5, address: 'Quan Khac', amount: 200, ship: 15, tip: 0, paid: false, code: 'SP999', notes: '', timestamp: now - 1000 }
  ];
  const parsed = { direction: 'in', amountVnd: 215000, txTime: '11/12/26 22:12', content: 'SP412 chuyen lai', bank: 'MB Bank' };
  const res = matchBankTransfer(parsed, orders, now);
  assert.strictEqual(res.status, 'unmatched');
  assert.strictEqual(res.reason, 'code_not_unpaid');
}

// (i) Unclear direction -> ignored (null)
{
  assert.strictEqual(parseBankNotification('Thong bao giao dich 215,000VND tai quay', 'com.VCB'), null);
  assert.strictEqual(parseBankNotification('Tai khoan co giao dich 215,000d luc 22:00', 'com.tpb.mb.gprsandroid'), null);
}

// Extra checks: generic bank incoming/outgoing, phone match, group order customer match, >24h amount-only
{
  const vcbIn = parseBankNotification('VCB: TK 1234xxxx +150,000 VND luc 11/12/2026 21:15. SD: 9,000,000 VND. Noi dung: SP 88 0987654321', 'com.VCB');
  assert(vcbIn && vcbIn.direction === 'in' && vcbIn.amountVnd === 150000);
  assert.deepStrictEqual(Array.from(bpExtractCodes(vcbIn.content)), ['SP88']);
  assert.deepStrictEqual(Array.from(bpExtractPhones(vcbIn.content)), ['0987654321']);

  const tkHeadIn = parseBankNotification('TK 09xxx888 +150,000 VND luc 21:15 SD: 900,000 VND ND: SP 99', 'com.tpb.mb.gprsandroid');
  assert(tkHeadIn && tkHeadIn.direction === 'in' && tkHeadIn.amountVnd === 150000);
  assert.deepStrictEqual(Array.from(bpExtractCodes(tkHeadIn.content)), ['SP99']);

  const vcbOut = parseBankNotification('VCB: Ghi no 150,000 VND luc 21:15. Noi dung: Rut tien', 'com.VCB');
  assert.strictEqual(vcbOut, null);

  const groupOrders = [
    {
      id: 10,
      address: 'Bun Bo',
      timestamp: now - 1000,
      customers: [
        { amount: 50, ship: 15, tip: 0, paid: false, code: 'SP201', notes: '12 Nguyen Trai 0911222333' },
        { amount: 70, ship: 15, tip: 5, paid: false, code: 'SP202', notes: '88 Le Duan 0944555666' }
      ]
    }
  ];
  const phoneRes = matchBankTransfer({ direction: 'in', amountVnd: 90000, txTime: '22:00', content: '0944555666 ck bun bo', bank: 'MB Bank' }, groupOrders, now);
  assert.strictEqual(phoneRes.status, 'certain');
  assert.strictEqual(phoneRes.via, 'phone');
  assert.strictEqual(phoneRes.match.customerIndex, 1);

  const oldOrders = [
    { id: 11, address: 'Cu', amount: 100, ship: 10, tip: 0, paid: false, code: 'SP300', notes: '', timestamp: now - 25 * 3600 * 1000 }
  ];
  const oldRes = matchBankTransfer({ direction: 'in', amountVnd: 110000, txTime: '22:00', content: 'ck', bank: 'MB Bank' }, oldOrders, now);
  assert.strictEqual(oldRes.status, 'suggest');
  assert.strictEqual(oldRes.reason, 'older_than_24h');

  assert.strictEqual(KNOWN_BANK_PACKAGES['com.mbmobile'].defaultTrusted, true);
  assert.strictEqual(KNOWN_BANK_PACKAGES['com.VCB'].defaultTrusted, false);
  assert.strictEqual(
    buildBankDedupeKey('MB Bank', 215000, '11/12/26 22:00', now),
    buildBankDedupeKey('MB Bank', 215000, '11/12/26 22:00:45', now)
  );
}

console.log('All bank parser & matcher tests passed!');
