/*
 * Repeating rows on an ad-hoc form. The posted value is one JSON array on fd_{group}.
 * Lookup and asset cells reuse the same search endpoints as header fields; an
 * online-only column is only a capture flag, and the server still stamps the answer.
 */
(function () {
    var catalogues = new WeakMap();

    function read(node) {
        if (!node) {
            return [];
        }
        try {
            var parsed = JSON.parse(node.textContent || '[]');
            return Array.isArray(parsed) ? parsed : [];
        } catch (e) {
            return [];
        }
    }

    /**
     * The parameter's own band, in the same words the log-sheet fill page prints.
     * A state gate still shows the standard range and withholds the live colour,
     * because this row does not hold the sibling answer the gate reads.
     */
    function bound(raw) {
        if (raw === undefined || raw === null || raw === '') return null;
        var number = Number(raw);
        return Number.isFinite(number) ? number : null;
    }

    function formatBound(value) {
        if (value === null) return '';
        return value === Math.trunc(value) ? String(Math.trunc(value)) : String(value);
    }

    function formatRange(min, max) {
        if (min === null && max === null) return null;
        if (min !== null && max !== null) return formatBound(min) + '–' + formatBound(max);
        if (min !== null) return '≥ ' + formatBound(min);
        return '≤ ' + formatBound(max);
    }

    function nestedRange(validation, key) {
        var raw = validation && validation[key];
        if (!raw || typeof raw !== 'object') return { min: null, max: null };
        return { min: bound(raw.min), max: bound(raw.max) };
    }

    function lineParameterBand(parameter) {
        var validation = parameter && parameter.validation ? parameter.validation : {};
        var warning = nestedRange(validation, 'warning');
        if (warning.min === null && warning.max === null) {
            warning = { min: bound(validation.min), max: bound(validation.max) };
        }
        var danger = nestedRange(validation, 'danger');
        var gated = Array.isArray(validation.conditions) && validation.conditions.length > 0;
        return {
            gated: gated,
            warningText: formatRange(warning.min, warning.max),
            dangerText: formatRange(danger.min, danger.max),
            warningMin: gated ? null : warning.min,
            warningMax: gated ? null : warning.max,
            dangerMin: gated ? null : danger.min,
            dangerMax: gated ? null : danger.max
        };
    }

    function lineParameterSeverity(band, raw) {
        if (!band || band.gated) return null;
        var value = bound(raw);
        if (raw === '' || raw == null || value === null) return null;
        if (band.dangerMin !== null && value < band.dangerMin) return 'danger';
        if (band.dangerMax !== null && value > band.dangerMax) return 'danger';
        if (band.warningMin !== null && value < band.warningMin) return 'warning';
        if (band.warningMax !== null && value > band.warningMax) return 'warning';
        return 'ok';
    }

    function stringList(raw) {
        if (!Array.isArray(raw)) return [];
        return raw.map(function (item) {
            return item == null ? '' : String(item).trim();
        }).filter(Boolean);
    }

    /** Options of a select parameter, whether the class stored strings or {value, label}. */
    function lineChoiceOptions(parameter) {
        var validation = parameter && parameter.validation ? parameter.validation : {};
        var raw = validation.options;
        if (!Array.isArray(raw)) return [];
        return raw.map(function (item) {
            if (item && typeof item === 'object') {
                var value = item.value == null ? '' : String(item.value).trim();
                var label = item.label == null || String(item.label).trim() === '' ? value : String(item.label);
                return value === '' ? null : { value: value, label: label };
            }
            var text = item == null ? '' : String(item).trim();
            return text === '' ? null : { value: text, label: text };
        }).filter(Boolean);
    }

    /**
     * Severity of a chosen option. Blank is null, not ok: an untouched select is not "in range".
     * Comparison is trimmed and case-sensitive, matching FieldValidationSupport.
     */
    function lineOptionSeverity(parameter, raw) {
        if (!parameter || (parameter.dataType !== 'select' && parameter.dataType !== 'multiselect')) return null;
        var validation = parameter.validation || {};
        var dangers = stringList(validation.dangerOptions);
        var warnings = stringList(validation.warningOptions);
        var chosen = Array.isArray(raw) ? raw : [raw];
        var warned = false;
        var any = false;
        for (var i = 0; i < chosen.length; i++) {
            if (chosen[i] == null || String(chosen[i]).trim() === '') continue;
            any = true;
            var token = String(chosen[i]).trim();
            if (dangers.indexOf(token) >= 0) return 'danger';
            if (warnings.indexOf(token) >= 0) warned = true;
        }
        if (!any) return null;
        if (!dangers.length && !warnings.length) return 'ok';
        return warned ? 'warning' : 'ok';
    }

    function lineOptionSummary(parameter) {
        if (!parameter || !parameter.validation) return '';
        var warnings = stringList(parameter.validation.warningOptions);
        var dangers = stringList(parameter.validation.dangerOptions);
        var parts = [];
        if (warnings.length) parts.push('هشدار: ' + warnings.join('، '));
        if (dangers.length) parts.push('خطر: ' + dangers.join('، '));
        return parts.join(' · ');
    }

    globalThis.lineParameterBand = lineParameterBand;
    globalThis.lineParameterSeverity = lineParameterSeverity;
    globalThis.lineChoiceOptions = lineChoiceOptions;
    globalThis.lineOptionSeverity = lineOptionSeverity;

    function lineParameterTaken(group, except, key) {
        var wanted = String(key || '').toLowerCase();
        if (!wanted || !group) return false;
        var taken = false;
        group.querySelectorAll('.line-parameter').forEach(function (select) {
            if (select === except || !select.value) return;
            if (String(select.value).toLowerCase() === wanted) taken = true;
        });
        return taken;
    }
    globalThis.lineParameterTaken = lineParameterTaken;

    function rowId() {
        if (window.crypto && crypto.randomUUID) {
            return crypto.randomUUID();
        }
        return 'row-' + Date.now() + '-' + Math.floor(Math.random() * 1000);
    }

    function assetToken(value) {
        if (!value) {
            return '';
        }
        if (typeof value === 'string') {
            return value.indexOf('id:') === 0 ? value.slice(3) : '';
        }
        if (value.assetId != null) {
            return String(value.assetId);
        }
        return '';
    }

    function sync(group) {
        var rows = [];
        group.querySelectorAll('.line-row').forEach(function (row) {
            var data = { rowId: row.dataset.rowId };
            var parameter = row.querySelector('.line-parameter');
            if (parameter && parameter.value) {
                data.parameterKey = parameter.value;
                var chosen = parameter.selectedOptions[0];
                if (chosen && chosen.dataset.label) {
                    data.parameterLabel = chosen.dataset.label;
                }
            }
            row.querySelectorAll('[data-column]').forEach(function (input) {
                if (input.classList.contains('d-none')) {
                    return;
                }
                var key = input.getAttribute('data-column');
                if (input.tagName === 'SELECT' && input.multiple) {
                    var chosen = [];
                    Array.prototype.forEach.call(input.selectedOptions, function (option) {
                        if (option.value) chosen.push(option.value);
                    });
                    if (chosen.length) data[key] = chosen;
                    return;
                }
                if (input.classList.contains('line-parameter-choice') && input.dataset.bool === 'true') {
                    if (input.value === 'true' || input.value === 'false') data[key] = input.value === 'true';
                    return;
                }
                if (input.type === 'checkbox') {
                    if (input.checked) {
                        data[key] = true;
                    }
                    return;
                }
                if (input.getAttribute('data-shape') === 'json') {
                    if (input.value) {
                        data[key] = JSON.parse(input.value);
                    }
                    return;
                }
                if (input.value !== '') {
                    data[key] = input.type === 'number' ? Number(input.value) : input.value;
                }
            });
            rows.push(data);
        });
        var posted = group.querySelector('.line-posted');
        if (posted) {
            posted.value = JSON.stringify(rows);
        }
        var max = Number(group.dataset.max || '20');
        var add = group.querySelector('.line-add');
        var ready = applyAssetGate(group);
        if (add) {
            add.disabled = rows.length >= max || !ready;
        }
    }

    function headerAssetId(group) {
        if (group.dataset.kind !== 'ASSET_PARAMETERS') return '';
        var header = document.querySelector('[name="fd_' + group.dataset.assetField + '"]');
        if (!header) return '';
        var assetId = assetToken(header.value);
        if (!assetId && header.value && header.value.charAt(0) === '{') {
            try {
                assetId = assetToken(JSON.parse(header.value));
            } catch (e) {
                assetId = '';
            }
        }
        return assetId;
    }

    /** An asset-parameter group stays closed until its header asset is chosen. */
    function applyAssetGate(group) {
        var ready = group.dataset.kind !== 'ASSET_PARAMETERS' || headerAssetId(group) !== '';
        group.querySelectorAll('.line-row input, .line-row select, .line-row textarea').forEach(function (node) {
            node.disabled = !ready;
        });
        var note = group.querySelector('.line-asset-gate');
        if (!note && group.dataset.kind === 'ASSET_PARAMETERS') {
            note = document.createElement('div');
            note.className = 'line-asset-gate small text-secondary mb-2';
            note.textContent = 'تا انتخاب تجهیز سربرگ، پارامترها قابل ثبت نیستند.';
            var host = group.querySelector('.line-row-host');
            if (host) host.parentNode.insertBefore(note, host);
        }
        if (note) note.classList.toggle('d-none', ready);
        return ready;
    }

    function label(text) {
        var node = document.createElement('label');
        node.className = 'form-label small mb-0';
        node.textContent = text;
        return node;
    }

    function cell(column, value, rowIdentity) {
        var box = renderCell(column, value);
        if (column.helpText) {
            var hint = document.createElement('p');
            hint.className = 'form-text mb-1';
            hint.style.whiteSpace = 'pre-line';
            hint.id = lineHelpId(rowIdentity, column.key);
            hint.textContent = column.helpText;
            var caption = box.querySelector('label');
            if (caption && caption.nextSibling) {
                box.insertBefore(hint, caption.nextSibling);
            } else {
                box.appendChild(hint);
            }
            var control = box.querySelector('textarea, select, input:not([type="hidden"])');
            if (control) {
                control.setAttribute('aria-describedby', hint.id);
            }
        }
        return box;
    }

    function renderCell(column, value) {
        var box = document.createElement('div');
        box.className = 'col-md-4';
        box.appendChild(label(column.label || column.key));
        var type = column.dataType;
        var validation = column.validation || {};
        if (type === 'textarea') {
            var area = document.createElement('textarea');
            area.className = 'form-control form-control-sm';
            area.rows = 2;
            // FormDataValidationSupport.MAX_FREE_TEXT_LENGTH (roadmap §62): typing stops where the server would refuse.
            area.maxLength = 8000;
            area.setAttribute('data-column', column.key);
            area.value = value == null ? '' : String(value);
            box.appendChild(area);
            return box;
        }
        if (type === 'checkbox') {
            var check = document.createElement('input');
            check.type = 'checkbox';
            check.className = 'form-check-input';
            check.setAttribute('data-column', column.key);
            check.checked = value === true || value === 'true';
            box.appendChild(check);
            return box;
        }
        if (type === 'select') {
            var select = document.createElement('select');
            select.className = 'form-select form-select-sm';
            select.setAttribute('data-column', column.key);
            var empty = document.createElement('option');
            empty.value = '';
            empty.textContent = '—';
            select.appendChild(empty);
            (validation.options || []).forEach(function (item) {
                var option = document.createElement('option');
                option.value = item;
                option.textContent = item;
                option.selected = item === value;
                select.appendChild(option);
            });
            box.appendChild(select);
            return box;
        }
        if (type === 'lookup' || type === 'lookupmulti') {
            box.appendChild(searchCell(column, value, 'lookup'));
            return box;
        }
        if (type === 'asset') {
            box.appendChild(searchCell(column, value, 'asset'));
            return box;
        }
        if (type === 'image') {
            box.appendChild(imageCell(column, value));
            return box;
        }
        var input = document.createElement('input');
        input.className = 'form-control form-control-sm';
        input.type = type === 'number' ? 'number' : 'text';
        if (input.type === 'text') input.maxLength = 8000;
        input.setAttribute('data-column', column.key);
        if (!column.followsParameter) {
            input.value = value == null ? '' : String(value);
        } else {
            input.value = value == null ? '' : String(value);
            input.classList.add('line-follows');
        }
        box.appendChild(input);
        return box;
    }

    function searchCell(column, value, kind) {
        var wrap = document.createElement('div');
        var hidden = document.createElement('input');
        hidden.type = 'hidden';
        hidden.setAttribute('data-column', column.key);
        hidden.setAttribute('data-shape', 'json');
        var current = document.createElement('div');
        current.className = 'small mb-1';
        if (kind === 'asset' && value && typeof value === 'object') {
            hidden.value = JSON.stringify('id:' + value.assetId);
            current.textContent = value.label || value.code || '';
        } else if (kind === 'lookup' && value) {
            var code = typeof value === 'object' ? value.code : value;
            hidden.value = JSON.stringify(code);
            current.textContent = (value.label || code || '');
        }
        var search = document.createElement('input');
        search.type = 'search';
        search.className = 'form-control form-control-sm';
        var plantWide = kind === 'asset'
            && (column.validation || {}).onlineAssetSearchScope === 'ALL_ACTIVE';
        search.placeholder = kind === 'asset'
            ? (plantWide ? 'جستجوی تجهیز در کل کارخانه — دست‌کم دو نویسه' : 'جستجوی تجهیز')
            : 'جستجوی فهرست';
        search.autocomplete = 'off';
        var results = document.createElement('div');
        results.className = 'list-group mt-1 d-none';
        // One request per pause in typing, and only the newest answer is drawn.
        var timer = null;
        var ticket = 0;
        search.addEventListener('input', function () {
            window.clearTimeout(timer);
            ticket += 1;
            var mine = ticket;
            var term = search.value.trim();
            if (Array.from(term).length < (plantWide ? 2 : 1)) {
                results.classList.add('d-none');
                return;
            }
            timer = window.setTimeout(function () { runSearch(term, mine); }, 250);
        });
        function runSearch(term, mine) {
            var group = wrap.closest('.line-group');
            var url = kind === 'asset'
                ? group.dataset.assets + '&column=' + encodeURIComponent(column.key) + '&q=' + encodeURIComponent(term)
                : group.dataset.lookups + encodeURIComponent((column.validation || {}).lookupList || '')
                    + '?q=' + encodeURIComponent(term);
            fetch(url, { headers: { Accept: 'application/json' } })
                .then(function (response) { return response.ok ? response.json() : []; })
                .then(function (items) {
                    if (mine !== ticket) return;
                    results.replaceChildren();
                    (items || []).forEach(function (item) {
                        var button = document.createElement('button');
                        button.type = 'button';
                        button.className = 'list-group-item list-group-item-action py-1';
                        button.textContent = item.label || item.code || '';
                        button.addEventListener('click', function () {
                            if (kind === 'asset') {
                                hidden.value = JSON.stringify('id:' + item.assetId);
                                current.textContent = item.label || item.code || '';
                            } else {
                                hidden.value = JSON.stringify(item.code);
                                current.textContent = item.label || item.code;
                            }
                            results.classList.add('d-none');
                            search.value = '';
                            sync(group);
                        });
                        results.appendChild(button);
                    });
                    results.classList.toggle('d-none', results.childElementCount === 0);
                })
                .catch(function () {
                    if (mine !== ticket) return;
                    results.classList.add('d-none');
                });
        }
        wrap.appendChild(current);
        wrap.appendChild(hidden);
        wrap.appendChild(search);
        wrap.appendChild(results);
        return wrap;
    }

    function imageCell(column, value) {
        var wrap = document.createElement('div');
        var hidden = document.createElement('input');
        hidden.type = 'hidden';
        hidden.setAttribute('data-column', column.key);
        hidden.setAttribute('data-shape', 'json');
        var ids = value && value.ids ? value.ids : [];
        hidden.value = JSON.stringify({ ids: ids });
        var list = document.createElement('div');
        list.className = 'small';
        list.textContent = ids.length ? ids.length + ' تصویر' : '';
        var file = document.createElement('input');
        file.type = 'file';
        file.accept = 'image/*';
        file.className = 'form-control form-control-sm';
        file.addEventListener('change', function () {
            var group = wrap.closest('.line-group');
            var row = wrap.closest('.line-row');
            if (!group.dataset.upload) {
                list.textContent = 'ابتدا پیش‌نویس را ذخیره کنید.';
                file.value = '';
                return;
            }
            if (!file.files || !file.files[0]) {
                return;
            }
            var body = new FormData();
            body.append('fieldKey', group.dataset.fieldKey);
            body.append('lineRowId', row.dataset.rowId);
            body.append('lineColumnKey', column.key);
            body.append('file', file.files[0]);
            fetch(group.dataset.upload, {
                method: 'POST',
                headers: window.AppCsrf ? AppCsrf.headers() : {},
                body: body
            }).then(function (response) {
                if (!response.ok) {
                    throw new Error('upload');
                }
                return response.json();
            }).then(function (saved) {
                var current = JSON.parse(hidden.value || '{"ids":[]}');
                current.ids.push(saved.id);
                hidden.value = JSON.stringify(current);
                list.textContent = current.ids.length + ' تصویر';
                file.value = '';
                sync(group);
            }).catch(function () {
                list.textContent = 'بارگذاری تصویر ناموفق بود.';
            });
        });
        wrap.appendChild(list);
        wrap.appendChild(hidden);
        wrap.appendChild(file);
        return wrap;
    }

    function drawRow(group, columns, stored) {
        var row = document.createElement('div');
        row.className = 'line-row border rounded p-2 mb-2';
        row.dataset.rowId = (stored && stored.rowId) || rowId();
        var grid = document.createElement('div');
        grid.className = 'row g-2';
        if (group.dataset.kind === 'ASSET_PARAMETERS') {
            var holder = document.createElement('div');
            holder.className = 'col-md-4';
            holder.appendChild(label('پارامتر'));
            var select = document.createElement('select');
            select.className = 'form-select form-select-sm line-parameter';
            var empty = document.createElement('option');
            empty.value = '';
            empty.textContent = '—';
            select.appendChild(empty);
            if (stored && stored.parameterKey) {
                var kept = document.createElement('option');
                kept.value = stored.parameterKey;
                kept.textContent = stored.parameterLabel || stored.parameterKey;
                kept.dataset.label = stored.parameterLabel || stored.parameterKey;
                kept.selected = true;
                select.appendChild(kept);
            }
            holder.appendChild(select);
            grid.appendChild(holder);
        }
        var followed = null;
        columns.forEach(function (column) {
            if (column.followsParameter) {
                followed = column;
                return;
            }
            grid.appendChild(cell(column, stored ? stored[column.key] : null, row.dataset.rowId));
        });
        if (group.dataset.kind === 'ASSET_PARAMETERS') {
            grid.appendChild(valueCell(followed ? followed.key : 'parameterValue', stored));
        }
        var remove = document.createElement('button');
        remove.type = 'button';
        remove.className = 'btn btn-sm btn-outline-danger mt-2';
        remove.textContent = 'حذف ردیف';
        remove.addEventListener('click', function () {
            row.remove();
            sync(group);
        });
        row.appendChild(grid);
        row.appendChild(remove);
        return row;
    }

    function valueCell(key, stored) {
        var box = document.createElement('div');
        box.className = 'col-md-4 line-value fill-field-wrap';
        box.dataset.readingKey = key;
        box.appendChild(label('مقدار'));
        var input = document.createElement('input');
        input.className = 'form-control form-control-sm line-parameter-value';
        input.type = 'number';
        input.step = 'any';
        input.setAttribute('data-column', key);
        var current = stored ? stored[key] : null;
        input.value = current == null ? '' : String(current);
        var choice = document.createElement('select');
        choice.className = 'form-select form-select-sm line-parameter-choice d-none';
        var hints = document.createElement('div');
        hints.className = 'fill-range-hints';
        var feedback = document.createElement('div');
        feedback.className = 'validation-feedback small mt-1 d-none';
        box.appendChild(input);
        box.appendChild(choice);
        box.appendChild(hints);
        box.appendChild(feedback);
        return box;
    }

    function chip(caption, text, tone) {
        var node = document.createElement('span');
        node.className = 'fill-range-chip' + (tone ? ' ' + tone : '');
        var name = document.createElement('span');
        name.className = 'fill-range-chip-label';
        name.textContent = caption;
        var value = document.createElement('bdi');
        value.className = 'fill-range-chip-value';
        value.textContent = text;
        node.appendChild(name);
        node.appendChild(document.createTextNode(' '));
        node.appendChild(value);
        return node;
    }

    function paintValue(row, parameter) {
        var input = row.querySelector('.line-parameter-value');
        var choice = row.querySelector('.line-parameter-choice');
        var hints = row.querySelector('.fill-range-hints');
        var feedback = row.querySelector('.validation-feedback');
        if (!input || !hints || !feedback) return;
        var box = input.closest('.line-value');
        var key = (box && box.dataset.readingKey) || input.getAttribute('data-column') || '';
        var dataType = parameter && parameter.dataType;
        var choiceType = dataType === 'select' || dataType === 'multiselect' || dataType === 'checkbox';
        if (choiceType && choice) {
            input.classList.add('d-none');
            input.removeAttribute('data-column');
            choice.classList.remove('d-none');
            choice.setAttribute('data-column', key);
            choice.dataset.bool = dataType === 'checkbox' ? 'true' : 'false';
            fillChoice(choice, parameter, choice.value || input.value);
            hints.replaceChildren();
            var summary = lineOptionSummary(parameter);
            if (summary) hints.appendChild(chip('وضعیت', summary, ''));
            refreshChoice(choice, parameter);
            return;
        }
        if (choice) {
            if (choice.value && !input.value) input.value = choice.value;
            choice.classList.add('d-none');
            choice.removeAttribute('data-column');
            choice.replaceChildren();
        }
        input.classList.remove('d-none');
        input.setAttribute('data-column', key);
        var numeric = !dataType || dataType === 'number';
        input.type = numeric ? 'number' : 'text';
        var band = lineParameterBand(parameter);
        input.dataset.warningMin = band.warningMin == null ? '' : String(band.warningMin);
        input.dataset.warningMax = band.warningMax == null ? '' : String(band.warningMax);
        input.dataset.dangerMin = band.dangerMin == null ? '' : String(band.dangerMin);
        input.dataset.dangerMax = band.dangerMax == null ? '' : String(band.dangerMax);
        input.dataset.gated = band.gated ? 'true' : 'false';
        hints.replaceChildren();
        if (band.warningText) hints.appendChild(chip('هشدار', band.warningText, 'is-warning'));
        if (band.dangerText) hints.appendChild(chip('خطر', band.dangerText, 'is-danger'));
        refreshSeverity(input);
    }

    function fillChoice(choice, parameter, current) {
        var multiple = parameter && parameter.dataType === 'multiselect';
        var selected = Array.isArray(current) ? current.map(String) : String(current == null ? '' : current).split(',');
        choice.multiple = !!multiple;
        choice.replaceChildren();
        if (!multiple) {
            var empty = document.createElement('option');
            empty.value = '';
            empty.textContent = '—';
            choice.appendChild(empty);
        }
        var options = parameter && parameter.dataType === 'checkbox'
            ? [{ value: 'true', label: 'بله' }, { value: 'false', label: 'خیر' }]
            : lineChoiceOptions(parameter);
        options.forEach(function (item) {
            var option = document.createElement('option');
            option.value = item.value;
            option.textContent = item.label;
            option.selected = selected.indexOf(item.value) >= 0;
            choice.appendChild(option);
        });
        if (!multiple) choice.value = selected[0] || '';
    }

    function refreshChoice(choice, parameter) {
        var feedback = choice.parentElement.querySelector('.validation-feedback');
        if (!feedback) return;
        var raw = choice.multiple
            ? Array.prototype.map.call(choice.selectedOptions, function (option) { return option.value; })
            : choice.value;
        var severity = lineOptionSeverity(parameter, raw);
        choice.classList.toggle('border-danger', severity === 'danger');
        choice.classList.toggle('border-warning', severity === 'warning');
        if (severity === 'danger') {
            feedback.textContent = 'این گزینه خطر محسوب می‌شود.';
            feedback.className = 'validation-feedback small mt-1 fw-semibold text-danger';
        } else if (severity === 'warning') {
            feedback.textContent = 'این گزینه هشدار محسوب می‌شود.';
            feedback.className = 'validation-feedback small mt-1 fw-semibold text-warning';
        } else {
            feedback.textContent = '';
            feedback.className = 'validation-feedback small mt-1 d-none';
        }
    }

    function refreshSeverity(input) {
        var feedback = input.parentElement.querySelector('.validation-feedback');
        if (!feedback) return;
        if (input.dataset.gated === 'true' || input.type !== 'number') {
            input.classList.remove('border-danger', 'border-warning');
            feedback.textContent = '';
            feedback.className = 'validation-feedback small mt-1 d-none';
            return;
        }
        var band = {
            gated: false,
            warningMin: bound(input.dataset.warningMin),
            warningMax: bound(input.dataset.warningMax),
            dangerMin: bound(input.dataset.dangerMin),
            dangerMax: bound(input.dataset.dangerMax)
        };
        var severity = lineParameterSeverity(band, input.value);
        input.classList.toggle('border-danger', severity === 'danger');
        input.classList.toggle('border-warning', severity === 'warning');
        if (severity === 'danger') {
            feedback.textContent = 'مقدار خارج از بازه خطر است.';
            feedback.className = 'validation-feedback small mt-1 fw-semibold text-danger';
        } else if (severity === 'warning') {
            feedback.textContent = 'مقدار خارج از بازه هشدار است.';
            feedback.className = 'validation-feedback small mt-1 fw-semibold text-warning';
        } else {
            feedback.textContent = '';
            feedback.className = 'validation-feedback small mt-1 d-none';
        }
    }

    function parameterOf(group, key) {
        var catalogue = catalogues.get(group) || [];
        for (var i = 0; i < catalogue.length; i++) {
            if (catalogue[i].key === key) return catalogue[i];
        }
        return null;
    }

    function loadParameters(group) {
        if (group.dataset.kind !== 'ASSET_PARAMETERS' || !group.dataset.parameters) {
            return;
        }
        var assetId = headerAssetId(group);
        if (!assetId) {
            applyAssetGate(group);
            return;
        }
        fetch(group.dataset.parameters + '&assetId=' + encodeURIComponent(assetId), {
            headers: { Accept: 'application/json' }
        }).then(function (response) {
            return response.ok ? response.json() : [];
        }).then(function (parameters) {
            catalogues.set(group, parameters || []);
            group.querySelectorAll('.line-parameter').forEach(function (select) {
                var current = select.value;
                select.replaceChildren();
                var empty = document.createElement('option');
                empty.value = '';
                empty.textContent = '—';
                select.appendChild(empty);
                (parameters || []).forEach(function (parameter) {
                    var option = document.createElement('option');
                    option.value = parameter.key;
                    option.dataset.label = parameter.label || parameter.key;
                    var taken = lineParameterTaken(group, select, parameter.key);
                    option.disabled = taken;
                    option.textContent = (parameter.label || parameter.key)
                        + (parameter.unit ? ' ' + parameter.unit : '')
                        + (taken ? ' — ثبت شده' : '');
                    option.selected = parameter.key === current && !taken;
                    select.appendChild(option);
                });
                if (current && !select.value) {
                    var kept = document.createElement('option');
                    kept.value = current;
                    kept.textContent = current;
                    kept.selected = true;
                    select.appendChild(kept);
                }
                paintValue(select.closest('.line-row'), parameterOf(group, select.value));
            });
            sync(group);
        }).catch(function () {
            /* The catalogue stays as drawn; the server refuses an unknown parameter. */
        });
    }

    function lineHelpId(rowIdentity, columnKey) {
        return 'line-help-' + rowIdentity + '-' + columnKey;
    }
    globalThis.lineHelpId = lineHelpId;

    document.querySelectorAll('.line-group').forEach(function (group) {
        var columns = read(group.querySelector('.line-columns'));
        var rows = read(group.querySelector('.line-rows'));
        var host = group.querySelector('.line-row-host');
        rows.forEach(function (stored) {
            host.appendChild(drawRow(group, columns, stored));
        });
        var add = group.querySelector('.line-add');
        if (add) {
            add.addEventListener('click', function () {
                host.appendChild(drawRow(group, columns, null));
                sync(group);
                loadParameters(group);
            });
        }
        group.addEventListener('input', function (event) {
            if (event.target && event.target.classList && event.target.classList.contains('line-parameter-value')) {
                refreshSeverity(event.target);
            }
            sync(group);
        });
        group.addEventListener('change', function (event) {
            var select = event.target;
            if (select && select.classList && select.classList.contains('line-parameter')) {
                var chosen = select.selectedOptions && select.selectedOptions[0];
                if (chosen && chosen.disabled) {
                    select.value = '';
                }
                var parameterRow = select.closest('.line-row');
                var reading = parameterRow && parameterRow.querySelector('.line-parameter-value');
                var readingChoice = parameterRow && parameterRow.querySelector('.line-parameter-choice');
                if (reading) reading.value = '';
                if (readingChoice) readingChoice.value = '';
                paintValue(parameterRow, parameterOf(group, select.value));
            }
            if (select && select.classList && select.classList.contains('line-parameter-choice')) {
                var row = select.closest('.line-row');
                var parameterSelect = row && row.querySelector('.line-parameter');
                refreshChoice(select, parameterOf(group, parameterSelect ? parameterSelect.value : ''));
            }
            sync(group);
        });
        var form = group.closest('form');
        if (form) {
            form.addEventListener('submit', function () {
                sync(group);
            });
        }
        sync(group);
        loadParameters(group);
        group.querySelectorAll('script').forEach(function (script) {
            script.remove();
        });
    });

    document.addEventListener('change', function (event) {
        var name = event.target && event.target.name;
        if (!name || name.indexOf('fd_') !== 0) {
            return;
        }
        document.querySelectorAll('.line-group').forEach(function (group) {
            if (name === 'fd_' + group.dataset.assetField) {
                group.querySelectorAll('.line-parameter').forEach(function (select) {
                    select.value = '';
                });
                group.querySelectorAll('.line-parameter-value').forEach(function (input) {
                    input.value = '';
                });
                group.querySelectorAll('.line-parameter-choice').forEach(function (choice) {
                    choice.value = '';
                });
                loadParameters(group);
                sync(group);
            }
        });
    });
})();
