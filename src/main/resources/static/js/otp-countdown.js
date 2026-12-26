/** The two clocks of the one-time code page: how long the code lives, and when another may be asked for. */
(function () {
    'use strict';

    var started = Date.now();
    var valid = document.querySelector('[data-otp-valid]');
    var resend = document.querySelector('[data-otp-resend]');

    function left(element) {
        return Math.max(0, Number(element.getAttribute('data-seconds')) - Math.floor((Date.now() - started) / 1000));
    }

    function clock(seconds) {
        var text = Math.floor(seconds / 60) + ':' + String(seconds % 60).padStart(2, '0');
        return text.replace(/\d/g, function (digit) { return '۰۱۲۳۴۵۶۷۸۹'[digit]; });
    }

    function show() {
        var seconds = left(valid);
        valid.textContent = seconds > 0 ? valid.getAttribute('data-before') + clock(seconds) : valid.getAttribute('data-over');
        var wait = left(resend);
        // An expired sign-in has nothing to send another code for.
        resend.disabled = wait > 0 || seconds === 0;
        resend.textContent = resend.getAttribute('data-label') + (wait > 0 && seconds > 0 ? ' (' + clock(wait) + ')' : '');
    }

    show();
    setInterval(show, 1000);
})();
