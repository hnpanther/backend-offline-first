/*
 * «ارتباط با سامانه‌های دیگر»: the button form and the target form.
 *
 * What it owns, and what it does not:
 *   - it SHOWS only the settings the chosen value has (a constant has no «when empty», a supervisor
 *     list has no time format) — the hidden ones still post, because the server reads the repeated
 *     controls by position, and the server drops what the value cannot use (BodyRow);
 *   - it adds and removes questions, keys and option rows by cloning the page's own <template>;
 *   - it keeps the «پاسخ پرسش‌ها» options of every row in step with the questions being edited, so a
 *     question need not be saved before a key can send its answer;
 *   - it builds NO body and reads NO answer: both panels ask the server, which uses the same code
 *     as a real press and a real delivery. A second builder here would drift from the first.
 */
(function (global) {
    'use strict';

    /** Which settings a row's value has. `answerKind` is the question's kind for an answers.* value. */
    function controlsFor(source, type, answerKind) {
        if (!source) return [];
        if (type === 'CONST') {
            if (source === 'const:NULL') return [];
            return [source === 'const:BOOLEAN' ? 'boolean' : 'constant'];
        }
        if (type === 'TIME') return ['whenEmpty', 'timeFormat'];
        if (type === 'NUMBER') return ['whenEmpty', 'sendAs'];
        if (type === 'TEXT') return ['whenEmpty', 'sendAs', 'map'];
        if (type === 'SUPERVISORS') {
            return source === 'unit.supervisors.first' ? ['whenEmpty', 'supUnits', 'sendAs']
                : ['whenEmpty', 'supUnits', 'supCount', 'supAs', 'sendAs'];
        }
        // An answer: a date has a format, anything else may be converted.
        if (answerKind === 'DATE') return ['whenEmpty', 'timeFormat'];
        return ['whenEmpty', 'sendAs'];
    }

    /** The scalar values of a sample answer with the JSON Pointer of each; at most `limit`. */
    function flattenJson(value, limit) {
        var out = [];
        (function walk(node, pointer) {
            if (out.length >= limit) return;
            if (node !== null && typeof node === 'object') {
                Object.keys(node).forEach(function (key) {
                    walk(node[key], pointer + '/' + key.replace(/~/g, '~0').replace(/\//g, '~1'));
                });
            } else if (pointer) {
                out.push({ pointer: pointer, value: node });
            }
        })(value, '');
        return out;
    }

    /** What the questions offer a row: the sent value of each, and a choice's text. */
    function answerOptions(questions) {
        var out = [];
        questions.forEach(function (q) {
            if (!q.key) return;
            out.push({ value: 'answers.' + q.key, label: q.label || q.key, kind: q.kind });
            if (q.kind === 'CHOICE') {
                out.push({ value: 'answers.' + q.key + '.label', label: (q.label || q.key) + ' (متن گزینه)', kind: 'TEXT_OF_CHOICE' });
            }
        });
        return out;
    }

    /** The first unused q1, q2, … — a technical name nobody has to invent. */
    function nextKey(used) {
        var n = 1;
        while (used.some(function (key) { return key.toLowerCase() === 'q' + n; })) n++;
        return 'q' + n;
    }

    global.OutboundForm = { controlsFor: controlsFor, flattenJson: flattenJson, answerOptions: answerOptions, nextKey: nextKey };

    function each(root, selector, fn) {
        Array.prototype.forEach.call(root.querySelectorAll(selector), fn);
    }

    function show(element, visible) {
        element.classList.toggle('d-none', !visible);
    }

    function debounce(fn, ms) {
        var timer;
        return function () {
            clearTimeout(timer);
            timer = setTimeout(fn, ms);
        };
    }

    // ------------------------------------------------------------------ the pair editor

    function readPairs(editor) {
        return Array.prototype.map.call(editor.querySelectorAll('.outbound-pair'), function (row) {
            var inputs = row.querySelectorAll('input');
            return [inputs[0].value, inputs[1].value];
        });
    }

    function storePairs(editor) {
        editor.querySelector('[data-pairs-value]').value = JSON.stringify(readPairs(editor));
    }

    function addPair(editor, left, right) {
        var row = document.createElement('div');
        row.className = 'outbound-pair';
        [[left, editor.dataset.leftLabel, ''], [right, editor.dataset.rightLabel, editor.dataset.rightPlaceholder]].forEach(function (side, index) {
            var input = document.createElement('input');
            input.type = 'text';
            input.maxLength = 200;
            input.className = 'form-control form-control-sm';
            input.value = side[0] || '';
            input.placeholder = side[2] || '';
            input.dir = 'auto';
            input.setAttribute('aria-label', side[1]);
            row.appendChild(input);
            if (index === 0) {
                var arrow = document.createElement('i');
                arrow.className = 'bi bi-arrow-left outbound-arrow';
                arrow.setAttribute('aria-hidden', 'true');
                row.appendChild(arrow);
            }
        });
        var remove = document.createElement('button');
        remove.type = 'button';
        remove.className = 'btn btn-sm btn-outline-secondary outbound-remove';
        remove.setAttribute('data-pair-remove', '');
        remove.setAttribute('aria-label', 'حذف');
        remove.title = 'حذف';
        var icon = document.createElement('i');
        icon.className = 'bi bi-x-lg';
        icon.setAttribute('aria-hidden', 'true');
        remove.appendChild(icon);
        row.appendChild(remove);
        editor.querySelector('[data-pairs-list]').appendChild(row);
        return row;
    }

    function initPairs(editor) {
        var stored = [];
        try {
            stored = JSON.parse(editor.querySelector('[data-pairs-value]').value || '[]');
        } catch (e) { /* An unreadable list starts empty; the server refuses it by name if posted. */ }
        stored.forEach(function (pair) { addPair(editor, pair[0], pair[1]); });
    }

    // ------------------------------------------------------------------ the button form

    function initActionForm(page) {
        var form = page.querySelector('[data-outbound-form]');
        var questions = form.querySelector('[data-questions]');
        var rows = form.querySelector('[data-rows]');
        var editable = !form.querySelector('fieldset').disabled;

        function questionList() {
            return Array.prototype.map.call(questions.querySelectorAll('[data-question]'), function (q) {
                return {
                    key: q.querySelector('[data-question-key]').value.trim(),
                    label: q.querySelector('[name="qLabel"]').value.trim(),
                    kind: q.querySelector('[data-question-kind]').value
                };
            });
        }

        function markChanged() {
            var marker = form.querySelector('[data-structure-changed]');
            marker.value = '1';
            marker.dispatchEvent(new Event('input', { bubbles: true }));
        }

        function syncQuestion(q) {
            var kind = q.querySelector('[data-question-kind]').value;
            each(q, '[data-show-for]', function (part) {
                show(part, part.dataset.showFor.split(' ').indexOf(kind) !== -1);
            });
            var editor = q.querySelector('[data-pairs]');
            if (kind === 'CHOICE' && editable && !editor.querySelector('.outbound-pair')) {
                addPair(editor, '', '');
                addPair(editor, '', '');
            }
        }

        function syncRow(row) {
            var select = row.querySelector('[data-row-source]');
            var option = select.selectedOptions[0];
            var controls = controlsFor(select.value, option && option.dataset.type, option && option.dataset.kind);
            if (row.querySelector('[name="rowSupAs"]').value === 'OBJECTS' && controls.indexOf('supAs') !== -1) {
                controls = controls.filter(function (c) { return c !== 'sendAs'; });
            }
            each(row, '[data-control]', function (control) {
                show(control, controls.indexOf(control.dataset.control) !== -1);
            });
            show(row.querySelector('.outbound-row-extra'),
                controls.some(function (c) { return ['constant', 'boolean', 'whenEmpty'].indexOf(c) === -1; }));
            var constant = row.querySelector('[name="rowConstant"]');
            var flag = row.querySelector('[data-row-boolean]');
            if (select.value === 'const:BOOLEAN') constant.value = flag.value;
            constant.inputMode = select.value === 'const:NUMBER' ? 'decimal' : 'text';
            show(row.querySelector('[data-map-known]'), !!known(select.value));
            var count = readPairs(row.querySelector('[data-pairs]')).filter(function (p) { return p[0] || p[1]; }).length;
            row.querySelector('[data-map-count]').textContent = count ? '(' + count + ' مقدار)' : '';
        }

        function known(field) {
            var holder = Array.prototype.find.call(page.querySelectorAll('[data-known-field]'), function (el) {
                return el.dataset.knownField === field;
            });
            return holder ? JSON.parse(holder.dataset.knownValues) : null;
        }

        /** Rebuilds each row's answers group; `renamed` carries a row across a technical-name change. */
        function syncAnswers(renamed) {
            var options = answerOptions(questionList());
            each(rows, '[data-row]', function (row) {
                var select = row.querySelector('[data-row-source]');
                var group = select.querySelector('[data-answers-group]');
                var wanted = select.value;
                // Taken from the markup once: a refused save may name a question that is not there.
                if (!wanted && select.dataset.selected) wanted = select.dataset.selected;
                delete select.dataset.selected;
                if (renamed) {
                    if (wanted === 'answers.' + renamed.from) wanted = 'answers.' + renamed.to;
                    if (wanted === 'answers.' + renamed.from + '.label') wanted = 'answers.' + renamed.to + '.label';
                }
                group.textContent = '';
                options.forEach(function (o) {
                    var option = document.createElement('option');
                    option.value = o.value;
                    option.textContent = o.label;
                    option.dataset.type = 'ANSWER';
                    option.dataset.kind = o.kind;
                    group.appendChild(option);
                });
                if (wanted.indexOf('answers.') === 0 && !options.some(function (o) { return o.value === wanted; })) {
                    // Its question is gone. Said on the row, and still refused by the server if saved.
                    var missing = document.createElement('option');
                    missing.value = wanted;
                    missing.textContent = 'پرسش حذف‌شده: ' + wanted.substring('answers.'.length);
                    missing.dataset.type = 'ANSWER';
                    group.appendChild(missing);
                }
                show(group, group.children.length > 0);
                select.value = wanted;
                syncRow(row);
            });
        }

        function syncLimits() {
            form.querySelector('[data-add-question]').disabled =
                questions.querySelectorAll('[data-question]').length >= Number(form.dataset.maxQuestions);
            form.querySelector('[data-add-row]').disabled =
                rows.querySelectorAll('[data-row]').length >= Number(form.dataset.maxRows);
        }

        function syncShape() {
            var shape = form.querySelector('[name="bodyShape"]:checked').value;
            show(form.querySelector('[data-mapping]'), shape !== 'STANDARD');
            show(form.querySelector('[data-standard-only]'), shape === 'STANDARD');
            show(form.querySelector('[data-mapped-only]'), shape === 'MAPPED');
            show(form.querySelector('[data-both-only]'), shape === 'BOTH');
            if (editable && shape !== 'STANDARD' && !rows.querySelector('[data-row]')) addRow();
        }

        function clone(name, into) {
            var item = page.querySelector(name).content.firstElementChild.cloneNode(true);
            into.appendChild(item);
            each(item, '[data-pairs]', initPairs);
            return item;
        }

        function addRow() {
            var row = clone('[data-row-template]', rows);
            syncAnswers();
            syncLimits();
            return row;
        }

        function addQuestion() {
            var key = nextKey(questionList().map(function (q) { return q.key; }));
            var q = clone('[data-question-template]', questions);
            var input = q.querySelector('[data-question-key]');
            input.value = input.dataset.previous = key;
            syncQuestion(q);
            syncAnswers();
            syncLimits();
            return q;
        }

        // ---- the live preview: the server builds it, the latest answer wins

        var body = form.querySelector('[data-draft-body]');
        var message = form.querySelector('[data-preview-message]');
        var draftTurn = 0;
        var lastDraft = null;
        var envelope = form.querySelector('[data-preview-envelope]');
        /** BOTH: the keys being written, and the standard envelope around them only when asked for. */
        function drawDraft() {
            show(envelope.parentElement, !!(lastDraft && lastDraft.ownKeys));
            if (lastDraft) body.textContent = lastDraft.ownKeys && !envelope.checked ? lastDraft.ownKeys : lastDraft.body;
        }
        envelope.addEventListener('change', drawDraft);
        async function preview() {
            var turn = ++draftTurn;
            var text = '';
            var draft = null;
            try {
                var result = await global.AppCsrf.postJson(form.dataset.draftUrl, { body: new URLSearchParams(new FormData(form)) });
                draft = result.draft;
                text = result.error || '';
            } catch (e) {
                text = e.message;
            }
            if (turn !== draftTurn) return;
            if (draft) {
                lastDraft = draft;
                drawDraft();
                if (draft.missingRequired.length) {
                    text = 'روی نیاز ' + draft.needId + ' ارسال نمی‌شود، چون این مقدار الزامی خالی است: ' + draft.missingRequired.join('، ');
                } else {
                    text = draft.note || '';
                }
            }
            body.classList.toggle('is-stale', !draft);
            message.textContent = text;
            show(message, !!text);
        }
        var previewSoon = debounce(preview, 450);

        // ---- trying a sample answer

        var trial = form.querySelector('[data-trial]');
        var trialResult = form.querySelector('[data-trial-result]');
        var trialTurn = 0;
        var pointers = [['ansExternalId', 'شمارهٔ درخواست'], ['ansUrl', 'پیوند'], ['ansMessage', 'پیام'], ['ansSuccessPointer', 'شرط موفقیت']];

        function drawTrialFields() {
            var list = form.querySelector('[data-trial-fields]');
            list.textContent = '';
            var sample;
            try {
                sample = JSON.parse(form.elements.trialBody.value);
            } catch (e) {
                return;
            }
            flattenJson(sample, 40).forEach(function (field) {
                var line = document.createElement('div');
                line.className = 'outbound-trial-field';
                var text = document.createElement('code');
                text.dir = 'ltr';
                text.textContent = field.pointer + ' = ' + JSON.stringify(field.value);
                var pick = document.createElement('select');
                pick.className = 'form-select form-select-sm';
                pick.setAttribute('aria-label', field.pointer + ' چیست؟');
                [['', 'این چیست؟']].concat(pointers).forEach(function (p) {
                    var option = document.createElement('option');
                    option.value = p[0];
                    option.textContent = p[1];
                    option.selected = !!p[0] && form.elements[p[0]].value.trim() === field.pointer;
                    pick.appendChild(option);
                });
                pick.addEventListener('change', function () {
                    pointers.forEach(function (p) {
                        if (p[0] !== pick.value && form.elements[p[0]].value.trim() === field.pointer) setAnswer(p[0], '');
                    });
                    if (pick.value) setAnswer(pick.value, field.pointer);
                    if (pick.value === 'ansSuccessPointer') setAnswer('ansSuccessEquals', JSON.stringify(field.value));
                    drawTrialFields();
                    trySoon();
                });
                line.appendChild(text);
                line.appendChild(pick);
                list.appendChild(line);
            });
        }

        function setAnswer(name, value) {
            var input = form.elements[name];
            input.value = value;
            input.dispatchEvent(new Event('change', { bubbles: true }));
        }

        async function tryAnswer() {
            var turn = ++trialTurn;
            show(form.querySelector('[data-trial-header]'), !!form.elements.ansExternalIdHeader.value.trim());
            if (!form.elements.trialBody.value.trim() && !form.elements.trialHeader.value.trim()) {
                show(trialResult, false);
                return;
            }
            var data = new URLSearchParams();
            ['ansExternalId', 'ansUrl', 'ansMessage', 'ansSuccessPointer', 'ansSuccessEquals', 'ansExternalIdHeader',
                'answerMaxBytes', 'trialStatus', 'trialBody', 'trialHeader'].forEach(function (name) {
                data.append(name, form.elements[name].value);
            });
            var result;
            try {
                result = await global.AppCsrf.postJson(form.dataset.trialUrl, { body: data });
            } catch (e) {
                result = { error: e.message };
            }
            if (turn !== trialTurn) return;
            trialResult.textContent = '';
            if (result.error) {
                trialResult.textContent = result.error;
            } else {
                var badge = document.createElement('span');
                badge.className = 'badge me-2 ' + result.trial.badge;
                badge.textContent = result.trial.state;
                trialResult.appendChild(badge);
                trialResult.appendChild(document.createTextNode(result.trial.explanation));
                [['شماره', result.trial.externalId], ['پیوند', result.trial.url], ['پیام', result.trial.message]].forEach(function (part) {
                    if (!part[1]) return;
                    var line = document.createElement('div');
                    var value = document.createElement('bdi');
                    value.textContent = part[1];
                    line.append(part[0] + ': ', value);
                    trialResult.appendChild(line);
                });
            }
            show(trialResult, true);
        }
        var trySoon = debounce(tryAnswer, 450);

        // ---- events, delegated so a cloned item needs no binding of its own

        function changed(event) {
            var target = event.target;
            var editor = target.closest('[data-pairs]');
            if (editor) storePairs(editor);
            var question = target.closest('[data-question]');
            if (question) {
                var key = question.querySelector('[data-question-key]');
                var renamed = null;
                if (target === key && key.value.trim() && key.dataset.previous !== key.value.trim()) {
                    renamed = { from: key.dataset.previous, to: key.value.trim() };
                    key.dataset.previous = key.value.trim();
                }
                syncQuestion(question);
                if (!editor && !(target === key && !key.value.trim())) syncAnswers(renamed);
            }
            var row = target.closest('[data-row]');
            if (row) syncRow(row);
            if (target.name === 'bodyShape') syncShape();
            if (target.closest('[data-trial]') || (target.name || '').indexOf('ans') === 0 || target.name === 'answerMaxBytes') {
                if (target.name === 'trialBody') drawTrialFields();
                trySoon();
            } else if (target.closest('[data-question], [data-row], [data-preview-need]')
                || ['bodyShape', 'standardAt', 'label'].indexOf(target.name) !== -1) {
                if (editable) previewSoon();
            }
        }
        form.addEventListener('input', changed);
        form.addEventListener('change', changed);

        form.addEventListener('click', function (event) {
            var button = event.target.closest('button');
            if (!button || button.type !== 'button') return;
            var focus = null;
            if (button.matches('[data-add-question]')) {
                focus = addQuestion().querySelector('[name="qLabel"]');
            } else if (button.matches('[data-add-row]')) {
                focus = addRow().querySelector('[name="rowPath"]');
            } else if (button.matches('[data-remove]')) {
                button.closest('.outbound-item').remove();
                syncAnswers();
                syncLimits();
            } else if (button.matches('[data-pairs-add]')) {
                focus = addPair(button.closest('[data-pairs]'), '', '').querySelector('input');
                storePairs(button.closest('[data-pairs]'));
            } else if (button.matches('[data-pair-remove]')) {
                var editor = button.closest('[data-pairs]');
                button.closest('.outbound-pair').remove();
                storePairs(editor);
            } else if (button.matches('[data-map-known]')) {
                var row = button.closest('[data-row]');
                var pairs = row.querySelector('[data-pairs]');
                var have = readPairs(pairs).map(function (p) { return p[0].trim(); });
                known(row.querySelector('[data-row-source]').value).forEach(function (value) {
                    if (have.indexOf(value) === -1) addPair(pairs, value, '');
                });
                storePairs(pairs);
            } else {
                return;
            }
            if (focus) focus.focus();
            each(rows, '[data-row]', syncRow);
            markChanged();
            previewSoon();
        });

        // Enter in an option box adds the next option; it does not save a half-written form.
        form.addEventListener('keydown', function (event) {
            if (event.key !== 'Enter' || !event.target.closest('.outbound-pair')) return;
            event.preventDefault();
            event.target.closest('[data-pairs]').querySelector('[data-pairs-add]').click();
        });

        each(form, '[data-pairs]', initPairs);
        each(questions, '[data-question]', function (q) {
            var key = q.querySelector('[data-question-key]');
            key.dataset.previous = key.value.trim();
            syncQuestion(q);
        });
        syncAnswers();
        each(rows, '[data-row]', function (row) {
            // A map in use is shown open: it changes what is sent.
            if (readPairs(row.querySelector('[data-pairs]')).length) row.querySelector('[data-row-map]').open = true;
        });
        syncShape();
        syncLimits();
        show(form.querySelector('[data-trial-header]'), !!form.elements.ansExternalIdHeader.value.trim());
        if (editable) preview();
        else show(form.querySelector('[data-draft-body]').closest('.outbound-panel'), false);
        if (!editable) show(trial, false);
    }

    // ------------------------------------------------------------------ the target form

    /** Shows the credential boxes its kind has. What a hidden one posts, the server ignores. */
    function initTargetForm(form) {
        var kind = form.querySelector('[name="authKind"]');
        function sync() {
            each(form, '[data-auth-for]', function (part) {
                show(part, part.dataset.authFor.split(' ').indexOf(kind.value) !== -1);
            });
        }
        kind.addEventListener('change', sync);
        sync();
    }

    if (global.document) {
        document.addEventListener('DOMContentLoaded', function () {
            each(document, '[data-outbound-action-form]', initActionForm);
            each(document, '[data-target-form]', initTargetForm);
        });
    }
})(typeof window !== 'undefined' ? window : globalThis);
