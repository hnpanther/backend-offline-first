/** The picture of the login page: «تصویر جدید», and a new one when the page was left open too long. */
(function () {
    'use strict';

    var box = document.querySelector('[data-login-captcha]');
    if (!box) return;
    var image = box.querySelector('[data-captcha-image]');
    var answer = document.getElementById('captchaAnswer');
    var address = image.getAttribute('src');
    /** A little less than the server keeps it (CaptchaStore.VALID_SECONDS). */
    var STALE_AFTER_MS = 285000;
    var shownAt = Date.now();

    function renew() {
        shownAt = Date.now();
        answer.value = '';
        image.src = address + (address.indexOf('?') < 0 ? '?' : '&') + 't=' + shownAt;
    }

    function renewIfStale() {
        if (Date.now() - shownAt > STALE_AFTER_MS) renew();
    }

    box.querySelector('[data-captcha-new]').addEventListener('click', function (event) {
        event.preventDefault();
        renew();
        answer.focus();
    });
    // When somebody comes back to the page, and not by a timer: an open page asks the server for nothing.
    document.addEventListener('visibilitychange', function () {
        if (!document.hidden) renewIfStale();
    });
    answer.form.addEventListener('focusin', renewIfStale);
    // The browser's back button shows a page whose picture is already used up.
    window.addEventListener('pageshow', function (event) {
        if (event.persisted) renew();
    });
})();
