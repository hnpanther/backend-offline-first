/**
 * One press, one request. A double click on a submit button posts the form twice: the browser
 * abandons the first answer, but the server has done the work — two work orders, two rounds.
 *
 * Every POST form of the panel is covered. The page normally leaves within a moment; when it does
 * not (an answer that is a download, a server that went away) the form can be sent again after
 * HOLD_MS, and at once when the reader comes back to the page.
 */
(function (root) {
    'use strict';

    var HOLD_MS = 10000;

    function create(now) {
        var sentAt = new WeakMap();
        return {
            /** True when this submit should go; false when the same form was just sent. */
            allows: function (form) {
                var last = sentAt.get(form);
                if (last != null && now() - last < HOLD_MS) return false;
                sentAt.set(form, now());
                return true;
            },
            forget: function () { sentAt = new WeakMap(); }
        };
    }

    root.SubmitOnce = {create: create, HOLD_MS: HOLD_MS};
    if (!root.document) return;

    var guard = create(function () { return Date.now(); });
    // On the document, after the form's own handlers: one that opened a dialog or sent the form
    // itself has prevented the submit, and has not been sent.
    root.document.addEventListener('submit', function (event) {
        var button = event.submitter;
        var method = (button && button.getAttribute('formmethod')) || event.target.getAttribute('method') || 'get';
        if (event.defaultPrevented || method.toLowerCase() !== 'post') return;
        if (!guard.allows(event.target)) event.preventDefault();
    });
    root.addEventListener('pageshow', function (event) { if (event.persisted) guard.forget(); });
})(typeof window === 'undefined' ? globalThis : window);
