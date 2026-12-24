/*
 * «پذیرش به‌عنوان ثبت اصلی»: which differing assets are taken from the kept submission.
 *
 * The page works without this file — every asset is ticked by the server and the server checks the
 * choice again. This keeps «all» in step with the rows and says in the dialog how many were chosen.
 */
(function () {
    'use strict';

    document.addEventListener('DOMContentLoaded', function () {
        var card = document.querySelector('[data-void-acceptance]');
        if (!card) return;
        var items = Array.from(card.querySelectorAll('[data-accept-item]:not(:disabled)'));
        var all = card.querySelector('[data-accept-all]');
        var open = card.querySelector('[data-accept-open]');
        var summary = card.querySelector('[data-accept-summary]');
        if (!all) return; // nothing differs: there is nothing to choose

        function refresh() {
            var chosen = items.filter(function (item) { return item.checked; });
            all.checked = chosen.length === items.length;
            all.indeterminate = chosen.length > 0 && chosen.length < items.length;
            open.disabled = chosen.length === 0;
            summary.textContent = chosen.length === items.length
                ? 'همهٔ موردهای متفاوت از این ثبت گرفته می‌شود (' + items.length + ' مورد).'
                : chosen.length + ' مورد از ' + items.length + ' مورد متفاوت از این ثبت گرفته می‌شود؛ بقیه مقدار فعلی را نگه می‌دارند.';
        }

        all.addEventListener('change', function () {
            items.forEach(function (item) { item.checked = all.checked; });
            refresh();
        });
        items.forEach(function (item) { item.addEventListener('change', refresh); });
        refresh();
    });
})();
