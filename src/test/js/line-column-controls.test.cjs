const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

/*
 * A line-group column shows فهرست مرجع, گزینه‌ها, پوشش تجهیز, فقط آنلاین and مقدار پارامتر
 * only for the type that uses them.
 *
 *   node --test src/test/js/line-column-controls.test.cjs
 */
const source = fs.readFileSync('src/main/resources/static/js/line-group-editor.js', 'utf8');
const context = {
    document: { querySelectorAll: () => [], addEventListener() {} }
};
vm.createContext(context);
vm.runInContext(source, context);

function visible(type, kind) {
    return context.lineColumnControls(type, kind);
}

test('a text column on an asset-parameter group offers only the parameter-value tick', () => {
    const controls = visible('text', 'ASSET_PARAMETERS');
    assert.equal(controls.list, false);
    assert.equal(controls.options, false);
    assert.equal(controls.coverage, false);
    assert.equal(controls.online, false);
    assert.equal(controls.follows, true);
});

test('each column type enables only its own controls', () => {
    assert.equal(visible('select', 'FREE').options, true);
    assert.equal(visible('select', 'FREE').list, false);
    assert.equal(visible('select', 'FREE').coverage, false);
    assert.equal(visible('select', 'FREE').follows, false);
    assert.equal(visible('select', 'ASSET_PARAMETERS').follows, true);
    assert.equal(visible('lookup', 'ASSET_PARAMETERS').list, true);
    assert.equal(visible('lookup', 'ASSET_PARAMETERS').online, true);
    assert.equal(visible('lookup', 'ASSET_PARAMETERS').options, false);
    assert.equal(visible('lookup', 'ASSET_PARAMETERS').follows, false);
    assert.equal(visible('lookupmulti', 'FREE').list, true);
    assert.equal(visible('asset', 'FREE').coverage, true);
    assert.equal(visible('asset', 'FREE').online, true);
    assert.equal(visible('asset', 'FREE').options, false);
    assert.equal(visible('number', 'ASSET_PARAMETERS').follows, true);
    assert.equal(visible('number', 'ASSET_PARAMETERS').options, false);
    assert.equal(visible('image', 'ASSET_PARAMETERS').follows, false);
    assert.equal(visible('checkbox', 'FREE').follows, false);
});

test('only an asset column offers the plant-wide online search tick', () => {
    assert.equal(visible('asset', 'FREE').plantWide, true);
    assert.equal(visible('asset', 'ASSET_PARAMETERS').plantWide, true);
    for (const type of ['text', 'textarea', 'number', 'select', 'checkbox', 'lookup', 'lookupmulti', 'image']) {
        assert.equal(visible(type, 'FREE').plantWide, false, type);
    }
});
