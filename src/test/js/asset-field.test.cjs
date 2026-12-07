const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

/*
 * The panel's asset picker (asset-field.js). Two things no server test can see:
 * a plant-wide field does not ask the server about one character, and an answer that
 * arrives after a newer keystroke is not drawn over the newer one.
 *
 *   node --test src/test/js/asset-field.test.cjs
 */
const source = fs.readFileSync('src/main/resources/static/js/asset-field.js', 'utf8');

function classList() {
    const set = new Set();
    return {
        add: (name) => set.add(name),
        remove: (name) => set.delete(name),
        toggle: (name, on) => (on ? set.add(name) : set.delete(name)),
        contains: (name) => set.has(name)
    };
}

function element() {
    const node = {
        children: [],
        classList: classList(),
        attributes: {},
        textContent: '',
        setAttribute(name, value) { this.attributes[name] = value; },
        getAttribute(name) { return name in this.attributes ? this.attributes[name] : null; },
        appendChild(child) { this.children.push(child); return child; },
        replaceChildren() { this.children = []; },
        get childElementCount() { return this.children.length; }
    };
    return node;
}

function load(fetchImpl) {
    const context = {
        document: {
            addEventListener() {},
            createElement: () => element(),
            createTextNode: (text) => ({ text })
        },
        window: { setTimeout, clearTimeout },
        fetch: fetchImpl,
        encodeURIComponent
    };
    context.globalThis = context;
    vm.createContext(context);
    vm.runInContext(source, context);
    return context.PanelAssetField;
}

function field(scope) {
    const node = element();
    const results = element();
    const feedback = element();
    node.attributes['data-asset-url'] = '/forms/7/assets?fieldKey=pump';
    node.attributes['data-asset-scope'] = scope;
    node.querySelector = (selector) => (selector === '.asset-results' ? results
        : selector === '.asset-feedback' ? feedback : null);
    return { node, results, feedback };
}

function deferred() {
    let resolve;
    const promise = new Promise((r) => { resolve = r; });
    return { promise, resolve };
}

const flush = () => new Promise((r) => setImmediate(r));

test('a plant-wide field does not search for one character', async () => {
    const calls = [];
    const picker = load((url) => { calls.push(url); return Promise.resolve({ ok: true, json: () => [] }); });
    const { node, feedback } = field('ALL_ACTIVE');
    picker.search(node, 'P');
    await flush();
    assert.equal(calls.length, 0);
    assert.match(feedback.textContent, /دو نویسه/);
    picker.search(node, 'P-');
    await flush();
    assert.deepEqual(calls, ['/forms/7/assets?fieldKey=pump&q=P-']);
});

test('a field with ordinary coverage still searches one character', async () => {
    const calls = [];
    const picker = load((url) => { calls.push(url); return Promise.resolve({ ok: true, json: () => [] }); });
    picker.search(field('COVERAGE').node, 'P');
    await flush();
    assert.equal(calls.length, 1);
});

test('an answer overtaken by a newer keystroke is dropped', async () => {
    const slow = deferred();
    const fast = deferred();
    const answers = [slow.promise, fast.promise];
    const picker = load(() => answers.shift());
    const { node, results } = field('ALL_ACTIVE');
    picker.search(node, 'PU');
    picker.search(node, 'PUMP-1');
    fast.resolve({ ok: true, json: () => [{ assetId: 2, code: 'PUMP-1', label: 'new' }] });
    await flush();
    slow.resolve({ ok: true, json: () => [{ assetId: 1, code: 'PU-9', label: 'old' }, { assetId: 3, code: 'PU-8', label: 'old' }] });
    await flush();
    assert.equal(results.childElementCount, 1);
    assert.equal(results.children[0].attributes['data-id'], '2');
});

test('clearing the box drops an answer still on its way', async () => {
    const pending = deferred();
    const picker = load(() => pending.promise);
    const { node, results } = field('COVERAGE');
    picker.search(node, 'PUMP');
    picker.search(node, '');
    pending.resolve({ ok: true, json: () => [{ assetId: 1, code: 'PUMP', label: 'x' }] });
    await flush();
    assert.equal(results.childElementCount, 0);
});

test('the empty-result message names how far the field searched', () => {
    const picker = load(() => Promise.resolve({ ok: true, json: () => [] }));
    assert.match(picker.noHitMessage(field('ALL_ACTIVE').node), /کارخانه/);
    assert.match(picker.noHitMessage(field('COVERAGE').node), /محدودهٔ این فیلد/);
});
