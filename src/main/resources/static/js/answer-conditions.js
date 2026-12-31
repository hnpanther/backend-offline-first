/*
 * The editor of «conditions on answers»: up to a few rows of «field — comparison — value», kept as
 * JSON in one hidden input. Used by a button's form («ارتباط با سامانه‌های دیگر») and by a dependent
 * field («وابسته به فیلد دیگر»), so a condition is written the same way everywhere.
 *
 * It decides nothing: the server reads the list again, refuses what is not complete, and judges every
 * condition itself. What it owns is offering only the comparisons a field can answer.
 *
 * Markup: [data-answer-conditions] with data-operators (JSON {op: label}) and data-max, holding
 * [data-conditions-value] (the input), [data-conditions-list] and [data-conditions-add].
 * A field is {key, label, dataType, compare: OPTIONS|NUMBER|TEXT|ANSWERED, options: [{value, label}],
 * severity: true when its band may be asked about (needs data-severities, JSON {value: label})}.
 */
(function (global) {
    'use strict';

    var ANSWERED = ['answered', 'notAnswered'];
    var SEVERITY = 'severity';

    /** @param field one of the offered fields; {@code severity: true} when its own band may be asked about */
    function operatorsOf(field) {
        // A box is ticked or not; «answered» would mean something else on the panel and on a tablet.
        if (field.dataType === 'checkbox') return ['in', 'notIn'];
        return operatorsFor(field.compare).concat(field.severity ? [SEVERITY] : []);
    }

    function operatorsFor(compare) {
        if (compare === 'NUMBER') return ['gt', 'gte', 'lt', 'lte'].concat(ANSWERED);
        if (compare === 'OPTIONS' || compare === 'TEXT') return ['in', 'notIn'].concat(ANSWERED);
        return ANSWERED;
    }

    /** What the operator compares with: a list of values, one number, or nothing. */
    function operandOf(op) {
        if (op === 'in' || op === 'notIn' || op === SEVERITY) return 'values';
        return ANSWERED.indexOf(op) !== -1 || !op ? null : 'value';
    }

    /** One stored condition with only what its operator uses. */
    function tidy(condition) {
        var out = { field: condition.field || '', op: condition.op || '' };
        var operand = operandOf(out.op);
        if (operand === 'values') out.values = condition.values || [];
        if (operand === 'value') out.value = condition.value === undefined ? '' : condition.value;
        return out;
    }

    function element(tag, className, text) {
        var el = document.createElement(tag);
        if (className) el.className = className;
        if (text !== undefined) el.textContent = text;
        return el;
    }

    function option(value, label, selected) {
        var el = element('option', '', label);
        el.value = value;
        el.selected = selected;
        return el;
    }

    /** @param fields () => the fields a condition may ask about, read again at every draw */
    function mount(root, fields, onChange) {
        var input = root.querySelector('[data-conditions-value]');
        var list = root.querySelector('[data-conditions-list]');
        var add = root.querySelector('[data-conditions-add]');
        var operators = JSON.parse(root.dataset.operators);
        var labels = JSON.parse(root.dataset.severities || '{}');
        var severities = Object.keys(labels).map(function (v) { return { value: v, label: labels[v] }; });
        var max = Number(root.dataset.max) || 3;
        var conditions = [];
        try {
            conditions = JSON.parse(input.value || '[]').map(tidy);
        } catch (e) { /* An unreadable list starts empty; the server refuses it by name if posted. */ }

        function store(quiet) {
            input.value = JSON.stringify(conditions.map(tidy));
            if (!quiet) {
                input.dispatchEvent(new Event('input', { bubbles: true }));
                if (onChange) onChange();
            }
        }

        function operandControl(condition, field) {
            var kind = operandOf(condition.op);
            if (!kind) return element('span', 'answer-condition-none');
            if (kind === 'value') {
                var number = element('input', 'form-control form-control-sm');
                number.type = 'text';
                number.inputMode = 'decimal';
                number.dir = 'ltr';
                number.maxLength = 30;
                number.value = condition.value;
                number.setAttribute('aria-label', 'عدد');
                number.addEventListener('input', function () { condition.value = number.value.trim(); store(); });
                return number;
            }
            var offered = condition.op === SEVERITY ? severities : field && field.compare === 'OPTIONS' ? field.options : null;
            if (offered) {
                var box = element('div', 'answer-condition-options');
                // A value that is no longer an option stays visible: hiding it would keep a condition nobody can see.
                var known = offered.map(function (o) { return o.value; });
                var gone = condition.values.filter(function (v) { return known.indexOf(v) === -1; })
                    .map(function (v) { return { value: v, label: v + ' (حذف‌شده)' }; });
                offered.concat(gone).forEach(function (o) {
                    var label = element('label', 'form-check form-check-inline');
                    var check = element('input', 'form-check-input');
                    check.type = 'checkbox';
                    check.checked = condition.values.indexOf(o.value) !== -1;
                    check.addEventListener('change', function () {
                        condition.values = condition.values.filter(function (v) { return v !== o.value; });
                        if (check.checked) condition.values.push(o.value);
                        store();
                    });
                    label.append(check, element('span', 'form-check-label', o.label));
                    box.appendChild(label);
                });
                return box;
            }
            var text = element('textarea', 'form-control form-control-sm');
            text.rows = 2;
            text.placeholder = 'هر مقدار در یک خط';
            text.value = condition.values.join('\n');
            text.setAttribute('aria-label', 'مقدارها، هر کدام در یک خط');
            text.addEventListener('input', function () {
                condition.values = text.value.split('\n').map(function (v) { return v.trim(); }).filter(Boolean);
                store();
            });
            return text;
        }

        function draw() {
            var offered = fields();
            list.textContent = '';
            conditions.forEach(function (condition, index) {
                var field = offered.find(function (f) { return f.key.toLowerCase() === condition.field.toLowerCase(); });
                var row = element('div', 'answer-condition');
                var pick = element('select', 'form-select form-select-sm');
                pick.setAttribute('aria-label', 'فیلد');
                pick.appendChild(option('', 'انتخاب فیلد…', !condition.field));
                offered.forEach(function (f) { pick.appendChild(option(f.key, f.label, f === field)); });
                if (condition.field && !field) pick.appendChild(option(condition.field, 'فیلدی که دیگر نیست: ' + condition.field, true));
                pick.addEventListener('change', function () {
                    condition.field = pick.value;
                    var now = offered.find(function (f) { return f.key === pick.value; });
                    condition.op = now ? operatorsOf(now)[0] : '';
                    condition.values = [];
                    condition.value = '';
                    store();
                    draw();
                });
                var compare = element('select', 'form-select form-select-sm');
                compare.setAttribute('aria-label', 'مقایسه');
                var allowed = field ? operatorsOf(field) : condition.op ? [condition.op] : [];
                if (condition.op && allowed.indexOf(condition.op) === -1) allowed = allowed.concat(condition.op);
                allowed.forEach(function (op) { compare.appendChild(option(op, operators[op] || op, op === condition.op)); });
                compare.addEventListener('change', function () {
                    if ((condition.op === SEVERITY) !== (compare.value === SEVERITY)) condition.values = [];
                    condition.op = compare.value;
                    condition.values = condition.values || [];
                    if (condition.value === undefined) condition.value = '';
                    store();
                    draw();
                });
                var remove = element('button', 'btn btn-sm btn-outline-danger outbound-remove');
                remove.type = 'button';
                remove.title = 'حذف شرط';
                remove.setAttribute('aria-label', 'حذف شرط');
                remove.appendChild(element('i', 'bi bi-trash'));
                remove.addEventListener('click', function () {
                    conditions.splice(index, 1);
                    store();
                    draw();
                });
                row.append(pick, compare, operandControl(condition, field), remove);
                list.appendChild(row);
            });
            add.disabled = conditions.length >= max || !offered.length;
        }

        add.addEventListener('click', function () {
            conditions.push(tidy({}));
            store();
            draw();
            var rows = list.querySelectorAll('select');
            if (rows.length) rows[rows.length - 2].focus();
        });

        draw();
        return {
            refresh: draw,
            clear: function () { conditions = []; store(true); draw(); }
        };
    }

    global.AnswerConditions = { operatorsFor: operatorsFor, operatorsOf: operatorsOf, operandOf: operandOf, tidy: tidy, mount: mount };
})(typeof window !== 'undefined' ? window : globalThis);
