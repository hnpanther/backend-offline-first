/*
 * Asset suggestions while typing, for «پارامترهای دارایی» and «تاریخچه دارایی» (2026-12-13).
 *
 * Markup: <input type="search" name="q" class="asset-typeahead"
 *                data-suggest-url="/reports/options/assets" data-min-length="3"
 *                data-asset-select="#assetPicker" data-clear-on-change="#fieldKeyPicker">
 *
 * After `data-min-length` characters the input asks the server for the assets of the caller's
 * reporting scope that match — the exact code first, then codes starting with it, then the rest
 * (ReportWebController.assetSuggestions) — and lists them under the field. Choosing one sets the
 * form's assetId and submits the form, so the page opens on that asset with no «اعمال» click.
 * Enter with nothing highlighted still submits what was typed; typing also clears an asset chosen
 * earlier in the list, because the server prefers assetId over q and would otherwise reopen it.
 *
 * The server decides what may be listed; this script only decides when to ask. Persian and
 * Arabic-Indic digits are sent as ASCII, because asset codes are stored in ASCII and a tablet
 * keyboard set to Persian types «۱۰۱» for 101. No dependency — the plant has no route to a CDN.
 */
(function (root) {
    'use strict';

    var DIGITS = {
        '۰': '0', '۱': '1', '۲': '2', '۳': '3', '۴': '4', '۵': '5', '۶': '6', '۷': '7', '۸': '8', '۹': '9',
        '٠': '0', '١': '1', '٢': '2', '٣': '3', '٤': '4', '٥': '5', '٦': '6', '٧': '7', '٨': '8', '٩': '9'
    };

    /** The term to send, or null when fewer than minLength characters were typed. */
    function suggestQuery(raw, minLength) {
        var term = String(raw == null ? '' : raw).replace(/[۰-۹٠-٩]/g, function (d) {
            return DIGITS[d];
        }).trim();
        var min = Number(minLength) > 0 ? Number(minLength) : 3;
        return Array.from(term).length >= min ? term : null;
    }

    /** The asset code of a suggestion label «code — name»: what the search box keeps after a choice. */
    function codeOfLabel(label) {
        var text = String(label == null ? '' : label);
        var cut = text.indexOf(' — ');
        return (cut >= 0 ? text.slice(0, cut) : text).trim();
    }

    /** The next highlighted row for an arrow key, wrapping; -1 means none. */
    function moveIndex(current, count, step) {
        if (count <= 0) return -1;
        if (current < 0) return step > 0 ? 0 : count - 1;
        return (current + step + count) % count;
    }

    root.AssetTypeahead = { suggestQuery: suggestQuery, codeOfLabel: codeOfLabel, moveIndex: moveIndex };

    if (typeof document === 'undefined' || !document.querySelectorAll) return;

    function init(input) {
        if (input.dataset.typeaheadReady === '1') return;
        input.dataset.typeaheadReady = '1';
        var url = input.dataset.suggestUrl;
        var form = input.closest('form');
        if (!url || !form) return;
        var minLength = Number(input.dataset.minLength) || 3;
        var select = input.dataset.assetSelect ? form.querySelector(input.dataset.assetSelect) : null;

        input.setAttribute('autocomplete', 'off');
        input.setAttribute('role', 'combobox');
        input.setAttribute('aria-autocomplete', 'list');
        input.setAttribute('aria-expanded', 'false');

        var wrap = document.createElement('div');
        wrap.className = 'asset-typeahead-wrap';
        input.parentNode.insertBefore(wrap, input);
        wrap.appendChild(input);

        var menu = document.createElement('div');
        menu.className = 'list-group asset-typeahead-menu d-none';
        menu.id = (input.id || 'assetTypeahead') + 'Menu';
        menu.setAttribute('role', 'listbox');
        input.setAttribute('aria-controls', menu.id);
        wrap.appendChild(menu);

        var rows = [];
        var active = -1;
        var sequence = 0;
        var timer = null;
        var inFlight = null;

        function close() {
            menu.classList.add('d-none');
            menu.textContent = '';
            rows = [];
            active = -1;
            input.setAttribute('aria-expanded', 'false');
        }

        function note(text) {
            menu.textContent = '';
            rows = [];
            active = -1;
            var line = document.createElement('div');
            line.className = 'list-group-item small text-muted';
            line.textContent = text;
            menu.appendChild(line);
            menu.classList.remove('d-none');
            input.setAttribute('aria-expanded', 'true');
        }

        function highlight(index) {
            rows.forEach(function (row, i) {
                row.classList.toggle('active', i === index);
                row.setAttribute('aria-selected', i === index ? 'true' : 'false');
            });
            active = index;
            if (index >= 0 && rows[index].scrollIntoView) rows[index].scrollIntoView({ block: 'nearest' });
        }

        /**
         * Typing replaces an earlier choice: the form's assetId wins over q on the server, so a
         * leftover id would reopen the previous asset while the box shows the new code.
         */
        function forgetEarlierChoice() {
            if (!select || !select.value) return;
            if (select.selectedOptions && select.selectedOptions[0]
                && codeOfLabel(select.selectedOptions[0].textContent) === input.value.trim()) return;
            select.value = '';
            if (input.dataset.clearOnChange) {
                var stale = form.querySelector(input.dataset.clearOnChange);
                if (stale) stale.value = '';
            }
        }

        function choose(item) {
            if (select) {
                var option = Array.prototype.find.call(select.options, function (o) { return o.value === item.value; });
                if (!option) {
                    option = document.createElement('option');
                    option.value = item.value;
                    option.textContent = item.label;
                    select.appendChild(option);
                }
                select.value = item.value;
            }
            // A parameter chosen for the previous asset means nothing on this one.
            if (input.dataset.clearOnChange) {
                var stale = form.querySelector(input.dataset.clearOnChange);
                if (stale) stale.value = '';
            }
            input.value = codeOfLabel(item.label);
            close();
            if (form.requestSubmit) form.requestSubmit(); else form.submit();
        }

        function render(items) {
            if (!items.length) {
                note('دارایی‌ای با این مشخصات در محدوده شما یافت نشد.');
                return;
            }
            menu.textContent = '';
            rows = items.map(function (item, i) {
                var row = document.createElement('button');
                row.type = 'button';
                row.className = 'list-group-item list-group-item-action small text-start';
                row.setAttribute('role', 'option');
                row.textContent = item.label;
                // mousedown, not click: a click arrives after the input's blur has closed the menu.
                row.addEventListener('mousedown', function (event) {
                    event.preventDefault();
                    choose(item);
                });
                row.addEventListener('mousemove', function () { if (active !== i) highlight(i); });
                menu.appendChild(row);
                return row;
            });
            rows.items = items;
            active = -1;
            menu.classList.remove('d-none');
            input.setAttribute('aria-expanded', 'true');
        }

        function ask(term) {
            var mine = ++sequence;
            if (inFlight && inFlight.abort) inFlight.abort();
            inFlight = typeof AbortController === 'function' ? new AbortController() : null;
            var separator = url.indexOf('?') >= 0 ? '&' : '?';
            fetch(url + separator + 'q=' + encodeURIComponent(term), {
                headers: { 'Accept': 'application/json' },
                credentials: 'same-origin',
                signal: inFlight ? inFlight.signal : undefined
            }).then(function (response) {
                if (!response.ok) throw new Error('HTTP ' + response.status);
                return response.json();
            }).then(function (items) {
                if (mine === sequence) render(Array.isArray(items) ? items : []);
            }).catch(function (error) {
                if (error && error.name === 'AbortError') return;
                if (mine === sequence) note('جستجو انجام نشد — اتصال به سرور را بررسی کنید.');
            });
        }

        input.addEventListener('input', function () {
            clearTimeout(timer);
            forgetEarlierChoice();
            var term = suggestQuery(input.value, minLength);
            if (term === null) {
                sequence++;
                if (input.value.trim() === '') close();
                else note('برای پیشنهاد، دست‌کم ' + minLength + ' حرف از کد یا نام بنویسید.');
                return;
            }
            timer = setTimeout(function () { ask(term); }, 250);
        });

        input.addEventListener('keydown', function (event) {
            var open = !menu.classList.contains('d-none') && rows.length > 0;
            if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
                if (!open) return;
                event.preventDefault();
                highlight(moveIndex(active, rows.length, event.key === 'ArrowDown' ? 1 : -1));
            } else if (event.key === 'Enter') {
                if (open && active >= 0) {
                    event.preventDefault();
                    choose(rows.items[active]);
                }
            } else if (event.key === 'Escape') {
                close();
            }
        });

        input.addEventListener('blur', function () { setTimeout(close, 150); });
    }

    function start() {
        Array.prototype.forEach.call(document.querySelectorAll('input.asset-typeahead'), init);
    }

    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start);
    else start();
})(typeof window !== 'undefined' ? window : this);
