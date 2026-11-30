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

    function columnRow(column, listOptions) {
        var row = document.createElement('div');
        row.className = 'row g-2 align-items-end border-top pt-2 mt-2 line-column';
        var validation = column.validation || {};
        var type = document.createElement('select');
        type.className = 'form-select form-select-sm line-col-type';
        TYPES.forEach(function (pair) {
            type.appendChild(option(pair[0], pair[1], pair[0] === (column.dataType || 'text')));
        });
        var key = input('text', 'line-col-key', column.key || '', 'کلید');
        var label = input('text', 'line-col-label', column.label || '', 'عنوان');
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
        var remove = document.createElement('button');
        remove.type = 'button';
        remove.className = 'btn btn-sm btn-outline-danger';
        remove.textContent = 'حذف ستون';
        remove.addEventListener('click', function () {
            row.remove();
        });
        [key, label, wrap(type, 'نوع'), required, follows, wrap(lookup, 'فهرست'), online,
            wrap(options, 'گزینه‌ها'), wrap(coverage, 'پوشش تجهیز'), wrap(remove, '')]
            .forEach(function (cell) {
                var col = document.createElement('div');
                col.className = 'col-md-4';
                col.appendChild(cell);
                row.appendChild(col);
            });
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
            }
            columns.push({
                key: valueOf(row, '.line-col-key'),
                label: valueOf(row, '.line-col-label'),
                dataType: dataType,
                required: checked(row, '.line-col-required'),
                followsParameter: checked(row, '.line-col-follows'),
                validation: validation
            });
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
            table.appendChild(columnRow(column, listOptions));
        });
        var add = block.querySelector('.line-column-add');
        if (add) {
            add.addEventListener('click', function () {
                table.appendChild(columnRow({}, listOptions));
            });
        }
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
