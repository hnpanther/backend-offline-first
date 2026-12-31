const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

const source = fs.readFileSync('src/main/resources/static/js/outbound-form.js', 'utf8');
const sandbox = {setTimeout, clearTimeout};
sandbox.globalThis = sandbox;
vm.runInNewContext(source, sandbox);
const form = sandbox.OutboundForm;
const plain = (value) => JSON.parse(JSON.stringify(value));

test('a row shows only the settings its value has', () => {
    const cases = [
        ['', undefined, undefined, []],
        ['const:TEXT', 'CONST', undefined, ['constant']],
        ['const:BOOLEAN', 'CONST', undefined, ['boolean']],
        ['const:NULL', 'CONST', undefined, []],
        ['asset.code', 'TEXT', undefined, ['whenEmpty', 'sendAs', 'map']],
        ['need.id', 'NUMBER', undefined, ['whenEmpty', 'sendAs']],
        ['need.raisedAt', 'TIME', undefined, ['whenEmpty', 'timeFormat']],
        ['unit.supervisors', 'SUPERVISORS', undefined, ['whenEmpty', 'supUnits', 'supCount', 'supAs', 'sendAs']],
        ['unit.supervisors.first', 'SUPERVISORS', undefined, ['whenEmpty', 'supUnits', 'sendAs']],
        ['answers.due', 'ANSWER', 'DATE', ['whenEmpty', 'timeFormat']],
        ['answers.qty', 'ANSWER', 'NUMBER', ['whenEmpty', 'sendAs']],
        ['answers.cls', 'ANSWER', 'CHOICE', ['whenEmpty', 'sendAs']],
        ['answers.gone', 'ANSWER', undefined, ['whenEmpty', 'sendAs']],
        ['fields.place', 'FIELD', 'text', ['whenEmpty', 'sendAs', 'map']],
        ['fields.at', 'FIELD', 'datetime', ['whenEmpty', 'timeFormat']]
    ];
    cases.forEach(([value, type, kind, expected]) => assert.deepEqual(plain(form.controlsFor(value, type, kind)), expected, value));
});

test('a sample answer is listed as JSON Pointers, escaped, bounded, without containers', () => {
    assert.deepEqual(plain(form.flattenJson({result: {woNumber: 'WO-1', 'a/b~c': 2}, list: [{x: null}], ok: true, empty: {}}, 40)), [
        {pointer: '/result/woNumber', value: 'WO-1'},
        {pointer: '/result/a~1b~0c', value: 2},
        {pointer: '/list/0/x', value: null},
        {pointer: '/ok', value: true}
    ]);
    assert.equal(form.flattenJson(Array.from({length: 100}, (_, i) => i), 40).length, 40);
    assert.equal(form.flattenJson('text', 40).length, 0);
});

test('a choice offers its code and its text; a question without a name offers nothing', () => {
    assert.deepEqual(plain(form.answerOptions([
        {key: 'cls', label: 'کلاس', kind: 'CHOICE'}, {key: 'qty', label: '', kind: 'NUMBER'}, {key: '', label: 'x', kind: 'DATE'}
    ])).map((o) => [o.value, o.label]), [
        ['answers.cls', 'کلاس'], ['answers.cls.label', 'کلاس (متن گزینه)'], ['answers.qty', 'qty']
    ]);
});

test('a new question gets a technical name that is free, whatever its case', () => {
    assert.equal(form.nextKey([]), 'q1');
    assert.equal(form.nextKey(['q1', 'Q2', 'cls']), 'q3');
});

test('a record field offers its text beside its value only where the two differ', () => {
    assert.deepEqual(plain(form.fieldOptions([
        {key: 'place', label: 'محل', dataType: 'text'}, {key: 'at', label: 'زمان', dataType: 'datetime'}
    ])).map((o) => o.value), ['fields.place', 'fields.at', 'fields.at.text']);
});
