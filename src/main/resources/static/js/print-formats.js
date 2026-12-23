/** «فرمت‌های چاپ»: find a marker and copy it. Works on a plain http address, where the clipboard API does not exist. */
(function () {
    'use strict';

    const list = document.querySelector('[data-marker-list]');
    if (!list) {
        return;
    }
    const search = document.querySelector('[data-marker-search]');
    const none = document.querySelector('[data-marker-none]');
    const markers = Array.from(list.querySelectorAll('[data-marker]'));
    const headings = Array.from(list.querySelectorAll('.print-guide-group'));

    const plain = (text) => text.toLowerCase().replace(/ي/g, 'ی').replace(/ك/g, 'ک').replace(/\u200c/g, ' ');

    function filter() {
        const wanted = plain(search.value.trim());
        let shown = 0;
        markers.forEach((marker) => {
            const hit = plain(marker.dataset.marker + ' ' + marker.dataset.markerText).includes(wanted);
            marker.hidden = !hit;
            marker.classList.toggle('d-none', !hit);
            shown += hit ? 1 : 0;
        });
        headings.forEach((heading) => {
            let next = heading.nextElementSibling;
            let any = false;
            while (next && !next.classList.contains('print-guide-group')) {
                any = any || !next.hidden;
                next = next.nextElementSibling;
            }
            heading.classList.toggle('d-none', !any);
        });
        none.classList.toggle('d-none', shown > 0);
    }

    function copyByHand(text) {
        const area = document.createElement('textarea');
        area.value = text;
        area.style.position = 'fixed';
        area.style.opacity = '0';
        document.body.appendChild(area);
        area.select();
        const copied = document.execCommand('copy');
        area.remove();
        return copied;
    }

    async function copy(marker) {
        const text = marker.dataset.marker;
        let copied = false;
        if (navigator.clipboard && window.isSecureContext) {
            copied = await navigator.clipboard.writeText(text).then(() => true, () => false);
        }
        if (!copied) {
            copied = copyByHand(text);
        }
        if (copied) {
            marker.classList.add('is-copied');
            window.setTimeout(() => marker.classList.remove('is-copied'), 1200);
        }
    }

    search.addEventListener('input', filter);
    list.addEventListener('click', (event) => {
        const marker = event.target.closest('[data-marker]');
        if (marker) {
            copy(marker);
        }
    });
})();
