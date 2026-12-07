/*
 * Panel picker for an asset form field. Posts one hidden value the server already understands:
 * id:12, code:P-1 or tag:NFC-9. A keyboard-wedge scanner types into the search box; Enter runs
 * the same search as typing. NFC and camera scan belong to the tablet, where the field's
 * selected sources are honoured. This script never downloads a directory.
 */
(function () {
    'use strict';

    var DEBOUNCE_MS = 250;
    /** The server searches the whole plant only from this many characters (V56). */
    var PLANT_WIDE_MIN_LENGTH = 2;

    function plantWide(field) {
        return !!field && field.getAttribute('data-asset-scope') === 'ALL_ACTIVE';
    }

    /** What an empty result means depends on how far the field searches. */
    function noHitMessage(field) {
        return plantWide(field)
            ? 'تجهیز فعالی با این عبارت در کارخانه پیدا نشد.'
            : 'تجهیزی در محدودهٔ این فیلد پیدا نشد.';
    }

    function fieldOf(node) {
        return node && node.closest ? node.closest('.asset-field') : null;
    }

    function feedback(field, message) {
        var slot = field.querySelector('.asset-feedback');
        if (!slot) return;
        slot.textContent = message || '';
        slot.classList.toggle('d-none', !message);
        slot.classList.toggle('text-danger', !!message);
    }

    function choose(field, hit) {
        var hidden = field.querySelector('.asset-posted');
        if (!hidden || !hit) return;
        if (hit.assetId != null) hidden.value = 'id:' + hit.assetId;
        else if (hit.code) hidden.value = 'code:' + hit.code;
        else if (hit.tag) hidden.value = 'tag:' + hit.tag;
        var current = field.querySelector('.asset-current');
        if (!current) {
            current = document.createElement('div');
            current.className = 'asset-current small mb-1';
            field.insertBefore(current, field.querySelector('.asset-search'));
        }
        current.replaceChildren();
        current.appendChild(document.createTextNode(hit.label || hit.code || ''));
        if (hit.code) {
            current.appendChild(document.createTextNode(' '));
            var id = document.createElement('bdi');
            id.dir = 'ltr';
            id.className = 'text-muted';
            id.textContent = hit.code;
            current.appendChild(id);
        }
        var clear = document.createElement('button');
        clear.type = 'button';
        clear.className = 'btn btn-link btn-sm p-0 asset-clear';
        clear.textContent = 'حذف';
        current.appendChild(document.createTextNode(' '));
        current.appendChild(clear);
        field.querySelector('.asset-results').classList.add('d-none');
        field.querySelector('.asset-search').value = '';
        feedback(field, '');
    }

    // A click on the label lands on a text node. Text nodes have no closest(), and calling
    // it throws, so the choice never posts. Walk up to the element first.
    function clickedElement(event) {
        var node = event.target;
        if (node && node.nodeType !== 1) node = node.parentElement;
        return node && node.closest ? node : null;
    }

    document.addEventListener('click', function (event) {
        var target = clickedElement(event);
        if (!target) return;
        var clear = target.closest('.asset-clear');
        if (clear) {
            var field = fieldOf(clear);
            if (!field) return;
            field.querySelector('.asset-posted').value = '';
            var current = field.querySelector('.asset-current');
            if (current) current.remove();
            return;
        }
        var choice = target.closest('.asset-choice');
        if (!choice) return;
        var owner = fieldOf(choice);
        if (!owner) return;
        choose(owner, {
            assetId: choice.getAttribute('data-id'),
            code: choice.getAttribute('data-code'),
            label: choice.getAttribute('data-label'),
            tag: choice.getAttribute('data-tag')
        });
    });

    document.addEventListener('input', function (event) {
        var box = event.target.closest('.asset-search');
        if (!box) return;
        var field = fieldOf(box);
        if (!field) return;
        window.clearTimeout(box._timer);
        box._timer = window.setTimeout(function () { search(field, box.value); }, DEBOUNCE_MS);
    });

    document.addEventListener('keydown', function (event) {
        if (event.key !== 'Enter') return;
        var box = event.target.closest('.asset-search');
        if (!box) return;
        event.preventDefault();
        search(fieldOf(box), box.value);
    });

    function search(field, term) {
        var url = field.getAttribute('data-asset-url');
        var results = field.querySelector('.asset-results');
        if (!url) {
            feedback(field, 'ابتدا پیش‌نویس را ذخیره کنید تا جستجوی تجهیز فعال شود.');
            return;
        }
        var q = String(term || '').trim();
        // A newer keystroke, or clearing the box, makes any answer still on its way stale.
        var ticket = (field._searchTicket || 0) + 1;
        field._searchTicket = ticket;
        if (!q) {
            results.classList.add('d-none');
            feedback(field, '');
            return;
        }
        if (plantWide(field) && Array.from(q).length < PLANT_WIDE_MIN_LENGTH) {
            results.classList.add('d-none');
            feedback(field, 'برای جستجو در کل کارخانه دست‌کم دو نویسه بنویسید.');
            return;
        }
        fetch(url + (url.indexOf('?') >= 0 ? '&' : '?') + 'q=' + encodeURIComponent(q), {
            headers: { 'Accept': 'application/json' },
            credentials: 'same-origin'
        }).then(function (res) {
            if (!res.ok) throw new Error('search failed');
            return res.json();
        }).then(function (rows) {
            if (field._searchTicket !== ticket) return;
            results.replaceChildren();
            (rows || []).forEach(function (hit) {
                var button = document.createElement('button');
                button.type = 'button';
                button.className = 'list-group-item list-group-item-action asset-choice';
                button.setAttribute('data-id', hit.assetId == null ? '' : String(hit.assetId));
                button.setAttribute('data-code', hit.code || '');
                button.setAttribute('data-label', hit.label || '');
                button.setAttribute('data-tag', hit.tag || '');
                button.appendChild(document.createTextNode(hit.label || hit.code || ''));
                if (hit.code) {
                    var id = document.createElement('bdi');
                    id.dir = 'ltr';
                    id.className = 'text-muted ms-1';
                    id.textContent = hit.code;
                    button.appendChild(id);
                }
                results.appendChild(button);
            });
            results.classList.toggle('d-none', results.childElementCount === 0);
            feedback(field, results.childElementCount === 0 ? noHitMessage(field) : '');
        }).catch(function () {
            if (field._searchTicket !== ticket) return;
            feedback(field, 'جستجو الان در دسترس نیست. اتصال به سرور سایت را بررسی کنید.');
        });
    }
    globalThis.PanelAssetField = { plantWide: plantWide, noHitMessage: noHitMessage, search: search };
})();
