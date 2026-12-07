/*
 * Column editor for a form line group. The server is the boundary: this only
 * assembles lineColumnsJson. A hidden column left by a type change still posts,
 * and LineGroups.definition ignores it unless the field type is lines.
 */
(function () {
    var TYPES = [
        ['text', 'متن'],
        ['textarea', 'متن بلند'],
        ['number', 'عدد'],
        ['select', 'انتخابی'],
        ['checkbox', 'تیک'],
        ['lookup', 'اطلاعات مرجع'],
        ['lookupmulti', 'اطلاعات مرجع چندتایی'],
        ['image', 'تصویر'],
        ['asset', 'تجهیز']
    ];

    function readJson(node) {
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

    function lists(form) {
        var select = form.querySelector('[name="lookupList"]');
        var out = [];
        if (!select) {
            return out;
        }
        Array.prototype.forEach.call(select.options, function (option) {
            if (option.value) {
                out.push({ code: option.value, label: option.textContent });
            }
        });
        return out;
    }

    function option(value, label, selected) {
        var node = document.createElement('option');
        node.value = value;
        node.textContent = label;
        node.selected = selected;
        return node;
    }

    function fillAssetFields(block) {
        var select = block.querySelector('.line-asset-field');
        if (!select) {
            return;
        }
        var chosen = select.getAttribute('data-saved') || select.value || '';
        var source = readJson(block.querySelector('.line-asset-field-options'));
        select.replaceChildren(option('', '—', chosen === ''));
        source.forEach(function (field) {
            select.appendChild(option(field.key, field.label + ' · ' + field.key, field.key === chosen));
        });
    }

    /**
     * Which extra controls a column type owns. A hidden one still posts if it stays checked,
     * so the caller clears «مقدار پارامتر» and «فقط آنلاین» when the type no longer uses them.
     * «مقدار پارامتر» is the reading of an asset-parameter group, never a free column.
     */
    function lineColumnControls(type, kind) {
        var lookup = type === 'lookup' || type === 'lookupmulti';
        var asset = type === 'asset';
        var reading = kind === 'ASSET_PARAMETERS' && (
            type === 'text' || type === 'textarea' || type === 'number'
            || type === 'select' || type === 'checkbox');
        return {
            list: lookup,
            options: type === 'select',
            coverage: asset,
            plantWide: asset,
            online: lookup || asset,
            follows: reading
        };
    }

    function applyColumnControls(row, kind) {
        var controls = lineColumnControls(valueOf(row, '.line-col-type') || 'text', kind);
        setExtra(row, '.line-extra-list', controls.list);
        setExtra(row, '.line-extra-options', controls.options);
        setExtra(row, '.line-extra-coverage', controls.coverage);
        setExtra(row, '.line-extra-plant-wide', controls.plantWide);
        setExtra(row, '.line-extra-online', controls.online);
        setExtra(row, '.line-extra-follows', controls.follows);
        if (!controls.follows) {
            uncheck(row, '.line-col-follows');
        }
        if (!controls.online) {
            uncheck(row, '.line-col-online');
        }
        if (!controls.plantWide) {
            uncheck(row, '.line-col-plant-wide');
        }
    }

    function setExtra(row, selector, show) {
        var node = row.querySelector(selector);
        if (!node) {
            return;
        }
        node.classList.toggle('d-none', !show);
        Array.prototype.forEach.call(node.querySelectorAll('input, select, textarea'), function (control) {
            control.disabled = !show;
        });
    }

    function uncheck(row, selector) {
        var box = row.querySelector(selector);
        if (box) {
            box.checked = false;
        }
    }

    function columnCell(node, extra) {
        var col = document.createElement('div');
        col.className = 'col-md-4' + (extra ? ' ' + extra : '');
        col.appendChild(node);
        return col;
    }

    function kindOf(block) {
        var kind = block.querySelector('.line-kind');
        return kind && kind.value ? kind.value : 'FREE';
    }

    globalThis.lineColumnControls = lineColumnControls;

    function columnRow(column, listOptions, kind) {
        var row = document.createElement('div');
        row.className = 'row g-2 align-items-end border-top pt-2 mt-2 line-column';
        var validation = column.validation || {};
        var type = document.createElement('select');
        type.className = 'form-select form-select-sm line-col-type';
        TYPES.forEach(function (pair) {
            type.appendChild(option(pair[0], pair[1], pair[0] === (column.dataType || 'text')));
        });
        type.value = column.dataType || 'text';
        var key = input('text', 'line-col-key', column.key || '', 'کلید');
        var label = input('text', 'line-col-label', column.label || '', 'عنوان');
        var help = document.createElement('textarea');
        help.className = 'form-control form-control-sm line-col-help';
        help.rows = 2;
        help.placeholder = 'راهنما برای اپراتور';
        help.value = column.helpText || '';
        var required = check('line-col-required', 'اجباری', !!column.required);
        var follows = check('line-col-follows', 'مقدار پارامتر', !!column.followsParameter);
        var lookup = document.createElement('select');
        lookup.className = 'form-select form-select-sm line-col-list';
        lookup.appendChild(option('', 'فهرست مرجع', false));
        listOptions.forEach(function (item) {
            lookup.appendChild(option(item.code, item.label, item.code === validation.lookupList));
        });
        var online = check('line-col-online', 'فقط آنلاین', validation.capture === 'ONLINE');
        var options = document.createElement('textarea');
        options.className = 'form-control form-control-sm line-col-options';
        options.rows = 2;
        options.placeholder = 'هر خط یک گزینه';
        if (Array.isArray(validation.options)) {
            options.value = validation.options.join('\n');
        }
        var coverage = document.createElement('select');
        coverage.className = 'form-select form-select-sm line-col-coverage';
        [['HIERARCHY', 'سلسله‌مراتب'], ['TEMPLATES', 'قالب‌ها'], ['BOTH', 'هر دو']].forEach(function (pair) {
            coverage.appendChild(option(pair[0], pair[1], pair[0] === (validation.assetCoverage || 'HIERARCHY')));
        });
        var plantWide = check('line-col-plant-wide', 'جستجوی آنلاین در کل کارخانه',
            validation.onlineAssetSearchScope === 'ALL_ACTIVE');
        var remove = document.createElement('button');
        remove.type = 'button';
        remove.className = 'btn btn-sm btn-outline-danger';
        remove.textContent = 'حذف ستون';
        remove.addEventListener('click', function () {
            row.remove();
        });
        [columnCell(key), columnCell(label), columnCell(wrap(type, 'نوع')), columnCell(required),
            columnCell(follows, 'line-extra-follows'), columnCell(wrap(lookup, 'فهرست'), 'line-extra-list'),
            columnCell(online, 'line-extra-online'), columnCell(wrap(options, 'گزینه‌ها'), 'line-extra-options'),
            columnCell(wrap(coverage, 'پوشش تجهیز'), 'line-extra-coverage'),
            columnCell(plantWide, 'line-extra-plant-wide'), columnCell(wrap(remove, ''))]
            .forEach(function (cell) {
                row.appendChild(cell);
            });
        var helpCell = document.createElement('div');
        helpCell.className = 'col-12';
        helpCell.appendChild(wrap(help, 'راهنما برای اپراتور'));
        row.appendChild(helpCell);
        applyColumnControls(row, kind || 'FREE');
        return row;
    }

    function input(type, className, value, placeholder) {
        var node = document.createElement('input');
        node.type = type;
        node.className = 'form-control form-control-sm ' + className;
        node.value = value;
        node.placeholder = placeholder;
        return node;
    }

    function check(className, label, checked) {
        var wrap = document.createElement('label');
        wrap.className = 'form-check-label small d-block';
        var box = document.createElement('input');
        box.type = 'checkbox';
        box.className = 'form-check-input me-1 ' + className;
        box.checked = checked;
        wrap.appendChild(box);
        wrap.appendChild(document.createTextNode(label));
        return wrap;
    }

    function wrap(control, caption) {
        var box = document.createElement('div');
        if (caption) {
            var label = document.createElement('div');
            label.className = 'form-text';
            label.textContent = caption;
            box.appendChild(label);
        }
        box.appendChild(control);
        return box;
    }

    function valueOf(row, selector) {
        var node = row.querySelector(selector);
        return node ? node.value.trim() : '';
    }

    function checked(row, selector) {
        var node = row.querySelector(selector);
        return !!(node && node.checked);
    }

    function collect(block) {
        var columns = [];
        block.querySelectorAll('.line-column').forEach(function (row) {
            var dataType = valueOf(row, '.line-col-type');
            var validation = {};
            if (dataType === 'lookup' || dataType === 'lookupmulti') {
                var list = valueOf(row, '.line-col-list');
                if (list) {
                    validation.lookupList = list;
                }
                if (checked(row, '.line-col-online')) {
                    validation.capture = 'ONLINE';
                }
            }
            if (dataType === 'select') {
                validation.options = valueOf(row, '.line-col-options').split(/\r?\n/)
                    .map(function (line) { return line.trim(); })
                    .filter(Boolean);
            }
            if (dataType === 'asset') {
                validation.capture = checked(row, '.line-col-online') ? 'ONLINE' : 'OFFLINE';
                validation.assetCoverage = valueOf(row, '.line-col-coverage') || 'HIERARCHY';
                if (checked(row, '.line-col-plant-wide')) {
                    validation.onlineAssetSearchScope = 'ALL_ACTIVE';
                }
            }
            var column = {
                key: valueOf(row, '.line-col-key'),
                label: valueOf(row, '.line-col-label'),
                dataType: dataType,
                required: checked(row, '.line-col-required'),
                followsParameter: checked(row, '.line-col-follows'),
                validation: validation
            };
            var helpText = valueOf(row, '.line-col-help');
            if (helpText) {
                column.helpText = helpText;
            }
            columns.push(column);
        });
        var hidden = block.querySelector('.line-columns-json');
        if (hidden) {
            hidden.value = JSON.stringify(columns);
        }
    }

    document.querySelectorAll('.line-group-block').forEach(function (block) {
        var initial = readJson(block.querySelector('.line-columns-initial'));
        var marker = block.querySelector('.line-columns-initial');
        var form = block.closest('form');
        fillAssetFields(block);
        var table = block.querySelector('.line-column-table');
        var listOptions = lists(form);
        initial.forEach(function (column) {
            table.appendChild(columnRow(column, listOptions, kindOf(block)));
        });
        var add = block.querySelector('.line-column-add');
        if (add) {
            add.addEventListener('click', function () {
                table.appendChild(columnRow({}, listOptions, kindOf(block)));
            });
        }
        block.addEventListener('change', function (event) {
            var target = event.target;
            if (!target || !target.classList) {
                return;
            }
            if (target.classList.contains('line-col-type') || target.classList.contains('line-kind')) {
                var kind = kindOf(block);
                block.querySelectorAll('.line-column').forEach(function (row) {
                    applyColumnControls(row, kind);
                });
            }
        });
        if (form) {
            form.addEventListener('submit', function () {
                collect(block);
            });
        }
        if (marker) {
            marker.remove();
        }
    });
})();
