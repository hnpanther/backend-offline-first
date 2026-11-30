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

    globalThis.lineParameterBand = lineParameterBand;
    globalThis.lineParameterSeverity = lineParameterSeverity;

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
                var key = input.getAttribute('data-column');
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
        if (add) {
            add.disabled = rows.length >= max;
        }
    }

    function label(text) {
        var node = document.createElement('label');
        node.className = 'form-label small mb-0';
        node.textContent = text;
        return node;
    }

    function cell(column, value) {
        var box = document.createElement('div');
        box.className = 'col-md-4';
        box.appendChild(label(column.label || column.key));
        var type = column.dataType;
        var validation = column.validation || {};
        if (type === 'textarea') {
            var area = document.createElement('textarea');
            area.className = 'form-control form-control-sm';
            area.rows = 2;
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
        search.placeholder = kind === 'asset' ? 'جستجوی تجهیز' : 'جستجوی فهرست';
        search.autocomplete = 'off';
        var results = document.createElement('div');
        results.className = 'list-group mt-1 d-none';
        search.addEventListener('input', function () {
            var term = search.value.trim();
            if (term.length < 1) {
                results.classList.add('d-none');
                return;
            }
            var group = wrap.closest('.line-group');
            var url = kind === 'asset'
                ? group.dataset.assets + '&column=' + encodeURIComponent(column.key) + '&q=' + encodeURIComponent(term)
                : group.dataset.lookups + encodeURIComponent((column.validation || {}).lookupList || '')
                    + '?q=' + encodeURIComponent(term);
            fetch(url, { headers: { Accept: 'application/json' } })
                .then(function (response) { return response.ok ? response.json() : []; })
                .then(function (items) {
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
                    results.classList.add('d-none');
                });
        });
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
            grid.appendChild(cell(column, stored ? stored[column.key] : null));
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
        box.appendChild(label('مقدار'));
        var input = document.createElement('input');
        input.className = 'form-control form-control-sm line-parameter-value';
        input.type = 'number';
        input.step = 'any';
        input.setAttribute('data-column', key);
        var current = stored ? stored[key] : null;
        input.value = current == null ? '' : String(current);
        var hints = document.createElement('div');
        hints.className = 'fill-range-hints';
        var feedback = document.createElement('div');
        feedback.className = 'validation-feedback small mt-1 d-none';
        box.appendChild(input);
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
        var hints = row.querySelector('.fill-range-hints');
        var feedback = row.querySelector('.validation-feedback');
        if (!input || !hints || !feedback) return;
        var numeric = !parameter || !parameter.dataType || parameter.dataType === 'number';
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
        var header = document.querySelector('[name="fd_' + group.dataset.assetField + '"]');
        if (!header) {
            return;
        }
        var assetId = assetToken(header.value);
        if (!assetId && header.value && header.value.charAt(0) === '{') {
            try {
                assetId = assetToken(JSON.parse(header.value));
            } catch (e) {
                assetId = '';
            }
        }
        if (!assetId) {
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
                    option.textContent = (parameter.label || parameter.key)
                        + (parameter.unit ? ' ' + parameter.unit : '');
                    option.selected = parameter.key === current;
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
                paintValue(select.closest('.line-row'), parameterOf(group, select.value));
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
                loadParameters(group);
            }
        });
    });
})();
