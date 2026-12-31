const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

const sandbox = {};
sandbox.globalThis = sandbox;
vm.runInNewContext(fs.readFileSync('src/main/resources/static/js/answer-conditions.js', 'utf8'), sandbox);
const conditions = sandbox.AnswerConditions;
const plain = (value) => JSON.parse(JSON.stringify(value));

test('a field offers only the comparisons it can answer', () => {
    assert.deepEqual(plain(conditions.operatorsFor('NUMBER')), ['gt', 'gte', 'lt', 'lte', 'answered', 'notAnswered']);
    assert.deepEqual(plain(conditions.operatorsFor('OPTIONS')), ['in', 'notIn', 'answered', 'notAnswered']);
    assert.deepEqual(plain(conditions.operatorsFor('ANSWERED')), ['answered', 'notAnswered']);
    assert.deepEqual(plain(conditions.operatorsFor(undefined)), ['answered', 'notAnswered']);
});

test('what is stored holds only what the comparison uses, so a changed comparison leaves nothing behind', () => {
    const typed = {field: 'temp', op: 'gt', values: ['old'], value: '80'};
    assert.deepEqual(plain(conditions.tidy(typed)), {field: 'temp', op: 'gt', value: '80'});
    assert.deepEqual(plain(conditions.tidy({...typed, op: 'in'})), {field: 'temp', op: 'in', values: ['old']});
    assert.deepEqual(plain(conditions.tidy({...typed, op: 'answered'})), {field: 'temp', op: 'answered'});
});

test('a dependent field may also ask for the band, and a box only for yes or no', () => {
    assert.deepEqual(plain(conditions.operatorsOf({compare: 'NUMBER', severity: true})),
        ['gt', 'gte', 'lt', 'lte', 'answered', 'notAnswered', 'severity']);
    assert.deepEqual(plain(conditions.operatorsOf({compare: 'OPTIONS'})), ['in', 'notIn', 'answered', 'notAnswered']);
    assert.deepEqual(plain(conditions.operatorsOf({compare: 'OPTIONS', dataType: 'checkbox'})), ['in', 'notIn']);
    assert.deepEqual(plain(conditions.tidy({field: 'temp', op: 'severity', values: ['DANGER'], value: '3'})),
        {field: 'temp', op: 'severity', values: ['DANGER']});
});
