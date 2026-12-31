/** «امنیت ورود»: the message as it will arrive, and a question before a door stops asking for the code. */
(function () {
    'use strict';

    var form = document.querySelector('[data-otp-settings]');
    if (!form) return;
    var DOORS = { PANEL: ['پنل'], TABLET: ['تبلت'], BOTH: ['پنل', 'تبلت'] };
    var message = document.getElementById('otpMessage');
    var preview = form.querySelector('[data-otp-preview]');
    var parts = form.querySelector('[data-otp-parts]');

    /** Persian text goes out in 16-bit units: 70 in a single message, 67 in each part of a longer one. */
    function messageParts(text) {
        var unicode = /[^\x00-\x7f]/.test(text);
        var single = unicode ? 70 : 160;
        return text.length <= single ? 1 : Math.ceil(text.length / (unicode ? 67 : 153));
    }

    function show() {
        var values = { name: 'علی رضایی', code: '123456', minutes: preview.getAttribute('data-minutes') };
        var text = message.value.replace(/\{([^{}]*)}/g, function (marker, name) {
            return Object.prototype.hasOwnProperty.call(values, name) ? values[name] : marker;
        });
        preview.textContent = text;
        parts.textContent = 'با پیامک: ' + text.length + ' نویسه، ' + messageParts(text) + ' بخش';
    }

    message.addEventListener('input', show);
    show();

    form.addEventListener('submit', function (event) {
        var users = Number(form.getAttribute('data-users'));
        var chosen = DOORS[document.getElementById('otpScope').value] || [];
        var lost = (DOORS[form.getAttribute('data-saved-scope')] || []).filter(function (door) { return chosen.indexOf(door) < 0; });
        if (lost.length && users > 0
                && !window.confirm('از این پس ' + users + ' کاربر در ورود به ' + lost.join(' و ') + ' فقط رمز عبور وارد می‌کنند. ادامه می‌دهید؟')) {
            event.preventDefault();
        }
    });
})();
