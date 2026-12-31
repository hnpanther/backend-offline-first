const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

const source = fs.readFileSync('src/main/resources/static/js/entry-readings.js', 'utf8');

function field(value = '') { return {value, focus() {}}; }

/** The page with its confirmation dialog and the lists of the correction dialog. */
function page({dialog = true, lists = []} = {}) {
    const parts = {'[data-decide-title]': {}, '[data-decide-text]': {}, '[data-decide-confirm]': {}};
    const form = {action: '/log-sheets/1', elements: {sourceId: field('9'), reason: field('قبلی')}};
    const modal = {
        handlers: {}, addEventListener(type, fn) { this.handlers[type] = fn; },
        querySelector: s => (s === '[data-decide-form]' ? form : parts[s])
    };
    let ready;
    const document = {
        addEventListener(type, fn) { ready = fn; },
        getElementById: () => (dialog ? modal : null),
        querySelectorAll: () => lists
    };
    vm.runInNewContext(source, {document});
    ready();
    return {modal, form, parts};
}

test('the dialog says and posts what the pressed button means, and forgets the last one', () => {
    const p = page();
    p.modal.handlers['show.bs.modal']({relatedTarget: {dataset: {
        action: '/r/take', source: '41', title: 'این ثبت معتبر شود؟', text: 'متن', confirm: 'معتبر شود', tone: 'success'}}});
    assert.equal(p.form.action, '/r/take');
    assert.equal(p.form.elements.sourceId.value, '41');
    assert.equal(p.form.elements.reason.value, '');
    assert.equal(p.parts['[data-decide-title]'].textContent, 'این ثبت معتبر شود؟');
    assert.equal(p.parts['[data-decide-confirm]'].className, 'btn btn-success');

    p.modal.handlers['show.bs.modal']({relatedTarget: {dataset: {
        action: '/r/reject', title: 'رد؟', text: '', confirm: 'رد شود', tone: 'danger'}}});
    assert.equal(p.form.action, '/r/reject');
    assert.equal(p.form.elements.sourceId.value, '', 'a rejection must not carry the source of the button before it');
});

test('a list nobody answered shows no choice, and one that was answered is left alone', () => {
    const list = found => ({selectedIndex: 0, querySelector: s => (found.includes(s) ? {} : null)});
    const required = list([]);
    const answered = list(['option[selected]']);
    const optional = list(['option[value=""]']);
    page({dialog: false, lists: [required, answered, optional]});
    assert.deepEqual([required, answered, optional].map(l => l.selectedIndex), [-1, 0, 0]);
});
