const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

/*
 * panel-edit-dialog.js — opening a list row's edit dialog without rendering the list again.
 *
 * What no server-side test can see: that every way of failing ends with the browser following
 * the ordinary ?editId= link (the behaviour before the script), and that a new-tab click is never
 * swallowed.
 *
 *   node --test src/test/js/panel-edit-dialog.test.cjs
 */
const source = fs.readFileSync('src/main/resources/static/js/panel-edit-dialog.js', 'utf8');

function harness({fetchResult, bootstrap = true, dialog = true} = {}) {
    const followed = [];
    const shown = [];
    const content = {innerHTML: ''};
    const dialogEl = dialog ? {querySelector: sel => (sel === '.modal-content' ? content : null)} : null;
    const attributes = {
        'data-edit-fragment-url': '/asset-entries/5/edit-form',
        'data-edit-dialog': '#editModal'
    };
    const classes = new Set();
    const link = {
        href: '/asset-entries?editId=5&classId=3',
        getAttribute: name => (name in attributes ? attributes[name] : null),
        setAttribute: (name, value) => { attributes[name] = value; },
        removeAttribute: name => { delete attributes[name]; },
        classList: {add: c => classes.add(c), remove: c => classes.delete(c)}
    };
    let clickHandler;
    const window = {
        location: {assign: url => followed.push(url)},
        fetch: fetchResult === undefined ? undefined : () => fetchResult(),
        bootstrap: bootstrap ? {Modal: {getOrCreateInstance: el => ({show: () => shown.push(el)})}} : undefined
    };
    const document = {
        querySelector: sel => (sel === '#editModal' ? dialogEl : null),
        addEventListener: (type, handler) => { if (type === 'click') clickHandler = handler; }
    };
    vm.runInNewContext(source, {window, document, Promise, Error, Boolean});
    return {api: window.PanelEditDialog, link, content, followed, shown, attributes, classes, click: e => clickHandler(e)};
}

function response(status, body, redirected = false) {
    return Promise.resolve({ok: status >= 200 && status < 300, status, redirected, text: () => Promise.resolve(body)});
}

test('the form is put into the dialog and the dialog is shown', async () => {
    const h = harness({fetchResult: () => response(200, '<form>ویرایش دارایی</form>')});
    assert.equal(await h.api.open(h.link), 'dialog');
    assert.equal(h.content.innerHTML, '<form>ویرایش دارایی</form>');
    assert.equal(h.shown.length, 1);
    assert.deepEqual(h.followed, []);
    assert.equal(h.attributes['aria-busy'], undefined, 'the busy mark is cleared');
    assert.equal(h.classes.size, 0);
});

test('a session that ended follows the link instead of showing the sign-in page in the dialog', async () => {
    const h = harness({fetchResult: () => response(200, '<html>login</html>', true)});
    assert.equal(await h.api.open(h.link), 'followed');
    assert.deepEqual(h.followed, ['/asset-entries?editId=5&classId=3']);
    assert.equal(h.content.innerHTML, '');
});

test('a refusal or a missing asset follows the link', async () => {
    for (const status of [403, 404, 500]) {
        const h = harness({fetchResult: () => response(status, 'error')});
        assert.equal(await h.api.open(h.link), 'followed', String(status));
        assert.equal(h.shown.length, 0);
    }
});

test('a network failure follows the link', async () => {
    const h = harness({fetchResult: () => Promise.reject(new TypeError('offline'))});
    assert.equal(await h.api.open(h.link), 'followed');
    assert.equal(h.followed.length, 1);
});

test('without fetch, Bootstrap or the dialog the link is followed at once', async () => {
    assert.equal(await harness({fetchResult: undefined}).api.open(harness().link), 'followed');
    const noBootstrap = harness({fetchResult: () => response(200, 'x'), bootstrap: false});
    assert.equal(await noBootstrap.api.open(noBootstrap.link), 'followed');
    const noDialog = harness({fetchResult: () => response(200, 'x'), dialog: false});
    assert.equal(await noDialog.api.open(noDialog.link), 'followed');
});

test('a new-tab or middle click is left to the browser', () => {
    const h = harness({fetchResult: () => response(200, 'x')});
    const plain = {button: 0, defaultPrevented: false};
    assert.equal(h.api.shouldIntercept(plain, h.link), true);
    assert.equal(h.api.shouldIntercept({...plain, ctrlKey: true}, h.link), false);
    assert.equal(h.api.shouldIntercept({...plain, metaKey: true}, h.link), false);
    assert.equal(h.api.shouldIntercept({...plain, shiftKey: true}, h.link), false);
    assert.equal(h.api.shouldIntercept({...plain, button: 1}, h.link), false);
    assert.equal(h.api.shouldIntercept({...plain, defaultPrevented: true}, h.link), false);
    assert.equal(h.api.shouldIntercept(plain, null), false);
});

test('a click on a marked link is taken over and does not navigate', async () => {
    let prevented = false;
    const h = harness({fetchResult: () => response(200, '<form></form>')});
    h.click({button: 0, target: {closest: () => h.link}, preventDefault: () => { prevented = true; }});
    assert.equal(prevented, true);
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(h.shown.length, 1);
    assert.deepEqual(h.followed, []);
});

test('a second click while the form is loading does not start a second request', async () => {
    let calls = 0;
    const h = harness({fetchResult: () => { calls += 1; return response(200, '<form></form>'); }});
    const first = h.api.open(h.link);
    const second = h.api.open(h.link);
    await Promise.all([first, second]);
    assert.equal(calls, 1);
});
