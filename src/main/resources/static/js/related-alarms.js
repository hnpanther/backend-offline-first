/**
 * The alarms of a round or filing that was submitted a moment ago (roadmap §78). Loaded only by a page
 * drawn while the readings still waited to be judged: it asks for that one section again, a few times
 * and further and further apart, and puts the finished one in its place.
 */
(function () {
    'use strict';

    /** Judging takes about a second; a failed attempt is repeated after 30, which nobody waits for. */
    var DELAYS_MS = [500, 1000, 2000, 4000, 8000];
    var section = document.querySelector('[data-related-pending="true"]');
    if (!section) return;
    var url = section.getAttribute('data-related-url');
    var timer = null;
    var left = false;

    function waiting(selector) {
        return section.querySelector(selector);
    }

    function giveUp() {
        waiting('[data-related-spinner]').classList.add('d-none');
        waiting('[data-related-text]').textContent = 'بررسی آلارم‌ها هنوز تمام نشده است.';
        waiting('[data-related-retry]').classList.remove('d-none');
    }

    function start() {
        waiting('[data-related-spinner]').classList.remove('d-none');
        waiting('[data-related-text]').textContent = 'در حال بررسی آلارم‌ها…';
        waiting('[data-related-retry]').classList.add('d-none');
        ask(0);
    }

    function ask(turn) {
        if (left) return;
        if (turn >= DELAYS_MS.length) {
            giveUp();
            return;
        }
        timer = window.setTimeout(function () {
            window.fetch(url, {credentials: 'same-origin', headers: {'X-Requested-With': 'XMLHttpRequest'}})
                .then(function (response) { return response.ok ? response.text() : ''; })
                .then(function (html) {
                    if (left) return;
                    // A session that ended answers with the sign-in page: no section in it, so no more questions.
                    var fresh = new window.DOMParser().parseFromString(html, 'text/html').querySelector('[data-related-url]');
                    if (!fresh) giveUp();
                    else if (fresh.getAttribute('data-related-pending') === 'true') ask(turn + 1);
                    else show(fresh);
                })
                .catch(function () { if (!left) giveUp(); });
        }, DELAYS_MS[turn]);
    }

    function show(fresh) {
        section.replaceWith(document.importNode(fresh, true));
        var total = fresh.getAttribute('data-related-total');
        var badge = document.querySelector('[data-related-badge]');
        if (badge && total !== null) {
            badge.textContent = total;
            badge.classList.toggle('d-none', total === '0');
        }
        if (window.enhanceEnterpriseTables) window.enhanceEnterpriseTables();
    }

    window.addEventListener('pagehide', function () {
        left = true;
        window.clearTimeout(timer);
    });
    waiting('[data-related-retry]').addEventListener('click', start);
    ask(0);
})();
