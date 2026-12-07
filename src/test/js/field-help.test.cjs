const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

const help = fs.readFileSync('src/main/resources/static/js/field-help.js', 'utf8');
const lines = fs.readFileSync('src/main/resources/static/js/line-group.js', 'utf8');

function run(source) {
    const sandbox = {
        document: {
            querySelectorAll: () => [],
            addEventListener() {}
        }
    };
    sandbox.globalThis = sandbox;
    vm.runInNewContext(source, sandbox);
    return sandbox;
}

test('the counter counts Unicode code points, not UTF-16 units', () => {
    const sandbox = run(help);
    assert.equal(sandbox.fieldHelpCodePoints('روی گیج'), 7);
    assert.equal(sandbox.fieldHelpCodePoints('a\nب'), 3);
});

test('two rows of the same column get different hint ids', () => {
    const sandbox = run(lines);
    assert.notEqual(sandbox.lineHelpId('row-1', 'temp'), sandbox.lineHelpId('row-2', 'temp'));
    assert.equal(sandbox.lineHelpId('row-1', 'temp'), 'line-help-row-1-temp');
});
