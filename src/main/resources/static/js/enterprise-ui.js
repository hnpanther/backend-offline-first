(function () {
    'use strict';

    /**
     * The collapsible half of a list filter bar.
     *
     * Open is the default on a wide screen and folded on a phone, where the open bar pushed the
     * list itself two screens down (`EnterprisePreferences.filtersFolded`, shared with the
     * pre-paint rule). The stored preference is per path — the log-sheet list and the asset
     * list are different questions and an operator folds them away independently.
     *
     * It never folds a bar whose server-rendered `data-filters-active` says a filter is on: the
     * pre-paint rule in ui-preferences.js is written the same way, so the two cannot disagree
     * about the one case that matters.
     */
    function initFilterToggle() {
        document.querySelectorAll('[data-filter-toggle]').forEach(function (button) {
            var bar = button.closest('.enterprise-filter-bar');
            var advanced = bar && bar.querySelector('[data-filter-advanced]');
            if (!bar || !advanced) return;

            var key = 'enterpriseFilters:' + window.location.pathname;
            var locked = bar.hasAttribute('data-filters-active');

            function apply(collapsed) {
                advanced.classList.toggle('is-collapsed', collapsed);
                button.setAttribute('aria-expanded', collapsed ? 'false' : 'true');
                button.classList.toggle('is-collapsed', collapsed);
            }

            var collapsed = false;
            if (!locked) {
                collapsed = window.EnterprisePreferences.filtersFolded();
            }
            apply(collapsed);
            // Set AFTER the first apply, so the pre-paint rule stays in force until the class
            // that replaces it is already on the element — otherwise a bar the operator folded
            // flashes open for one frame on every page load.
            advanced.setAttribute('data-filter-ready', '');

            button.addEventListener('click', function () {
                collapsed = !collapsed;
                apply(collapsed);
                // Remembered even while a filter holds the bar open, so clearing the filter
                // returns it to the state the operator actually chose.
                try { localStorage.setItem(key, collapsed ? 'collapsed' : 'open'); } catch (ignored) { /* Optional. */ }
            });
        });
    }

    var dirtyForms = new Set();

    function safeWrite(key, value) {
        try {
            localStorage.setItem(key, JSON.stringify(value));
        } catch (ignored) {
            // UI preferences are optional when browser storage is unavailable.
        }
    }

    function normalizedText(element) {
        return (element && element.textContent ? element.textContent : '').replace(/\s+/g, ' ').trim();
    }

    function createElement(tag, className, html) {
        var element = document.createElement(tag);
        if (className) element.className = className;
        if (html !== undefined) element.innerHTML = html;
        return element;
    }

    function tableStorageKey(table, index) {
        return 'enterpriseTable:' + window.location.pathname + ':' + (table.id || table.dataset.enterpriseTableKey || index);
    }

    function tableHeaders(table) {
        if (!table.tHead || !table.tHead.rows.length) return [];
        return Array.prototype.slice.call(table.tHead.rows[table.tHead.rows.length - 1].cells);
    }

    function setColumnVisible(table, columnIndex, visible) {
        Array.prototype.forEach.call(table.rows, function (row) {
            if (row.cells.length > columnIndex && !row.cells[0].hasAttribute('colspan')) {
                row.cells[columnIndex].classList.toggle('enterprise-column-hidden', !visible);
            }
        });
    }

    function createTableTools(table, headers, index, viewport) {
        if (headers.length < 5) return;

        var key = tableStorageKey(table, index);
        var preferences = window.EnterprisePreferences ? window.EnterprisePreferences.read(key) : {density: 'normal', hidden: []};
        var tools = createElement('div', 'enterprise-table-tools');
        var rowCount = 0;
        Array.prototype.forEach.call(table.tBodies, function (body) {
            Array.prototype.forEach.call(body.rows, function (row) {
                if (!row.classList.contains('enterprise-empty-row')) rowCount += 1;
            });
        });

        var summary = createElement('span', 'enterprise-table-summary', '<i class="bi bi-view-list"></i><span>' + rowCount + ' ردیف در این صفحه</span>');
        var actions = createElement('div', 'enterprise-table-actions');

        var densityLabel = createElement('label', 'enterprise-density-control');
        densityLabel.innerHTML = '<i class="bi bi-distribute-vertical"></i><span>تراکم</span>';
        var density = createElement('select', 'form-select form-select-sm');
        density.setAttribute('aria-label', 'تراکم نمایش جدول');
        [['compact', 'فشرده'], ['normal', 'عادی'], ['comfortable', 'راحت']].forEach(function (optionData) {
            var option = document.createElement('option');
            option.value = optionData[0];
            option.textContent = optionData[1];
            density.appendChild(option);
        });
        density.value = preferences.density || 'normal';
        table.dataset.density = density.value;
        density.addEventListener('change', function () {
            table.dataset.density = density.value;
            preferences.density = density.value;
            safeWrite(key, preferences);
        });
        densityLabel.appendChild(density);

        var columns = createElement('details', 'enterprise-column-picker');
        columns.appendChild(createElement('summary', 'btn btn-sm btn-outline-secondary', '<i class="bi bi-layout-three-columns me-1"></i>ستون‌ها'));
        var panel = createElement('div', 'enterprise-column-panel');
        panel.appendChild(createElement('div', 'enterprise-column-title', 'ستون‌های قابل نمایش'));

        headers.forEach(function (header, columnIndex) {
            var title = normalizedText(header);
            if (!title) return;
            var item = createElement('label', 'enterprise-column-option');
            var checkbox = document.createElement('input');
            checkbox.type = 'checkbox';
            checkbox.className = 'form-check-input';
            checkbox.checked = preferences.hidden.indexOf(columnIndex) === -1;
            checkbox.dataset.columnIndex = String(columnIndex);
            item.appendChild(checkbox);
            item.appendChild(document.createTextNode(title));
            panel.appendChild(item);
            setColumnVisible(table, columnIndex, checkbox.checked);

            checkbox.addEventListener('change', function () {
                var checked = panel.querySelectorAll('input:checked');
                if (checked.length === 0) {
                    checkbox.checked = true;
                    return;
                }
                setColumnVisible(table, columnIndex, checkbox.checked);
                preferences.hidden = Array.prototype.map.call(panel.querySelectorAll('input:not(:checked)'), function (input) {
                    return Number(input.dataset.columnIndex);
                });
                safeWrite(key, preferences);
            });
        });
        columns.appendChild(panel);
        columns.addEventListener('toggle', function () {
            var card = columns.closest('.card');
            if (card) card.classList.toggle('enterprise-column-picker-open', columns.open);
        });

        actions.appendChild(densityLabel);
        actions.appendChild(columns);

        // Prefer the bar the template already reserved. Inserting one here happens after the
        // first paint, so it pushes everything below it down by its own height — measured at
        // 51px, which was most of the page's late settle. A reserved slot is already in the
        // layout, so filling it moves nothing.
        //
        // The fallback is not dead code: a slot is only rendered where the column count is
        // knowable from the template, and a table whose columns depend on th:if or
        // sec:authorize could otherwise be left with an empty bar and no toolbar to put in it.
        var slot = viewport.previousElementSibling;
        if (slot && slot.matches('.enterprise-table-tools[data-enterprise-tools-slot]')) {
            slot.appendChild(summary);
            slot.appendChild(actions);
        } else {
            tools.appendChild(summary);
            tools.appendChild(actions);
            viewport.parentNode.insertBefore(tools, viewport);
        }
    }

    function enhanceTables() {
        var tables = document.querySelectorAll('#pageContent table.table');
        var page = document.getElementById('pageContent');
        if (tables.length && page) page.classList.add('enterprise-list-page');
        Array.prototype.forEach.call(tables, function (table, index) {
            if (table.dataset.enterpriseEnhanced === 'true') return;
            if (table.dataset.enterpriseLive === 'true') return;
            // The per-asset parameter table nested inside a log-sheet cell is not a data grid —
            // it is a two-column label/value list meant to wrap long values, not truncate them.
            // `enhanceTables` walks every `table.table` in the page, nested ones included, so
            // without this guard it also classifies that inner table as `.enterprise-data-table`,
            // which carries `min-width: max-content` (AGENTS.md #59: that alone once pushed a
            // photo tile outside the cell). Opt out by structure, not a per-table flag, so the
            // next nested table is safe the day it is written.
            if (table.closest('.form-data-table')) return;
            // Same reasoning for the option-severity control: three radios per option is a
            // form, not a data grid, and `min-width: max-content` on it would push the
            // radios out of the cell that holds them.
            if (table.closest('.option-severity-block, .option-severity-cell')) return;
            table.classList.add('enterprise-data-table');

            var dataCard = table.closest('.card');
            if (dataCard) dataCard.classList.add('enterprise-data-card');

            var viewport = table.closest('.table-responsive, .table-responsive-modern, .enterprise-table-viewport');
            if (!viewport) {
                viewport = createElement('div', 'enterprise-table-viewport');
                table.parentNode.insertBefore(viewport, table);
                viewport.appendChild(table);
            }
            viewport.classList.add('enterprise-table-viewport');

            var headers = tableHeaders(table);

            var bodyRows = table.tBodies.length ? table.tBodies[0].rows.length : 0;
            if (bodyRows > 12) viewport.classList.add('enterprise-table-viewport--limited');
            var markScrollable = function () {
                viewport.classList.toggle('is-scrollable', table.scrollWidth > viewport.clientWidth);
            };
            // A closed section has no width to measure until it is opened.
            var closed = table.closest('details:not([open])');
            if (closed) closed.addEventListener('toggle', markScrollable, {once: true});
            else markScrollable();

            createTableTools(table, headers, index, viewport);
            table.dataset.enterpriseEnhanced = 'true';

            viewport.addEventListener('mouseover', function (event) {
                var cell = event.target.closest('td, th');
                if (!cell || cell.hasAttribute('title')) return;
                if (cell.scrollWidth > cell.clientWidth) cell.setAttribute('title', normalizedText(cell));
            });
        });
    }

    /** For a script that puts a table on the page after it has loaded (related-alarms.js). */
    window.enhanceEnterpriseTables = enhanceTables;

    function isActionContainer(element) {
        if (!element || element.nodeType !== 1) return false;
        if (element.matches('.enterprise-page-actions, .btn, .btn-group, form, nav, p, .text-muted, small')) return false;
        return !!element.querySelector('.btn, button, a.btn, form');
    }

    function createBreadcrumb() {
        var page = document.getElementById('pageContent');
        if (!page || window.location.pathname === '/' || page.querySelector('.breadcrumb, .enterprise-breadcrumb')) return;
        var heading = page.querySelector('h1, h2, h3, h4');
        var title = normalizedText(heading) || document.title;
        if (!title) return;

        var breadcrumb = createElement('nav', 'enterprise-breadcrumb');
        breadcrumb.setAttribute('aria-label', 'مسیر صفحه');
        var list = createElement('ol');
        var root = createElement('li');
        var dashboardLink = document.querySelector('.app-sidebar a[href="/"]');
        if (dashboardLink) {
            var link = createElement('a', '', '<i class="bi bi-house-door"></i><span>خانه</span>');
            link.href = '/';
            root.appendChild(link);
        } else {
            root.textContent = 'خانه';
        }
        var current = createElement('li', 'active');
        current.setAttribute('aria-current', 'page');
        current.textContent = title;
        list.appendChild(root);
        list.appendChild(current);
        breadcrumb.appendChild(list);
        page.insertBefore(breadcrumb, page.firstChild);
    }

    function enhancePageHeader() {
        var page = document.getElementById('pageContent');
        if (!page) return;
        var heading = page.querySelector('h1, h2, h3, h4');
        if (!heading) return;
        heading.classList.add('page-title');
        var container = heading.parentElement;
        if (container && container.parentElement === page && container !== page) {
            container.classList.add('page-header', 'enterprise-page-header');
            Array.prototype.forEach.call(container.children, function (child) {
                if (child !== heading && isActionContainer(child)) {
                    child.classList.add('enterprise-page-actions');
                }
            });
        }
    }

    function enhanceFilterBars() {
        var forms = document.querySelectorAll('#pageContent form[method="get"], #pageContent form:not([method])');
        Array.prototype.forEach.call(forms, function (form) {
            if (!form.querySelector('input, select')) return;
            form.classList.add('enterprise-filter-bar');
            var clearLink = Array.prototype.find.call(form.querySelectorAll('a'), function (link) {
                return /پاک/.test(normalizedText(link));
            });
            if (clearLink && !clearLink.querySelector('i')) {
                clearLink.insertAdjacentHTML('afterbegin', '<i class="bi bi-x-lg me-1"></i>');
            }
        });
    }

    /*
     * Ties a visible <label> to the control it stands above when the template did not: clicking the
     * text then reaches the field, and a screen reader says its name. Only an unmistakable pair is
     * tied: a label with neither `for` nor a control of its own, followed by one single control.
     * A checkbox or radio is left alone, because a click on a heading must never change an answer.
     */
    var CONTROL = 'input:not([type=hidden]):not([type=checkbox]):not([type=radio]), select, textarea';
    var labelCount = 0;

    function connectLabels() {
        document.querySelectorAll('label:not([for])').forEach(function (label) {
            if (label.querySelector('input, select, textarea')) return;
            for (var next = label.nextElementSibling; next && !next.matches('label'); next = next.nextElementSibling) {
                var found = next.matches(CONTROL) ? [next] : next.querySelectorAll(CONTROL);
                if (!found.length) continue;
                var named = found[0].hasAttribute('aria-label') || (found[0].labels && found[0].labels.length);
                if (found.length === 1 && !named) {
                    if (!found[0].id) found[0].id = 'labelled-' + (++labelCount);
                    label.htmlFor = found[0].id;
                }
                return;
            }
        });
    }

    function enhanceIconButtons() {
        var labels = {
            'bi-pencil': 'ویرایش',
            'bi-trash': 'حذف',
            'bi-eye': 'مشاهده جزئیات',
            'bi-graph-up-arrow': 'مشاهده گزارش',
            'bi-download': 'دریافت فایل',
            'bi-x-lg': 'بستن',
            'bi-three-dots': 'گزینه‌های بیشتر'
        };

        document.querySelectorAll('#pageContent .btn').forEach(function (button) {
            if (normalizedText(button) || button.hasAttribute('aria-label')) return;
            var icon = button.querySelector('i[class*="bi-"]');
            if (!icon) return;
            var label = null;
            Object.keys(labels).some(function (iconClass) {
                if (!icon.classList.contains(iconClass)) return false;
                label = labels[iconClass];
                return true;
            });
            if (!label) return;
            if (!button.hasAttribute('title')) button.setAttribute('title', label);
            button.setAttribute('aria-label', label);
        });
    }

    /*
     * Flash messages — behaviour only.
     *
     * The cards are rendered by `fragments/layout.html` in their final form, already inside
     * `.enterprise-toast-stack`. Nothing here creates or moves an element, and that is the
     * point: the previous version built the toast in JS from a plain `.alert` inside <main>,
     * so the browser painted the old inline alert first and the toast replaced it a moment
     * later — the same message shown twice, in two places, in two styles. No script can avoid
     * that, because a script runs after the first paint by definition. The markup had to change.
     *
     * AUTO-DISMISS IS FOR SUCCESS ONLY, marked by `data-toast-autodismiss` on the server.
     * "Saved" confirms something the user just did and already expected; making them click it
     * away is busywork. An error or a warning is news — often the only place a refused save
     * explains itself — and a message that removes itself before it has been read has failed at
     * the one job it had. The import-error list is a report, so it is not marked either.
     */
    var TOAST_LIFE_MS = 4200;

    function dismissToast(toast) {
        if (toast.dataset.leaving === 'true') return;
        toast.dataset.leaving = 'true';
        toast.classList.add('enterprise-toast--leaving');
        // Remove on the animation's own event rather than a matching setTimeout, so the two
        // cannot drift apart — with a fallback, because `animationend` never fires when the
        // animation is disabled by prefers-reduced-motion.
        var done = false;
        var remove = function () {
            if (done) return;
            done = true;
            if (toast.parentNode) toast.parentNode.removeChild(toast);
        };
        toast.addEventListener('animationend', remove, {once: true});
        window.setTimeout(remove, 400);
    }

    function enhanceAlerts() {
        var stack = document.querySelector('.enterprise-toast-stack');
        if (!stack) return;

        Array.prototype.forEach.call(stack.querySelectorAll('.enterprise-toast'), function (toast) {
            var close = toast.querySelector('.btn-close');
            if (close) {
                // Take the click from Bootstrap so the leaving animation runs. Without JS the
                // element keeps `data-bs-dismiss`, so the button still works — just abruptly.
                close.removeAttribute('data-bs-dismiss');
                close.addEventListener('click', function () { dismissToast(toast); });
            }

            if (toast.dataset.toastAutodismiss !== 'true') return;

            toast.style.setProperty('--enterprise-toast-life', TOAST_LIFE_MS + 'ms');
            var deadline = window.setTimeout(function () { dismissToast(toast); }, TOAST_LIFE_MS);
            var pause = function () {
                window.clearTimeout(deadline);
                toast.dataset.paused = 'true';
            };
            // Reading a message should not be a race. Pointer or keyboard focus stops the clock;
            // leaving restarts it with a full life rather than the remainder, because the reason
            // it was paused is that it had not been read yet.
            var resume = function () {
                toast.dataset.paused = 'false';
                deadline = window.setTimeout(function () { dismissToast(toast); }, TOAST_LIFE_MS);
            };
            toast.addEventListener('mouseenter', pause);
            toast.addEventListener('mouseleave', resume);
            toast.addEventListener('focusin', pause);
            toast.addEventListener('focusout', resume);
        });

        document.addEventListener('keydown', function (event) {
            if (event.key !== 'Escape') return;
            var open = stack.querySelectorAll('.enterprise-toast:not([data-leaving="true"])');
            if (open.length) dismissToast(open[open.length - 1]);
        });
    }

    function enhanceForms() {
        var requiredFields = document.querySelectorAll('#pageContent input[required], #pageContent select[required], #pageContent textarea[required]');
        Array.prototype.forEach.call(requiredFields, function (field) {
            var group = field.closest('[class*="col-"], .mb-3, .mb-4, .form-group');
            // Its own label first. The group's first label may belong to another field: a form with an
            // optional note above a required one used to put the star on «یادداشت (اختیاری)».
            var own = field.labels && field.labels[0];
            var label = own || (group ? group.querySelector('.form-label:not([for])') : null);
            if (label && label.textContent.indexOf('الزامی') === -1 && label.textContent.indexOf('*') === -1 && !label.querySelector('.text-danger')) {
                label.classList.add('enterprise-required-label');
            }
        });

        var forms = document.querySelectorAll('#pageContent form');
        Array.prototype.forEach.call(forms, function (form) {
            if ((form.method || '').toLowerCase() === 'get' || form.closest('.modal') || form.classList.contains('bulk-delete-form')) return;
            var fields = form.querySelectorAll('input:not([type="hidden"]), select, textarea');
            if (fields.length < 4) return;

            form.classList.add('enterprise-long-form');
            var changedFields = new Set();
            function fieldValue(field) {
                if (field.type === 'checkbox' || field.type === 'radio') return field.checked;
                if (field.multiple) return JSON.stringify(Array.from(field.selectedOptions, function (option) { return option.value; }));
                return field.value;
            }
            Array.prototype.forEach.call(fields, function (field) {
                // A local search inside an editor changes visibility, not the submitted data.
                if (field.hasAttribute('data-ignore-dirty')) return;
                var initialValue = fieldValue(field);
                function updateDirtyState() {
                    // The date picker emits synthetic change events while initialising, even
                    // for an empty value. An event alone is not an edit. Do not use isTrusted:
                    // selecting a real date also reaches us through a synthetic event.
                    if (fieldValue(field) === initialValue) changedFields.delete(field);
                    else changedFields.add(field);
                    if (changedFields.size) dirtyForms.add(form);
                    else dirtyForms.delete(form);
                }
                field.addEventListener('input', updateDirtyState);
                field.addEventListener('change', updateDirtyState);
                form.addEventListener('reset', function () { queueMicrotask(updateDirtyState); });
            });
            form.addEventListener('submit', function (event) {
                if (event.defaultPrevented) return;
                dirtyForms.delete(form);
                form.classList.add('is-submitting');
            });

            var submit = form.querySelector('button[type="submit"], input[type="submit"]');
            if (submit && submit.parentElement && submit.parentElement !== form) {
                submit.parentElement.classList.add('enterprise-form-actions');
            }
        });

        window.addEventListener('beforeunload', function (event) {
            if (!dirtyForms.size) return;
            event.preventDefault();
            event.returnValue = '';
        });
    }

    document.addEventListener('click', function (event) {
        document.querySelectorAll('.enterprise-column-picker[open]').forEach(function (picker) {
            if (!picker.contains(event.target)) picker.removeAttribute('open');
        });
    });

    document.addEventListener('DOMContentLoaded', function () {
        createBreadcrumb();
        enhancePageHeader();
        enhanceFilterBars();
        initFilterToggle();
        enhanceTables();
        connectLabels();
        enhanceForms();
        enhanceIconButtons();
        enhanceAlerts();
    });
})();
