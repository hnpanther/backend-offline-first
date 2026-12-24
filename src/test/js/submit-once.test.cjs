const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

const source = fs.readFileSync('src/main/resources/static/js/submit-once.js', 'utf8');

/** A page with nothing but its two listeners. */
function page() {
    const listeners = {};
    const window = {
        document: {addEventListener: (type, fn) => { listeners[type] = fn; }},
        addEventListener: (type, fn) => { listeners[type] = fn; }
    };
    let time = 1000;
    vm.runInNewContext(source, {window, WeakMap, Date: {now: () => time}});
    const form = (method) => ({getAttribute: () => method});
    const press = (target, extra = {}) => {
        const event = {target, defaultPrevented: false, ...extra, preventDefault() { this.defaultPrevented = true; }};
        listeners.submit(event);
        return !event.defaultPrevented;
    };
    return {listeners, form, press, wait: (ms) => { time += ms; }};
}

test('the second press of the same form is held back, another form is not', () => {
    const {form, press} = page();
    const order = form('post');
    assert.equal(press(order), true);
    assert.equal(press(order), false);
    assert.equal(press(form('POST')), true);
});

test('a form whose answer never came can be sent again', () => {
    const {form, press, wait, listeners} = page();
    const order = form('post');
    press(order);
    wait(9999);
    assert.equal(press(order), false);
    wait(1);
    assert.equal(press(order), true);
    listeners.pageshow({persisted: true});
    assert.equal(press(order), true);
});

test('a filter, and a submit another script took over, are left alone', () => {
    const {form, press} = page();
    const filter = form('get');
    assert.equal(press(filter), true);
    assert.equal(press(filter), true);
    const fill = form('post');
    press(fill, {defaultPrevented: true});
    assert.equal(press(fill), true);
    assert.equal(press(form(null), {submitter: {getAttribute: () => 'post'}}), true);
});
