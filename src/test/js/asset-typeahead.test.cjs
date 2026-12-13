const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

/*
 * When the asset box of «پارامترهای دارایی» and «تاریخچه دارایی» starts asking the server, what it
 * sends, and what it keeps in the box after a choice (asset-typeahead.js, 2026-12-13).
 *
 *   node --test src/test/js/asset-typeahead.test.cjs
 */
const source = fs.readFileSync('src/main/resources/static/js/asset-typeahead.js', 'utf8');
const window = {};
vm.runInNewContext(source, {window});
const {suggestQuery, codeOfLabel, moveIndex} = window.AssetTypeahead;

test('nothing is asked below the minimum length', () => {
    assert.equal(suggestQuery('', 3), null);
    assert.equal(suggestQuery('P1', 3), null);
    assert.equal(suggestQuery('  P1  ', 3), null, 'spaces are not characters typed');
    assert.equal(suggestQuery(null, 3), null);
    assert.equal(suggestQuery('P-1', 3), 'P-1');
    assert.equal(suggestQuery('P-10', 4), 'P-10');
    assert.equal(suggestQuery('P-1', 4), null);
});

test('a missing or broken minimum falls back to three', () => {
    assert.equal(suggestQuery('ab', undefined), null);
    assert.equal(suggestQuery('abc', 'x'), 'abc');
});

test('Persian and Arabic-Indic digits are sent as ASCII, because codes are stored that way', () => {
    assert.equal(suggestQuery('P-۱۰۱', 3), 'P-101');
    assert.equal(suggestQuery('٢٠٣', 3), '203');
});

test('a Persian name counts letters, not bytes', () => {
    assert.equal(suggestQuery('پمپ', 3), 'پمپ');
    assert.equal(suggestQuery('پم', 3), null);
});

test('after a choice the box keeps the code alone', () => {
    assert.equal(codeOfLabel('P-101 — پمپ تغذیه ۱'), 'P-101');
    assert.equal(codeOfLabel('P-101'), 'P-101');
    assert.equal(codeOfLabel('A-1 — x — y'), 'A-1');
    assert.equal(codeOfLabel(null), '');
});

test('arrow keys wrap through the suggestions', () => {
    assert.equal(moveIndex(-1, 3, 1), 0);
    assert.equal(moveIndex(-1, 3, -1), 2);
    assert.equal(moveIndex(2, 3, 1), 0);
    assert.equal(moveIndex(0, 3, -1), 2);
    assert.equal(moveIndex(0, 0, 1), -1);
});

/*
 * Typing replaces an earlier choice (AGENTS.md #290): the server prefers assetId over q, so the
 * select's leftover id — and the parameter chosen for it — must be cleared on the first keystroke
 * that no longer matches the chosen asset's code. A minimal DOM, just what init() touches.
 */
function element(tag) {
    const handlers = {};
    const classes = new Set();
    return {
        tag, dataset: {}, attributes: {}, children: [], value: '', textContent: '', handlers,
        classList: {
            add: c => classes.add(c), remove: c => classes.delete(c), contains: c => classes.has(c),
            toggle: (c, on) => (on ? classes.add(c) : classes.delete(c))
        },
        set className(v) { v.split(/\s+/).forEach(c => classes.add(c)); },
        setAttribute(k, v) { this.attributes[k] = v; },
        addEventListener(type, fn) { handlers[type] = fn; },
        appendChild(child) { this.children.push(child); child.parentNode = this; return child; },
        insertBefore(child) { this.children.push(child); child.parentNode = this; return child; }
    };
}

function page() {
    const select = element('select');
    select.value = '479';
    select.selectedOptions = [{textContent: 'ASET-E-0104-E-M2 — AIR COOLER'}];
    const fieldKey = element('select');
    fieldKey.value = 'Discharge-Pressure';
    const form = element('form');
    form.querySelector = sel => (sel === '#asset' ? select : sel === '#field' ? fieldKey : null);
    const input = element('input');
    Object.assign(input.dataset, {suggestUrl: '/reports/options/assets', minLength: '3',
        assetSelect: '#asset', clearOnChange: '#field'});
    input.value = 'ASET-E-0104-E-M2';
    input.closest = () => form;
    input.parentNode = element('div');
    const document = {
        readyState: 'complete',
        querySelectorAll: () => [input],
        createElement: element,
        addEventListener() {}
    };
    vm.runInNewContext(source, {window: {}, document, setTimeout: () => 0, clearTimeout() {},
        fetch: () => new Promise(() => {})});
    return {input, select, fieldKey};
}

test('typing a different code clears the asset and the parameter chosen before', () => {
    const {input, select, fieldKey} = page();
    input.value = 'ASET-P-0108B';
    input.handlers.input();
    assert.equal(select.value, '', 'the old id would win over the typed code on the server');
    assert.equal(fieldKey.value, '');
});

test('the box still showing the chosen code keeps the choice', () => {
    const {input, select, fieldKey} = page();
    input.value = ' ASET-E-0104-E-M2 ';
    input.handlers.input();
    assert.equal(select.value, '479');
    assert.equal(fieldKey.value, 'Discharge-Pressure');
});
