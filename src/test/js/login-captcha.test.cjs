const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

const source = fs.readFileSync('src/main/resources/static/js/login-captcha.js', 'utf8');

/** The login page with its picture, and a clock the test moves. */
function page(withPicture = true) {
    let time = 1000;
    const on = () => ({handlers: {}, addEventListener(type, fn) { this.handlers[type] = fn; }});
    const image = {src: '/login/captcha', getAttribute: () => '/login/captcha'};
    const button = on();
    const form = on();
    const answer = {value: '123', form, focused: 0, focus() { this.focused++; }};
    const box = {querySelector: s => (s === '[data-captcha-image]' ? image : button)};
    const document = Object.assign(on(), {
        hidden: false, querySelector: () => (withPicture ? box : null), getElementById: () => answer
    });
    const window = on();
    vm.runInNewContext(source, {document, window, Date: {now: () => time}});
    return {image, button, form, answer, document, window, later: ms => { time += ms; }};
}

test('a page that asks for no picture is left alone', () => {
    assert.deepEqual(page(false).window.handlers, {});
});

test('«تصویر جدید» asks for another picture, clears the digits and does not follow its link', () => {
    const p = page();
    let stopped = false;
    p.later(5);
    p.button.handlers.click({preventDefault: () => { stopped = true; }});
    assert.equal(stopped, true);
    assert.equal(p.image.src, '/login/captcha?t=1005');
    assert.equal(p.answer.value, '');
    assert.equal(p.answer.focused, 1);
});

test('a picture left open too long is renewed when somebody comes back, a fresh one is not', () => {
    const p = page();
    p.form.handlers.focusin();
    assert.equal(p.answer.value, '123', 'typing must not be thrown away');
    p.later(285001);
    p.document.hidden = true;
    p.document.handlers.visibilitychange();
    assert.equal(p.image.src, '/login/captcha');
    p.document.hidden = false;
    p.document.handlers.visibilitychange();
    assert.equal(p.answer.value, '');
    assert.match(p.image.src, /\?t=286001$/);
});

test('the back button shows a used picture, so it is renewed', () => {
    const p = page();
    p.window.handlers.pageshow({persisted: false});
    assert.equal(p.image.src, '/login/captcha');
    p.window.handlers.pageshow({persisted: true});
    assert.match(p.image.src, /\?t=/);
});
