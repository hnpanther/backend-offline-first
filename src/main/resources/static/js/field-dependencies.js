/*
 * Fields that wait for another answer while a panel page is being filled (roadmap §84): shown,
 * opened or made required the moment the condition holds.
 *
 * The server decides again on every save and removes the answer of a field that was not asked, so
 * nothing here is a boundary. The rule is `domain/FieldDependencies` (and the tablet's
 * `utils/fieldDependencies.ts`); the three are held together by `field-rule-vectors.json`, which
 * `field-dependencies.test.cjs` runs through this file.
 *
 * Markup: [data-dependent-fields] holds the fields' rules (FieldValidationViewHelper.dependencyRules;
 * empty when no field waits for another, and then nothing here runs) and may hold
 * [data-dependency-fixed], the answers of fields the page does not show. Inside it every field sits in
 * [data-field-cell="key"] around its .fill-field-control[data-answer], with [data-required-mark].
 */
(function (global) {
    'use strict';

    var DECIMAL = /^[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]{1,3})?$/;
    var OPTION_OPS = ['in', 'notIn'];
    var NUMBER_OPS = ['gt', 'gte', 'lt', 'lte'];
    var OPS = OPTION_OPS.concat(NUMBER_OPS, ['answered', 'notAnswered', 'severity']);

    // ------------------------------------------------------------------ the rule

    function lower(key) { return String(key === undefined || key === null ? '' : key).trim().toLowerCase(); }

    function number(value) {
        if (typeof value === 'number') return Number.isFinite(value) ? value : null;
        var text = value === undefined || value === null ? '' : String(value).trim();
        if (text.length > 60 || !DECIMAL.test(text)) return null;
        var parsed = Number(text);
        return Number.isFinite(parsed) ? parsed : null;
    }

    /** A reference-list answer is asked about by its codes, a unit by its id; every other answer as it is. */
    function readable(value) {
        if (!value || typeof value !== 'object') return value;
        if (value.type === 'unit') return String(value.unitId);
        var items = Array.isArray(value) ? value : [value];
        var codes = items.map(function (i) { return i && typeof i === 'object' ? i.code : undefined; }).filter(Boolean);
        return codes.length ? codes : value;
    }

    function isAnswered(value) {
        if (value === undefined || value === null) return false;
        if (typeof value === 'string') return value.trim() !== '';
        if (Array.isArray(value)) return value.length > 0;
        if (typeof value === 'object') return Array.isArray(value.ids) ? value.ids.length > 0 : Object.keys(value).length > 0;
        return true;
    }

    function texts(value) {
        return (Array.isArray(value) ? value : [value]).filter(function (v) { return v !== undefined && v !== null; })
            .map(function (v) { return String(v).trim(); }).filter(Boolean);
    }

    function holds(condition, answer) {
        var answered = isAnswered(answer);
        if (condition.op === 'answered') return answered;
        if (condition.op === 'notAnswered') return !answered;
        if (!answered) return false;
        if (OPTION_OPS.indexOf(condition.op) !== -1) {
            var wanted = texts(condition.values || []);
            if (!wanted.length) return false;
            var any = texts(readable(answer)).some(function (v) { return wanted.indexOf(v) !== -1; });
            return condition.op === 'in' ? any : !any;
        }
        var actual = number(answer);
        var bound = number(condition.value);
        if (actual === null || bound === null) return false;
        return condition.op === 'gt' ? actual > bound : condition.op === 'gte' ? actual >= bound
            : condition.op === 'lt' ? actual < bound : condition.op === 'lte' && actual <= bound;
    }

    function range(source) {
        var out = { min: number(source && source.min), max: number(source && source.max) };
        return out.min === null && out.max === null ? null : out;
    }

    function outside(limits, value) {
        return !!limits && ((limits.min !== null && value < limits.min) || (limits.max !== null && value > limits.max));
    }

    /** The answer's own band: OK, WARNING or DANGER, with the band's state conditions. */
    function severity(field, answer, siblings) {
        var bands = field.validation || {};
        var gates = (Array.isArray(bands.conditions) ? bands.conditions : []).filter(function (c) { return c && Object.keys(c).length; });
        if (gates.length) {
            var held = gates.find(function (c) {
                return c.when && c.when.field && c.when.op !== 'severity' && holds(c.when, siblings(c.when.field));
            });
            if (!held) return 'OK';
            if (['warning', 'danger', 'warningOptions', 'dangerOptions'].some(function (k) { return k in held; })) bands = held;
        }
        if (field.dataType === 'number') {
            var value = number(answer);
            if (value === null) return 'OK';
            if (outside(range(bands.danger), value)) return 'DANGER';
            return outside(range(bands.warning) || (gates.length && bands !== field.validation ? null : range(bands)), value) ? 'WARNING' : 'OK';
        }
        if (field.dataType !== 'select' && field.dataType !== 'multiselect') return 'OK';
        var chosen = texts(answer);
        var names = function (list) { var known = texts(list || []); return chosen.some(function (v) { return known.indexOf(v) !== -1; }); };
        return names(bands.dangerOptions) ? 'DANGER' : names(bands.warningOptions) ? 'WARNING' : 'OK';
    }

    /** The stored condition, or null when there is none or it cannot be read: the field is then always asked. */
    function dependencyOf(field) {
        var raw = field.validation && field.validation.dependsOn;
        if (!raw || ['SHOW', 'ENABLE', 'REQUIRE'].indexOf(raw.effect) === -1 || !Array.isArray(raw.when) || !raw.when.length) return null;
        return raw.when.every(function (c) { return c && lower(c.field) && OPS.indexOf(c.op) !== -1; }) ? raw : null;
    }

    /** @returns {{asked: function(string): boolean, required: function(string): boolean}} */
    function evaluate(fields, answers) {
        var byKey = {};
        var given = {};
        var asked = {};
        fields.forEach(function (f) { if (!byKey[lower(f.key)]) byKey[lower(f.key)] = f; });
        Object.keys(answers || {}).forEach(function (k) { if (!(lower(k) in given)) given[lower(k)] = answers[k]; });

        function visible(name) {
            var key = lower(name);
            return !byKey[key] || isAsked(key) ? given[key] : undefined;
        }

        function met(dependency) {
            var test = function (condition) {
                var source = byKey[lower(condition.field)];
                var answer = visible(condition.field);
                if (condition.op === 'severity') {
                    return isAnswered(answer) && (condition.values || []).indexOf(severity(source, answer, visible)) !== -1;
                }
                // A box that is asked and not ticked is «خیر».
                if (answer === undefined || answer === null) {
                    if (source.dataType === 'checkbox' && OPTION_OPS.indexOf(condition.op) !== -1 && isAsked(lower(condition.field))) answer = false;
                }
                return holds(condition, answer);
            };
            return dependency.match === 'ANY' ? dependency.when.some(test) : dependency.when.every(test);
        }

        /** An asset may leave a parameter of its class out; what waited for it is then simply asked. */
        function applies(dependency) {
            return dependency.when.every(function (c) { return !!byKey[lower(c.field)]; });
        }

        function isAsked(key) {
            if (key in asked) return asked[key];
            asked[key] = true;
            var dependency = byKey[key] && dependencyOf(byKey[key]);
            asked[key] = !dependency || dependency.effect === 'REQUIRE' || !applies(dependency) || met(dependency);
            return asked[key];
        }

        return {
            asked: function (key) { return isAsked(lower(key)); },
            required: function (key) {
                var field = byKey[lower(key)];
                if (!field || !isAsked(lower(key))) return false;
                var dependency = dependencyOf(field);
                return !!field.required
                    || (!!dependency && dependency.effect === 'REQUIRE' && applies(dependency) && met(dependency));
            }
        };
    }

    // ------------------------------------------------------------------ the page

    /** What the controls of one field hold now, as the server will read them from the post. */
    function answerOf(control) {
        var name = control.dataset.answer;
        var values = [];
        var ticked = null;
        control.querySelectorAll('input[name], select[name], textarea[name]').forEach(function (el) {
            if (el.name.indexOf(name) !== 0) return;
            if (el.type === 'checkbox') {
                ticked = ticked || el.checked;
            } else if (el.type === 'radio') {
                if (el.checked) values.push(el.value);
            } else if (el.tagName === 'SELECT' && el.multiple) {
                Array.from(el.selectedOptions).forEach(function (o) { values.push(o.value); });
            } else if (el.value.trim()) {
                values.push(el.value);
            }
        });
        if (ticked !== null && values.every(function (v) { return v === 'false'; })) return ticked;
        return values.length > 1 ? values : values[0];
    }

    function mountScope(scope) {
        var fields = JSON.parse(scope.dataset.dependentFields || '[]');
        if (!fields.length || scope.dataset.dependencyReady) return;
        scope.dataset.dependencyReady = 'true';
        var fixed = JSON.parse(scope.dataset.dependencyFixed || '{}');
        var cells = {};
        scope.querySelectorAll('[data-field-cell]').forEach(function (cell) { cells[cell.dataset.fieldCell] = cell; });
        var notice = document.createElement('p');
        notice.className = 'fill-dependency-notice d-none';
        notice.setAttribute('aria-live', 'polite');
        scope.appendChild(notice);

        function refresh() {
            var answers = Object.assign({}, fixed);
            fields.forEach(function (f) {
                var control = cells[f.key] && cells[f.key].querySelector('.fill-field-control');
                if (control) answers[f.key] = answerOf(control);
            });
            var state = evaluate(fields, answers);
            var dropped = [];
            fields.forEach(function (f) {
                var cell = cells[f.key];
                var dependency = dependencyOf(f);
                if (!cell || !dependency) return;
                var asked = state.asked(f.key);
                var control = cell.querySelector('.fill-field-control');
                if (dependency.effect === 'ENABLE') {
                    cell.classList.toggle('is-waiting', !asked);
                    // inert, not disabled: a disabled control is not posted, and its answer would then look untouched.
                    if (control) control.inert = !asked;
                    var reason = cell.querySelector('.fill-dependency-reason');
                    if (!reason) {
                        reason = document.createElement('p');
                        reason.className = 'fill-dependency-reason';
                        reason.textContent = f.reason || '';
                        cell.appendChild(reason);
                    }
                    reason.classList.toggle('d-none', asked);
                } else if (dependency.effect === 'SHOW') {
                    cell.classList.toggle('d-none', !asked);
                }
                var mark = cell.querySelector('[data-required-mark]');
                if (mark) mark.classList.toggle('d-none', !state.required(f.key));
                if (!asked && f.dataType !== 'calculated' && isAnswered(answers[f.key]) && answers[f.key] !== false) dropped.push('«' + f.label + '»');
            });
            var text = dropped.length ? 'پاسخ ' + dropped.join('، ') + ' با ذخیره حذف می‌شود، چون شرط پرسیده‌شدنش برقرار نیست.' : '';
            if (notice.textContent !== text) notice.textContent = text;
            notice.classList.toggle('d-none', !text);
        }

        var waiting = false;
        function soon() {
            if (waiting) return;
            waiting = true;
            requestAnimationFrame(function () { waiting = false; refresh(); });
        }
        scope.addEventListener('input', refresh);
        scope.addEventListener('change', refresh);
        // A chip of a reference list or a file appears and goes without an event of its own.
        new MutationObserver(soon).observe(scope, { childList: true, subtree: true });
        refresh();
    }

    /** Empties the plain controls of fields that were not asked, after the server stored the page without them. */
    function forgetUnasked(root) {
        root.querySelectorAll('[data-field-cell].d-none, [data-field-cell].is-waiting').forEach(function (cell) {
            cell.querySelectorAll('.fill-field').forEach(function (el) {
                if (el.type === 'checkbox') el.checked = false;
                else if (el.tagName === 'SELECT') Array.from(el.options).forEach(function (o) { o.selected = false; });
                else if (el.type !== 'file') el.value = '';
            });
        });
        root.querySelectorAll('[data-dependent-fields]').forEach(function (scope) {
            scope.dispatchEvent(new Event('change'));
        });
    }

    function mount(root) {
        if (root.matches && root.matches('[data-dependent-fields]')) mountScope(root);
        root.querySelectorAll('[data-dependent-fields]').forEach(mountScope);
    }

    global.FieldDependencies = { evaluate: evaluate, mount: mount, forgetUnasked: forgetUnasked };
    if (typeof document !== 'undefined') {
        document.addEventListener('DOMContentLoaded', function () { mount(document); });
    }
})(typeof window !== 'undefined' ? window : globalThis);
