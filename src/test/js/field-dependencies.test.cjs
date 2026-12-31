const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

const sandbox = {};
sandbox.globalThis = sandbox;
vm.runInNewContext(fs.readFileSync('src/main/resources/static/js/field-dependencies.js', 'utf8'), sandbox);
const {evaluate} = sandbox.FieldDependencies;
const vectors = JSON.parse(fs.readFileSync('src/test/resources/field-rule-vectors.json', 'utf8'));

/** The panel's fill pages answer the cases the server and the tablet answer. */
for (const c of vectors.dependencies) {
    test('dependency: ' + c.name, () => {
        const state = evaluate(c.fields, c.answers);
        const keys = c.fields.map((f) => f.key);
        assert.deepEqual(keys.filter((k) => !state.asked(k)), c.notAsked);
        assert.deepEqual(keys.filter((k) => state.required(k)), c.required);
    });
}

/** Its reading of a band, through a field that is shown only for that verdict. */
for (const c of vectors.severity.filter((v) => v.dataType !== 'calculated')) {
    test('band: ' + c.name, () => {
        const siblings = Object.keys(c.siblings || {}).filter((k) => k !== 'measured');
        const fields = [{key: 'measured', dataType: c.dataType, validation: c.validation}]
            .concat(siblings.map((key) => ({key, dataType: 'text'})),
                ['OK', 'WARNING', 'DANGER'].map((verdict) => ({key: '?' + verdict, dataType: 'text', validation: {dependsOn:
                    {v: 1, effect: 'SHOW', match: 'ALL', when: [{field: 'measured', op: 'severity', values: [verdict]}]}}})));
        const state = evaluate(fields, {...(c.siblings || {}), measured: c.value});
        const shown = ['OK', 'WARNING', 'DANGER'].filter((v) => state.asked('?' + v));
        const blank = c.value === null || c.value === undefined || (typeof c.value === 'string' && !c.value.trim())
            || (Array.isArray(c.value) && !c.value.length);
        assert.deepEqual(shown, blank ? [] : [c.expect.toUpperCase()]);
    });
}
