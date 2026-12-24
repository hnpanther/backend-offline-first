/*
 * «عذر موجه» (V79): the reason with its explanation, and the dialogs of the events page.
 *
 * Without this script the server still refuses a missing reason or an unexplained «سایر»; here it is
 * said before the page is left. On the fill page the fields sit inside the completion form, so they
 * carry no native `required` — «تأیید نهایی» must not be stopped by them — and are checked only when
 * «پایان ناتمام» itself is pressed.
 */
(function () {
    'use strict';

    function check(fields) {
        var reason = fields.querySelector('[data-excuse-reason]');
        var comment = fields.querySelector('[data-excuse-comment]');
        var chosen = reason.selectedOptions[0];
        var needsComment = !!chosen && chosen.dataset.needsComment === 'true';
        var noReason = !reason.value;
        var noComment = needsComment && !comment.value.trim();
        reason.classList.toggle('is-invalid', noReason);
        comment.classList.toggle('is-invalid', noComment);
        if (noReason) reason.focus(); else if (noComment) comment.focus();
        return !noReason && !noComment;
    }

    document.addEventListener('DOMContentLoaded', function () {
        document.querySelectorAll('[data-excuse-fields]').forEach(function (fields) {
            var reason = fields.querySelector('[data-excuse-reason]');
            var comment = fields.querySelector('[data-excuse-comment]');
            reason.addEventListener('change', function () {
                var chosen = reason.selectedOptions[0];
                var needed = !!chosen && chosen.dataset.needsComment === 'true';
                fields.querySelector('[data-excuse-optional]').textContent = needed ? '(لازم)' : '(اختیاری)';
                reason.classList.remove('is-invalid');
                comment.classList.remove('is-invalid');
            });
            var form = fields.closest('form');
            if (!form) return;
            // Capture: before the fill page's own submit handler, which starts saving.
            form.addEventListener('submit', function (event) {
                var button = event.submitter;
                var optional = form.hasAttribute('data-excuse-optional-form');
                if (optional && !(button && button.hasAttribute('data-excuse-submit'))) return;
                if (check(fields)) return;
                event.preventDefault();
                event.stopImmediatePropagation();
            }, true);
        });

        // One dialog for all rows of the events table: which event it is about comes from the button.
        document.querySelectorAll('[data-event-dialog]').forEach(function (dialog) {
            dialog.addEventListener('show.bs.modal', function (event) {
                var button = event.relatedTarget;
                if (!button) return;
                dialog.querySelector('form').action = button.dataset.action;
                dialog.querySelector('[data-event-title]').textContent = button.dataset.title;
            });
        });
    });
})();
