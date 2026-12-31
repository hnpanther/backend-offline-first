const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

const source = fs.readFileSync('src/main/resources/static/js/related-alarms.js', 'utf8');

function node(attrs = {}) {
    const classes = new Set();
    return {
        textContent: '', handlers: {},
        classList: {add: c => classes.add(c), remove: c => classes.delete(c), toggle: (c, on) => (on ? classes.add(c) : classes.delete(c))},
        hidden: () => classes.has('d-none'),
        getAttribute: name => attrs[name] ?? null,
        addEventListener(type, fn) { this.handlers[type] = fn; }
    };
}

/** A page whose section waits, and a server that gives `answers` one by one (the last one repeats). */
function page(answers, pending = 'true') {
    const asked = [];
    const timers = [];
    const parts = {'[data-related-spinner]': node(), '[data-related-text]': node(), '[data-related-retry]': node()};
    const badge = node();
    const section = Object.assign(node({'data-related-url': '/log-sheets/7/related-alarms', 'data-related-pending': pending}), {
        querySelector: selector => parts[selector],
        replaceWith(fresh) { this.replacedBy = fresh; }
    });
    const window = {
        handlers: {}, enhanced: 0,
        enhanceEnterpriseTables() { this.enhanced++; },
        addEventListener(type, fn) { this.handlers[type] = fn; },
        setTimeout: (fn, ms) => { timers.push({fn, ms}); return timers.length; },
        clearTimeout: () => { timers.length = 0; },
        fetch: url => {
            const answer = answers[Math.min(asked.length, answers.length - 1)];
            asked.push(url);
            return answer === 'offline' ? Promise.reject(new Error('offline'))
                : Promise.resolve({ok: answer !== 'refused', text: () => Promise.resolve(answer)});
        },
        DOMParser: function () {
            this.parseFromString = html => ({
                querySelector: () => (html === 'waits' || html === 'done'
                    ? node({'data-related-pending': String(html === 'waits'), 'data-related-total': '3'}) : null)
            });
        }
    };
    const document = {
        querySelector: s => (s === '[data-related-badge]' ? badge : pending === 'true' ? section : null),
        importNode: n => n
    };
    vm.runInNewContext(source, {window, document});
    const waits = [];
    return {
        asked, section, window, badge, parts, waits,
        async run() {
            while (timers.length) {
                const next = timers.shift();
                waits.push(next.ms);
                next.fn();
                await new Promise(resolve => setImmediate(resolve));
            }
        }
    };
}

test('a page with nothing waiting asks nothing', async () => {
    const p = page(['done'], 'false');
    await p.run();
    assert.equal(p.asked.length, 0);
});

test('the finished section takes the place of the waiting one and its counter follows', async () => {
    const p = page(['waits', 'waits', 'done']);
    await p.run();
    assert.deepEqual(p.waits, [500, 1000, 2000]);
    assert.ok(p.section.replacedBy);
    assert.equal(p.badge.textContent, '3');
    assert.equal(p.window.enhanced, 1);
});

test('after five questions it stops and offers a button, which asks again', async () => {
    const p = page(['waits', 'waits', 'waits', 'waits', 'waits', 'done']);
    await p.run();
    assert.deepEqual(p.waits, [500, 1000, 2000, 4000, 8000]);
    assert.equal(p.parts['[data-related-retry]'].hidden(), false);
    assert.equal(p.parts['[data-related-spinner]'].hidden(), true);
    assert.equal(p.section.replacedBy, undefined);
    p.parts['[data-related-retry]'].handlers.click();
    await p.run();
    assert.equal(p.asked.length, 6);
    assert.ok(p.section.replacedBy);
});

for (const answer of ['refused', 'offline', '<html>the sign-in page</html>']) {
    test(`one question and no more when the answer is: ${answer}`, async () => {
        const p = page([answer]);
        await p.run();
        assert.equal(p.asked.length, 1);
        assert.equal(p.parts['[data-related-retry]'].hidden(), false);
    });
}

test('leaving the page ends the questions', async () => {
    const p = page(['waits']);
    p.window.handlers.pagehide();
    await p.run();
    assert.equal(p.asked.length, 0);
});
