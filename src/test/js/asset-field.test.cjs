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
            readyState: 'complete',
            addEventListener() {},
            querySelectorAll: () => [],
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

/* The equipment's state under a form's equipment field (V92). */
function cardField(posted, url = '/forms/7/asset-card?fieldKey=pump') {
    const node = element();
    const slot = element();
    slot.innerHTML = '';
    slot.replaceChildren = function () { this.children = []; this.innerHTML = ''; };
    const hidden = { value: posted };
    if (url) node.attributes['data-asset-card-url'] = url;
    node.querySelector = (selector) => (selector === '.asset-card-slot' ? slot
        : selector === '.asset-posted' ? hidden : null);
    return { node, slot, hidden };
}

const page = (html, extra = {}) => ({ ok: true, redirected: false, text: () => Promise.resolve(html), ...extra });

test('a field whose author did not ask for the card never calls the server', async () => {
    const calls = [];
    const picker = load((url) => { calls.push(url); return Promise.resolve(page('x')); });
    await picker.showCard(cardField('id:5', null).node);
    assert.equal(calls.length, 0);
});

test('the card is asked for by id and drawn; equipment the server has not identified asks nothing', async () => {
    const calls = [];
    const picker = load((url) => { calls.push(url); return Promise.resolve(page('<b>P-1</b>')); });
    const known = cardField('id:5');
    await picker.showCard(known.node);
    assert.deepEqual(calls, ['/forms/7/asset-card?fieldKey=pump&assetId=5']);
    assert.equal(known.slot.innerHTML, '<b>P-1</b>');
    await picker.showCard(cardField('code:P-9').node);
    await picker.showCard(cardField('').node);
    assert.equal(calls.length, 1);
});

test('the answer for equipment chosen earlier is not drawn over the later one', async () => {
    const answers = { 5: deferred(), 6: deferred() };
    const picker = load((url) => answers[url.slice(-1)].promise);
    const { node, slot, hidden } = cardField('id:5');
    const first = picker.showCard(node);
    hidden.value = 'id:6';
    const second = picker.showCard(node);
    answers[6].resolve(page('six'));
    await second;
    answers[5].resolve(page('five'));
    await first;
    assert.equal(slot.innerHTML, 'six');
});

test('a failure and an ended session are one line with a second try, never a sign-in page in the form', async () => {
    for (const answer of [page('', { ok: false }), page('<form>login</form>', { redirected: true })]) {
        const picker = load(() => Promise.resolve(answer));
        const { node, slot } = cardField('id:5');
        await picker.showCard(node);
        assert.equal(slot.innerHTML, '');
        assert.equal(slot.children.length, 2);
        assert.match(slot.children[1].className, /asset-card-retry/);
    }
});
