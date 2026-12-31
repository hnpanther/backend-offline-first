const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

/*
 * The people pickers of «واحدهای عملیاتی» search the server (issue R-69), so the page no longer
 * holds everybody. What must not follow from that: a member the search never shows — inactive, or
 * past the first results — being dropped when the unit is saved.
 *
 *   node --test src/test/js/user-picker.test.cjs
 */
const source = fs.readFileSync('src/main/resources/static/js/user-picker.js', 'utf8');

/** Just enough of a DOM for the picker: elements by class, children, listeners. */
function element() {
    const byClass = {};
    let html = '';
    return {
        dataset: {}, children: [], listeners: {}, value: '', classList: {add() {}, remove() {}},
        get innerHTML() { return html; },
        set innerHTML(v) { html = v; this.children = []; },
        set textContent(v) { html = String(v).replace(/&/g, '&amp;').replace(/</g, '&lt;'); },
        appendChild(c) { this.children.push(c); },
        addEventListener(type, fn) { this.listeners[type] = fn; },
        querySelector(selector) { return byClass[selector] ??= element(); },
        closest() { return this; }, contains: () => false, focus() {}, blur() {}
    };
}

function picker(selected, known, fetch) {
    const root = element();
    root.dataset = {name: 'operatorIds', selected, optionsUrl: '/operational-units/options/users'};
    const document = {
        createElement: element, addEventListener() {}, querySelectorAll: () => [root],
        getElementById: () => ({textContent: JSON.stringify(known)})
    };
    const window = {};
    vm.runInNewContext(source, {window, document, fetch, setTimeout, clearTimeout, encodeURIComponent, console});
    window.initUserPickers();
    return {
        picker: root._userPicker,
        posted: () => root.querySelector('.user-picker__hidden').children.map(i => i.value),
        chips: () => root.querySelector('.user-picker__chips').children.map(c => c.innerHTML),
        dropdown: () => root.querySelector('.user-picker__dropdown')
    };
}
const answer = users => Promise.resolve({ok: true, json: async () => users});
const user = (id, extra = {}) => ({id, label: 'کاربر ' + id, username: 'u' + id, active: true, ...extra});

test('members stay chosen and named whatever the search returns', async () => {
    const page = picker('1,2,3', [user('1'), user('2', {active: false})], () => answer([user('9')]));
    await page.picker.search();
    page.picker.toggle('9');
    assert.deepEqual(page.posted(), ['1', '2', '3', '9']);
    assert.equal(page.chips().length, 4);
    assert.match(page.chips()[1], /کاربر 2/);
    assert.match(page.chips()[2], />3</, 'a member with no known name is shown by id, not hidden');
});

test('a slow older answer does not replace a newer one', async () => {
    const waiting = [];
    const page = picker('', [], () => new Promise(resolve => waiting.push(resolve)));
    const first = page.picker.search();
    const second = page.picker.search();
    waiting[1]({ok: true, json: async () => [user('2')]});
    await second;
    waiting[0]({ok: true, json: async () => [user('1')]});
    await first;
    assert.deepEqual(page.picker.filtered.map(u => u.id), ['2']);
});

test('a failed search says so and loses nothing', async () => {
    const page = picker('1', [user('1')], () => Promise.resolve({ok: false, status: 500}));
    await page.picker.search();
    assert.match(page.dropdown().innerHTML, /جستجو ممکن نشد/);
    assert.deepEqual(page.posted(), ['1']);
});

test('a name is text, never markup', async () => {
    const page = picker('1', [user('1', {label: '<img src=x>'})], () => answer([user('2', {label: '<b>x'})]));
    await page.picker.search();
    assert.doesNotMatch(page.chips()[0], /<img/);
    assert.doesNotMatch(page.dropdown().children[0].innerHTML, /<b>/);
});
