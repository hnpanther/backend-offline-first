const {test, afterEach} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const source = fs.readFileSync('src/main/resources/static/js/persian-datetime-picker.js', 'utf8');
const library = fs.readFileSync('src/main/resources/static/vendor/mds-bs-datetimepicker/mds.bs.datetimepicker.js', 'utf8');

const ownZone = process.env.TZ;
afterEach(() => {
    if (ownZone === undefined) delete process.env.TZ; else process.env.TZ = ownZone;
});

/** The panel script around one field, with a library stub that keeps the chosen date. */
function open(browserZone, now, value) {
    process.env.TZ = browserZone;
    const clock = {now: Date.parse(now)};
    class BrowserDate extends Date {
        constructor(...args) { if (args.length) super(...args); else super(clock.now); }
        static now() { return clock.now; }
    }
    const events = {}, ready = [], drawn = [];
    const text = {addEventListener: (name, run) => { events[name] = run; }, classList: {add() {}, remove() {}}};
    const hidden = {value: value || ''};
    const container = {
        querySelector: selector => selector === '.persian-datetime-text' ? text : hidden,
        getAttribute: () => null, setAttribute() {}, closest: () => null
    };
    const document = {
        addEventListener: (name, run) => ready.push(run),
        querySelectorAll: selector => selector === '.persian-datetime' ? [container] : []
    };
    let picker;
    class Picker {
        constructor(element, options) {
            picker = this;
            this.setting = {selectedDate: options.selectedDate || null, selectedDateToShow: options.selectedDateToShow || null};
        }
        getSelectedDate() { return this.setting.selectedDate; }
        getBsPopoverInstance() { return {setContent: content => drawn.push(content)}; }
        getPopoverHeaderTitle(setting) { return fields(setting.selectedDateToShow); }
        getDateTimePickerBodyHtml(setting) { return fields(setting.selectedDateToShow); }
    }
    const window = {};
    vm.runInNewContext(source, {window, document, WeakSet, Intl, Date: BrowserDate, Math, String, parseInt, isNaN,
        mds: {MdsPersianDateTimePicker: Picker}});
    ready.forEach(run => run());
    return {window, clock, hidden, events, drawn, picker};
}

function fields(date) {
    return [date.getFullYear(), date.getMonth() + 1, date.getDate(), date.getHours(), date.getMinutes()].join(' ');
}

for (const zone of ['Asia/Tokyo', 'Asia/Tehran', 'UTC', 'America/Los_Angeles']) {
    test('a browser in ' + zone + ' opens an empty field on the site time and posts what was picked', () => {
        const page = open(zone, '2026-12-24T10:00:00+03:30');
        assert.equal(fields(page.window.persianDateTimeNow()), '2026 12 24 10 0');
        page.events['show.bs.popover']();
        assert.equal(page.drawn[0]['.popover-body'], '2026 12 24 10 0');
        page.picker.setting.selectedDate = new Date(2026, 11, 24, 12, 0);
        page.events['hidden.bs.popover']();
        assert.equal(page.hidden.value, '2026-12-24T12:00');
    });

    test('a browser in ' + zone + ' keeps a stored value as it is', () => {
        assert.equal(open(zone, '2026-12-24T10:00:00+03:30', '2026-12-24T08:15').hidden.value, '2026-12-24T08:15');
        assert.equal(open(zone, '2026-12-24T10:00:00+03:30', String(Date.parse('2026-12-24T08:15+03:30'))).hidden.value,
            '2026-12-24T08:15', 'an old epoch value');
    });
}

test('a page left open offers the hour at opening, and a chosen value is not moved', () => {
    const page = open('Asia/Tokyo', '2026-12-24T10:00:00+03:30');
    page.clock.now += 90 * 60000;
    page.events['show.bs.popover']();
    assert.equal(page.drawn[0]['.popover-body'], '2026 12 24 11 30');
    page.picker.setting.selectedDate = new Date(2026, 11, 24, 12, 0);
    page.events['show.bs.popover']();
    assert.equal(page.drawn.length, 1);
});

test('the bundled library never reads the browser clock by itself', () => {
    assert.equal((library.match(/new Date(?=[^(\w$])|new Date\(\)|Date\.now/g) || []).filter(Boolean).length,
        (library.match(/bare "new Date"/g) || []).length, 'only the note in its header names it');
    assert.ok(library.includes('persianDateTimeNow()'));
});
