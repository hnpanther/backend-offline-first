/*
 * «بررسی ثبت‌ها»: one confirmation dialog for every decision, worded by the button that opened it.
 */
(function () {
    'use strict';

    document.addEventListener('DOMContentLoaded', function () {
        var modal = document.getElementById('decideModal');
        if (modal) {
            var form = modal.querySelector('[data-decide-form]');
            modal.addEventListener('show.bs.modal', function (event) {
                var asked = event.relatedTarget.dataset;
                form.elements.kind.value = asked.kind;
                form.elements.sourceId.value = asked.source || '';
                form.elements.reason.value = '';
                modal.querySelector('[data-decide-title]').textContent = asked.title;
                modal.querySelector('[data-decide-text]').textContent = asked.text;
                var confirm = modal.querySelector('[data-decide-confirm]');
                confirm.textContent = asked.confirm;
                confirm.className = 'btn btn-' + asked.tone;
            });
            modal.addEventListener('shown.bs.modal', function () { form.elements.reason.focus(); });
        }

        // A required list with no answer has no empty option, so the browser shows its first choice as
        // though somebody had chosen it, and would post it as a correction.
        document.querySelectorAll('[data-correct-form] select:not([multiple])').forEach(function (select) {
            if (!select.querySelector('option[selected]') && !select.querySelector('option[value=""]')) {
                select.selectedIndex = -1;
            }
        });
    });
})();
