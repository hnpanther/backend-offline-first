const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

/*
 * The value under a chosen equipment parameter. The standard band is shown before anything
 * is typed, and a value outside it says warning or danger in the same words as a log sheet.
 *
 *   node --test src/test/js/line-parameter-band.test.cjs
 */
const source = fs.readFileSync('src/main/resources/static/js/line-group.js', 'utf8');
const context = {
    document: { querySelectorAll: () => [], addEventListener() {} },
    WeakMap,
    fetch: () => Promise.resolve({ ok: false, json: () => Promise.resolve([]) })
};
vm.createContext(context);
vm.runInContext(source, context);

const pressure = { dataType: 'number', validation: { warning: { min: 10, max: 20 }, danger: { max: 40 } } };

test('the standard band is shown and a value outside it is danger or warning', () => {
    const band = context.lineParameterBand(pressure);
    assert.equal(band.warningText, '10–20');
    assert.equal(band.dangerText, '≤ 40');
    assert.equal(context.lineParameterSeverity(band, '15'), 'ok');
    assert.equal(context.lineParameterSeverity(band, '25'), 'warning');
    assert.equal(context.lineParameterSeverity(band, '41'), 'danger');
});

test('a parameter already chosen on another row is taken', () => {
    const first = { value: 'pressure', classList: { contains: () => false } };
    const second = { value: '', classList: { contains: () => false } };
    const group = {
        querySelectorAll: () => [first, second]
    };
    assert.equal(context.lineParameterTaken(group, second, 'pressure'), true);
    assert.equal(context.lineParameterTaken(group, first, 'pressure'), false);
    assert.equal(context.lineParameterTaken(group, second, 'flow'), false);
});

test('a select parameter keeps its options and a danger option is danger', () => {
    const parameter = {
        dataType: 'select',
        validation: { options: ['روشن', { value: 'خاموش', label: 'خاموش' }], dangerOptions: ['خاموش'] }
    };
    assert.deepEqual(context.lineChoiceOptions(parameter).map(item => item.value), ['روشن', 'خاموش']);
    assert.equal(context.lineOptionSeverity(parameter, ''), null);
    assert.equal(context.lineOptionSeverity(parameter, 'روشن'), 'ok');
    assert.equal(context.lineOptionSeverity(parameter, 'خاموش'), 'danger');
});

test('a state gate still shows the range and does not colour the value', () => {
    const band = context.lineParameterBand({
        dataType: 'number',
        validation: { warning: { max: 20 }, danger: { max: 40 }, conditions: [{ when: { field: 'run' } }] }
    });
    assert.equal(band.warningText, '≤ 20');
    assert.equal(band.dangerMax, null);
    assert.equal(context.lineParameterSeverity(band, '41'), null);
});
