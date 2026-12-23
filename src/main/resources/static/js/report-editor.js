/**
 * The report editor: colours the SQL, turns every :name into a filter row, lists the tables and
 * columns the author may read, and runs a test in place. The server repeats every check.
 */
(function (root) {
    'use strict';

    var KEYWORDS = ('select from where and or not in is null as on join left right inner full outer cross lateral group by order having limit offset with '
        + 'union all distinct case when then else end between like ilike asc desc nulls first last filter over partition exists any some true false interval cast').split(' ');
    var TOKEN = /(--[^\n]*|\/\*[\s\S]*?(?:\*\/|$))|('(?:[^']|'')*(?:'|$))|("(?:[^"]|"")*(?:"|$))|(::?)([a-zA-Z_]\w*)?|(\d+(?:\.\d+)?)|([a-zA-Z_]\w*)|([\s\S])/g;
    var SERVER_FILLED = 'current_user_id';

    /** The statement as [kind, text] pairs; kinds: comment, string, name, filter, number, keyword, plain. */
    function tokens(sql) {
        var found = [];
        sql.replace(TOKEN, function (all, comment, text, name, colon, after, number, word) {
            if (comment) found.push(['comment', all]);
            else if (text) found.push(['string', all]);
            else if (name) found.push(['name', all]);
            else if (colon) found.push([colon === ':' && after ? 'filter' : 'plain', all]);
            else if (number) found.push(['number', all]);
            else if (word) found.push([KEYWORDS.indexOf(word.toLowerCase()) >= 0 ? 'keyword' : 'plain', all]);
            else found.push(['plain', all]);
            return all;
        });
        return found;
    }

    /** The names written as :name, once each and in the order they appear. */
    function names(sql) {
        var seen = [];
        tokens(sql).forEach(function (token) {
            if (token[0] !== 'filter') return;
            var name = token[1].slice(1);
            if (seen.indexOf(name) < 0) seen.push(name);
        });
        return seen;
    }

    function guess(name) {
        if (/^(from|since|start)(_|$)|_from$/.test(name)) return { type: 'DATE_FROM', label: 'از تاریخ', defaultValue: 'today-30', required: true };
        if (/^(to|until|end)(_|$)|_to$/.test(name)) return { type: 'DATE_TO', label: 'تا تاریخ', defaultValue: 'today', required: true };
        if (/unit/.test(name)) return { type: 'UNIT', label: 'واحد' };
        if (/class/.test(name)) return { type: 'ASSET_CLASS', label: 'کلاس تجهیز' };
        if (/asset/.test(name)) return { type: 'ASSET', label: 'تجهیز' };
        if (/template/.test(name)) return { type: 'TEMPLATE', label: 'قالب لاگ‌شیت' };
        if (/form/.test(name)) return { type: 'FORM', label: 'فرم' };
        if (/user|person/.test(name)) return { type: 'PERSON', label: 'کاربر' };
        return { type: 'TEXT', label: name };
    }

    /**
     * The filters a statement needs, keeping what the author already set. «:unit_ids» belongs to the
     * unit filter «unit», so it asks for that one rather than for a filter of its own.
     */
    function filtersFor(sql, known) {
        var result = [];
        names(sql).forEach(function (name) {
            if (name === SERVER_FILLED) return;
            var owner = name.replace(/_ids$/, '');
            var wanted = owner !== name && !known.some(function (one) { return one.name === name; }) ? owner : name;
            if (result.some(function (one) { return one.name === wanted; })) return;
            var kept = known.filter(function (one) { return one.name === wanted; })[0];
            if (!kept) {
                kept = Object.assign({ name: wanted, required: false, defaultValue: null, options: [] }, guess(wanted));
                if (wanted !== name) kept.type = 'UNIT';
            }
            result.push(kept);
        });
        return result;
    }

    var api = { tokens: tokens, names: names, filtersFor: filtersFor };
    if (typeof module !== 'undefined' && module.exports) { module.exports = api; return; }

    var page = document.querySelector('[data-report-editor]');
    if (!page) return;
    var one = function (selector) { return page.querySelector(selector); };
    var data = JSON.parse(one('[data-editor-data]').textContent);
    var sql = one('[data-sql-text]');
    var colours = one('[data-sql-colours]');
    var known = data.parameters.slice();
    var current = [];
    var testValues = {};

    function make(tag, className, text) {
        var element = document.createElement(tag);
        if (className) element.className = className;
        if (text != null) element.textContent = text;
        return element;
    }

    // ---------------------------------------------------------------- the statement
    function paint() {
        colours.textContent = '';
        tokens(sql.value).forEach(function (token) {
            colours.appendChild(token[0] === 'plain' ? document.createTextNode(token[1]) : make('span', 'sql-' + token[0], token[1]));
        });
        colours.appendChild(document.createTextNode('\n'));
        follow();
    }

    function follow() {
        colours.scrollTop = sql.scrollTop;
        colours.scrollLeft = sql.scrollLeft;
    }

    function insert(text) {
        sql.focus();
        sql.setRangeText(text, sql.selectionStart, sql.selectionEnd, 'end');
        changed();
    }

    var waiting;
    function changed() {
        paint();
        clearTimeout(waiting);
        waiting = setTimeout(drawParameters, 250);
    }

    sql.addEventListener('input', changed);
    sql.addEventListener('scroll', follow);
    sql.addEventListener('keydown', function (event) {
        if (event.key === 'Enter' && (event.ctrlKey || event.metaKey)) {
            event.preventDefault();
            runTest();
        }
    });

    // ---------------------------------------------------------------- filters
    var STARTS = [['', 'خالی'], ['today', 'امروز'], ['today-7', '۷ روز پیش'], ['today-30', '۳۰ روز پیش'], ['today-90', '۹۰ روز پیش'],
        ['month', 'اول این ماه'], ['month-1', 'اول ماه پیش'], ['year', 'اول امسال']];

    function select(options, value) {
        var field = make('select', 'form-select form-select-sm');
        options.forEach(function (option) {
            var entry = make('option', null, option[1]);
            entry.value = option[0];
            field.appendChild(entry);
        });
        field.value = value == null ? '' : value;
        return field;
    }

    function labelled(text, field) {
        var label = make('label', 'report-parameter-field');
        label.appendChild(make('span', null, text));
        label.appendChild(field);
        return label;
    }

    function drawParameters() {
        current = filtersFor(sql.value, known);
        current.forEach(function (parameter) {
            if (!known.some(function (one) { return one.name === parameter.name; })) known.push(parameter);
        });
        var shape = current.map(function (one) { return one.name + one.type; }).join('|');
        var box = one('[data-parameters]');
        one('[data-no-parameters]').hidden = current.length > 0;
        if (box.dataset.shape === shape) return;
        box.dataset.shape = shape;
        box.textContent = '';
        current.forEach(function (parameter) { box.appendChild(parameterRow(parameter)); });
    }

    function parameterRow(parameter) {
        var row = make('div', 'report-parameter');
        row.dataset.parameter = parameter.name;
        var name = make('code', 'report-parameter-name', ':' + parameter.name + (parameter.type === 'UNIT' ? '  :' + parameter.name + '_ids' : ''));
        name.dir = 'ltr';
        var head = make('div', 'report-parameter-head');
        head.appendChild(name);
        row.appendChild(head);

        var label = make('input', 'form-control form-control-sm');
        label.value = parameter.label || '';
        label.maxLength = 100;
        label.addEventListener('input', function () { parameter.label = label.value; });
        row.appendChild(labelled('عنوان', label));

        var type = select(data.types.map(function (one) { return [one.code, one.label]; }), parameter.type);
        type.dataset.parameterType = '';
        type.addEventListener('change', function () {
            parameter.type = type.value;
            parameter.defaultValue = null;
            delete testValues[parameter.name];
            drawParameters();
        });
        row.appendChild(labelled('نوع', type));

        var dated = parameter.type === 'DATE_FROM' || parameter.type === 'DATE_TO';
        var picked = data.types.some(function (one) { return one.code === parameter.type && one.picked; });
        if (parameter.type === 'CHOICE') {
            var options = make('input', 'form-control form-control-sm');
            options.value = (parameter.options || []).join('، ');
            options.placeholder = 'زیاد، متوسط، کم';
            options.addEventListener('input', function () {
                parameter.options = options.value.split(/[،,]/).map(function (text) { return text.trim(); }).filter(Boolean);
            });
            row.appendChild(labelled('گزینه‌ها با ویرگول', options));
        }
        if (!picked) {
            var start = dated ? select(STARTS, parameter.defaultValue)
                : parameter.type === 'BOOLEAN' ? select([['', 'خالی'], ['true', 'بله'], ['false', 'خیر']], parameter.defaultValue) : make('input', 'form-control form-control-sm');
            if (start.tagName === 'INPUT') start.value = parameter.defaultValue || '';
            start.addEventListener('input', function () { parameter.defaultValue = start.value || null; });
            row.appendChild(labelled('مقدار آغاز', start));
        }

        var test;
        if (dated) test = select(STARTS.slice(1), testValues[parameter.name] || parameter.defaultValue || 'today');
        else if (parameter.type === 'BOOLEAN') test = select([['', 'خالی'], ['true', 'بله'], ['false', 'خیر']], testValues[parameter.name]);
        else if (picked) {
            test = select([['', 'خالی']], '');
            test.classList.add('remote-select');
            test.dataset.remoteUrl = '/report-builder/choices/' + parameter.type;
        } else {
            test = make('input', 'form-control form-control-sm');
            test.value = testValues[parameter.name] || '';
            test.placeholder = 'خالی';
        }
        test.dataset.testValue = parameter.name;
        test.addEventListener('input', function () { testValues[parameter.name] = test.value; });
        row.appendChild(labelled('مقدار آزمایش', test));
        if (picked && root.initRemoteSelects) root.initRemoteSelects(row);

        var required = make('input', 'form-check-input');
        required.type = 'checkbox';
        required.checked = !!parameter.required;
        required.addEventListener('change', function () { parameter.required = required.checked; });
        var must = make('label', 'form-check report-parameter-required');
        must.appendChild(required);
        must.appendChild(make('span', null, 'اجباری'));
        head.appendChild(must);
        return row;
    }

    // ---------------------------------------------------------------- chart and saving
    var chartKind = one('[data-chart-kind]'), chartLabel = one('[data-chart-label]'), chartValue = one('[data-chart-value]');
    if (data.chart) {
        chartKind.value = data.chart.kind || '';
        chartLabel.value = data.chart.labelColumn || '';
        chartValue.value = data.chart.valueColumn || '';
    }
    function chartFields() {
        chartLabel.disabled = chartValue.disabled = !chartKind.value;
        chartLabel.required = chartValue.required = !!chartKind.value;
    }
    chartKind.addEventListener('change', chartFields);
    chartFields();

    one('[data-report-form]').addEventListener('submit', function () {
        drawParameters();
        one('[data-parameters-json]').value = JSON.stringify(current);
        one('[data-chart-json]').value = chartKind.value ? JSON.stringify({ kind: chartKind.value, labelColumn: chartLabel.value.trim(), valueColumn: chartValue.value.trim() }) : '';
    });

    // ---------------------------------------------------------------- test
    var runButton = one('[data-test-run]');
    var output = one('[data-test-result]');

    async function runTest() {
        if (!runButton || runButton.disabled) return;
        drawParameters();
        var values = {};
        page.querySelectorAll('[data-test-value]').forEach(function (field) { values[field.dataset.testValue] = field.value; });
        runButton.disabled = true;
        output.textContent = 'در حال اجرا…';
        try {
            show(await root.AppCsrf.postJson('/report-builder/test', {
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ queryText: sql.value, parameters: current, values: values, unitId: one('[data-test-unit]').value || null })
            }));
        } catch (error) {
            show({ error: error.message, position: -1 });
        } finally {
            runButton.disabled = false;
        }
    }

    function show(answer) {
        output.textContent = '';
        if (answer.error) {
            var problem = make('div', 'alert alert-danger mb-0 report-lines', answer.error);
            problem.dir = 'auto';
            if (answer.position > 0) {
                var before = sql.value.slice(0, answer.position - 1).split('\n');
                var jump = make('button', 'btn btn-sm btn-outline-danger d-block mt-2', 'رفتن به سطر ' + before.length);
                jump.type = 'button';
                jump.addEventListener('click', function () {
                    var rest = /^\w+|^./.exec(sql.value.slice(answer.position - 1));
                    sql.focus();
                    sql.setSelectionRange(answer.position - 1, answer.position - 1 + (rest ? rest[0].length : 0));
                    sql.scrollTop = Math.max(0, (before.length - 4) * parseFloat(getComputedStyle(sql).lineHeight));
                });
                problem.appendChild(jump);
            }
            output.appendChild(problem);
            return;
        }
        output.appendChild(make('p', 'small text-muted mb-2', (answer.more ? 'بیش از ' : '') + answer.rows.length + ' ردیف · ' + (answer.millis / 1000).toFixed(1) + ' ثانیه'));
        var viewport = make('div', 'enterprise-table-viewport custom-report-viewport');
        var table = make('table', 'table table-sm table-hover align-middle mb-0');
        var head = make('tr');
        answer.columns.forEach(function (column) { head.appendChild(make('th', null, column)); });
        table.appendChild(make('thead')).appendChild(head);
        var body = table.appendChild(make('tbody'));
        answer.rows.forEach(function (cells) {
            var row = body.appendChild(make('tr'));
            cells.forEach(function (cell, i) { row.appendChild(make('td', answer.numeric[i] ? 'is-number' : null)).appendChild(make('bdi', null, cell)); });
        });
        viewport.appendChild(table);
        output.appendChild(viewport);
        var list = one('[data-chart-columns]');
        list.textContent = '';
        answer.columns.forEach(function (column) { list.appendChild(make('option')).value = column; });
    }
    if (runButton) runButton.addEventListener('click', runTest);

    // ---------------------------------------------------------------- the guide
    function plain(text) {
        return String(text).toLowerCase().replace(/ي/g, 'ی').replace(/ك/g, 'ک').replace(/\u200c/g, ' ');
    }

    var guide = one('[data-guide-list]');
    var groups = {};
    data.views.forEach(function (view) {
        if (!groups[view.group]) {
            groups[view.group] = make('div', 'guide-group');
            groups[view.group].appendChild(make('h3', null, view.group));
            guide.appendChild(groups[view.group]);
        }
        var table = make('details', 'guide-view');
        table.dataset.search = plain(view.name + ' ' + view.title);
        var summary = make('summary');
        summary.appendChild(make('strong', null, view.title));
        summary.appendChild(make('code', null, view.name)).dir = 'ltr';
        table.appendChild(summary);
        table.appendChild(make('p', null, view.rowIs));
        var use = make('button', 'guide-insert guide-insert-view', 'نوشتن نام جدول');
        use.type = 'button';
        use.dataset.insert = view.name;
        table.appendChild(use);
        view.columns.forEach(function (column) {
            var button = make('button', 'guide-column');
            button.type = 'button';
            button.dataset.insert = column[0];
            button.dataset.search = plain(column[0] + ' ' + column[1]);
            button.appendChild(make('span', null, column[1]));
            button.appendChild(make('code', null, column[0])).dir = 'ltr';
            button.appendChild(make('em', null, column[2]));
            table.appendChild(button);
        });
        groups[view.group].appendChild(table);
    });
    page.addEventListener('click', function (event) {
        var button = event.target.closest('[data-insert]');
        if (button) insert(button.dataset.insert);
    });
    one('[data-guide-search]').addEventListener('input', function (event) {
        var wanted = plain(event.target.value.trim());
        guide.querySelectorAll('.guide-view').forEach(function (table) {
            var whole = !wanted || table.dataset.search.indexOf(wanted) >= 0;
            var some = false;
            table.querySelectorAll('.guide-column').forEach(function (column) {
                var match = whole || column.dataset.search.indexOf(wanted) >= 0;
                column.hidden = !match;
                some = some || match;
            });
            table.hidden = !whole && !some;
            table.open = !!wanted && !whole && some;
        });
        guide.querySelectorAll('.guide-group').forEach(function (group) { group.hidden = !group.querySelector('.guide-view:not([hidden])'); });
    });

    var share = one('[data-share-form]');
    if (share) {
        share.addEventListener('submit', function (event) {
            var all = share.querySelector('[data-all-units]');
            if (all.checked && !all.defaultChecked && !root.confirm('با این تیک، همهٔ نقش‌های انتخاب‌شده اطلاعات کل کارخانه را می‌بینند. ذخیره شود؟')) event.preventDefault();
        });
    }

    paint();
    drawParameters();
})(typeof window === 'undefined' ? this : window);
