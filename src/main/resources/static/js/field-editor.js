/*
 * The shared behaviour of a field editor: the three blocks that appear only for certain data
 * types, the option-severity table that follows the vocabulary, and the min/max sanity check.
 *
 * Extracted from field-definitions.html when a SECOND editor appeared — the round-level
 * questions on a log-sheet template. Two copies of this would drift the first time either was
 * fixed, which is the failure FieldDataTypes exists to prevent on the server side: that class
 * was written because the create and edit modals each carried their own hardcoded type list,
 * and the edit one silently retyped every image field it touched.
 *
 * Everything here is selector-driven and scoped to a form, so a page using it needs no
 * configuration: include the script, give the type <select> `.data-type-select`, and reuse
 * `fragments/field-validation-blocks`.
 */
document.querySelectorAll('.data-type-select').forEach(sel => {
    const toggle = () => {
        const form = sel.closest('form');
        form?.querySelector('.datetime-bounds-block')?.classList.toggle('d-none', sel.value !== 'datetime');
        form?.querySelector('.lookup-parent-block')?.classList.toggle('d-none', !['lookup', 'lookupmulti'].includes(sel.value));
        const showSelect = sel.value === 'select' || sel.value === 'multiselect';
        form?.querySelector('.select-options-block')
            ?.classList.toggle('d-none', !showSelect);
        // A calculated field (roadmap §64) is judged on the same bands as a number, but nothing
        // is typed into it: no entry limit and no rate limit, so those parts stay hidden.
        form?.querySelector('.number-validation-block')
            ?.classList.toggle('d-none', sel.value !== 'number' && sel.value !== 'calculated');
        form?.querySelectorAll('.number-only-block')
            .forEach(part => part.classList.toggle('d-none', sel.value === 'calculated'));
        form?.querySelector('.calculation-block')
            ?.classList.toggle('d-none', sel.value !== 'calculated');
        // The severity table belongs to the same two types as the vocabulary itself.
        form?.querySelector('.option-severity-block')
            ?.classList.toggle('d-none', !showSelect);
        // Scan-fill is for the two types a label can resolve to. A select has a vocabulary and
        // a checkbox has two states; neither is something you read off a nameplate.
        const scannable = sel.value === 'text' || sel.value === 'number'
            || sel.value === 'lookup' || sel.value === 'lookupmulti' || sel.value === 'asset';
        form?.querySelector('.scan-fill-block')
            ?.classList.toggle('d-none', !scannable);
        form?.querySelector('.lookup-capture-block')
            ?.classList.toggle('d-none', sel.value !== 'lookup' && sel.value !== 'lookupmulti');
        form?.querySelector('.unit-choices-block')
            ?.classList.toggle('d-none', sel.value !== 'unit');
        const assetBlock = form?.querySelector('.asset-capture-block');
        if (assetBlock) {
            assetBlock.classList.toggle('d-none', sel.value !== 'asset');
            syncAssetOffline(assetBlock);
        }
        // What a signature vouches for (roadmap §32). A hidden select still posts its value, and
        // that is harmless here: the server reads signatureScope for signature fields only.
        form?.querySelector('.signature-options-block')
            ?.classList.toggle('d-none', sel.value !== 'signature');
        // Which reference list a lookup field draws from (roadmap §31 Phase 2). A hidden select
        // still posts; the server reads it for the two lookup types only.
        form?.querySelector('.lookup-list-block')
            ?.classList.toggle('d-none', sel.value !== 'lookup' && sel.value !== 'lookupmulti');
        form?.querySelector('.line-group-block')
            ?.classList.toggle('d-none', sel.value !== 'lines');
        // A state condition belongs to the types that have a threshold to gate. Hiding is not
        // enough: a hidden <select> still posts its value, and the server REFUSES a condition on
        // a text field — so retyping a gated number to text would fail the save with a message
        // about a control the administrator can no longer see. Clear it, as the scan sources are
        // cleared below and for the same reason.
        const gateBlock = form?.querySelector('.state-condition-block');
        if (gateBlock) {
            const gated = sel.value === 'number' || showSelect;
            gateBlock.classList.toggle('d-none', !gated);
            if (!gated) clearGate(gateBlock);
        }
    };
    sel.addEventListener('change', toggle);
    toggle();
});

/*
 * A state condition: its own switch, and an operand that two operators do not have.
 *
 * `clearGate` empties the three inputs rather than only hiding them. Everything in this form is
 * posted whether it is visible or not, and the gate is the one control where a stale value is
 * not merely untidy: a condition that cannot be satisfied SUPPRESSES the field, so a leftover
 * gate turns a danger band into a parameter nothing judges — silently, and only for the fields
 * somebody edited.
 */
function clearGate(block) {
    const field = block.querySelector('.gate-field-select');
    if (field) field.value = '';
    const operand = block.querySelector('.gate-operand-input');
    if (operand) operand.value = '';
}

document.querySelectorAll('.state-condition-block').forEach(block => {
    const toggleInput = block.querySelector('.gate-enabled-toggle');
    const row = block.querySelector('.gate-row');
    const op = block.querySelector('.gate-op-select');
    const operandCell = block.querySelector('.gate-operand-cell');
    if (!toggleInput || !row) return;

    // `answered` / `notAnswered` ask only whether the sibling was filled in, so the operand box
    // is not merely irrelevant for them — leaving it visible invites a value the server ignores,
    // which reads as the rule having been accepted with that value in it.
    const syncOperand = () => {
        if (!op || !operandCell) return;
        const none = op.value === 'answered' || op.value === 'notAnswered';
        operandCell.classList.toggle('d-none', none);
    };

    const sync = () => {
        const on = toggleInput.checked;
        row.classList.toggle('d-none', !on);
        if (!on) clearGate(block);
        syncOperand();
    };

    toggleInput.addEventListener('change', sync);
    op?.addEventListener('change', syncOperand);
    sync();
});

/*
 * The scan sources follow their own switch.
 *
 * Unchecking the switch must also CLEAR the sources, not merely hide them: a hidden checked box
 * still posts its value, and the server would store a scan rule the administrator just turned
 * off. Same reason the custom-sheet form clears its asset chips when «بدون دارایی» is ticked.
 */
document.querySelectorAll('.scan-enabled-toggle').forEach(toggleInput => {
    const block = toggleInput.closest('.scan-fill-block');
    const row = block?.querySelector('.scan-sources-row');
    if (!row) return;

    const sync = () => {
        const on = toggleInput.checked;
        row.classList.toggle('d-none', !on);
        if (!on) {
            block.querySelectorAll('.scan-source-check').forEach(c => { c.checked = false; });
        }
    };
    toggleInput.addEventListener('change', sync);
    sync();
});

function syncAssetOffline(block) {
    const offline = block.querySelector('input[name="assetCapture"][value="OFFLINE"]');
    const options = block.querySelector('.asset-offline-options');
    if (!options) return;
    options.classList.toggle('d-none', !(offline && offline.checked));
}

document.querySelectorAll('.asset-capture-block').forEach(block => {
    block.querySelectorAll('.asset-capture-choice').forEach(choice => {
        choice.addEventListener('change', () => syncAssetOffline(block));
    });
    syncAssetOffline(block);
});

/*
 * The severity table follows the vocabulary.
 *
 * The SERVER renders it for a field that already has options, with the right radio
 * checked — that is the first paint and it must not be rebuilt on load (AGENTS.md #126).
 * This only reacts to the administrator editing the textarea: rows are rebuilt from the
 * text, a severity is KEPT for an option that is still there (matched by its exact text)
 * and dropped for one that is gone, so a deleted option cannot leave a rule behind.
 *
 * `warningOptions` / `dangerOptions` are what the server reads; the radios are display.
 * They are newline-joined because a comma separates options and so cannot occur inside
 * one. `FieldValidationSupport.build` narrows both lists to the vocabulary again on the
 * server, so a stale value here can never be stored.
 */
document.querySelectorAll('.option-severity-block').forEach(block => {
    const form = block.closest('form');
    const textarea = form?.querySelector('.select-options-block textarea[name="selectOptions"]');
    const body = block.querySelector('.option-severity-rows');
    const empty = block.querySelector('.option-severity-empty');
    const warnInput = block.querySelector('.warning-options-input');
    const dangerInput = block.querySelector('.danger-options-input');
    if (!textarea || !body || !warnInput || !dangerInput) return;

    const parse = text => {
        const seen = [];
        text.split(/[,\n،]/).forEach(part => {
            const t = part.trim();
            if (t && seen.indexOf(t) === -1) seen.push(t);
        });
        return seen;
    };

    const readSeverities = () => {
        const map = {};
        body.querySelectorAll('.opt-sev:checked').forEach(radio => {
            map[radio.getAttribute('data-option')] = radio.value;
        });
        return map;
    };

    const writeHidden = () => {
        const map = readSeverities();
        const warn = [], danger = [];
        Object.keys(map).forEach(opt => {
            if (map[opt] === 'warning') warn.push(opt);
            else if (map[opt] === 'danger') danger.push(opt);
        });
        warnInput.value = warn.join('\n');
        dangerInput.value = danger.join('\n');
    };

    const rebuild = () => {
        const previous = readSeverities();
        const options = parse(textarea.value);
        body.innerHTML = '';
        options.forEach((opt, index) => {
            const severity = previous[opt] || 'ok';
            const tr = document.createElement('tr');
            const name = document.createElement('td');
            const code = document.createElement('code');
            code.textContent = opt;
            name.appendChild(code);
            tr.appendChild(name);
            ['ok', 'warning', 'danger'].forEach(level => {
                const td = document.createElement('td');
                td.className = 'text-center';
                const radio = document.createElement('input');
                radio.type = 'radio';
                radio.className = 'form-check-input opt-sev';
                radio.name = 'optSev_' + index;
                radio.value = level;
                radio.setAttribute('data-option', opt);
                radio.checked = severity === level;
                radio.addEventListener('change', writeHidden);
                td.appendChild(radio);
                tr.appendChild(td);
            });
            body.appendChild(tr);
        });
        if (empty) empty.classList.toggle('d-none', options.length > 0);
        writeHidden();
    };

    // Bind the rows the server already rendered, without rebuilding them.
    body.querySelectorAll('.opt-sev').forEach(r => r.addEventListener('change', writeHidden));
    textarea.addEventListener('input', rebuild);
});

// Catch a backwards min/max range (warning or danger) before submit — the browser's
// native validation tooltip keeps the user right where they are, inside the modal,
// instead of a full-page redirect that closes it. Server-side check in
// FieldValidationSupport.build() stays as the authoritative backstop (e.g. if JS is
// disabled), so nothing here weakens that guarantee.
document.querySelectorAll('.number-validation-block').forEach(block => {
    // The entry limit (roadmap §40) gets the same check: an inverted one is a field nobody can fill.
    [['warningMin', 'warningMax'], ['dangerMin', 'dangerMax'], ['entryMin', 'entryMax']].forEach(([minName, maxName]) => {
        const minInput = block.querySelector(`input[name="${minName}"]`);
        const maxInput = block.querySelector(`input[name="${maxName}"]`);
        if (!minInput || !maxInput) return;
        const check = () => {
            const min = minInput.value !== '' ? parseFloat(minInput.value) : null;
            const max = maxInput.value !== '' ? parseFloat(maxInput.value) : null;
            const invalid = min !== null && max !== null && !Number.isNaN(min) && !Number.isNaN(max) && min > max;
            maxInput.setCustomValidity(invalid ? 'حداکثر نمی‌تواند کمتر از حداقل باشد.' : '');
        };
        minInput.addEventListener('input', check);
        maxInput.addEventListener('input', check);
    });
});

// Only a list with a parent can enable the dependent picker. The server checks this too.
document.querySelectorAll('.lookup-parent-block').forEach(block => {
    const list = block.closest('form')?.querySelector('[name="lookupList"]');
    const toggle = block.querySelector('[name="lookupFilterByParent"]');
    if (!list || !toggle) return;
    const update = () => {
        const hasParent = Boolean(list.selectedOptions[0]?.dataset.parentList);
        toggle.disabled = !hasParent;
        if (!hasParent) toggle.checked = false;
    };
    list.addEventListener('change', update);
    update();
});

/*
 * A calculated field's operand rows (roadmap §64): the number box beside an operand is for a
 * constant only, so it shows only when «عدد ثابت» is chosen. A hidden box still posts; the server
 * reads a row's constant only when that row's operand is the constant marker.
 */
document.querySelectorAll('.calc-operand-row').forEach(row => {
    const operand = row.querySelector('.calc-operand');
    const constant = row.querySelector('.calc-constant');
    if (!operand || !constant) return;
    const sync = () => constant.classList.toggle('d-none', operand.value !== '#const');
    operand.addEventListener('change', sync);
    sync();
});

/*
 * Groups and «leave out empty inputs» (roadmap §85). A group's block shows while a row of the formula
 * names it, or while it still holds inputs: the server refuses a filled group nobody uses, so it must
 * stay in sight. The tick shows for an average, a minimum and a maximum only.
 */
document.querySelectorAll('.calculation-block').forEach(block => {
    const groups = [...block.querySelectorAll('.calc-group-block')];
    const operands = [...block.querySelectorAll('.calc-operand')];
    const inGroup = node => node.closest('.calc-group-block');
    const syncGroups = () => groups.forEach(group => {
        const marker = group.getAttribute('data-calc-group');
        const named = operands.some(o => !inGroup(o) && o.value === marker);
        const filled = operands.some(o => inGroup(o) === group && o.value !== '');
        group.classList.toggle('d-none', !named && !filled);
    });
    operands.forEach(o => o.addEventListener('change', syncGroups));
    syncGroups();
    block.querySelectorAll('.calc-op').forEach(op => {
        const owner = inGroup(op) || block;
        const skip = [...owner.querySelectorAll('.calc-skip-block')].find(s => (inGroup(s) || block) === owner);
        if (!skip) return;
        const syncSkip = () => skip.classList.toggle('d-none', !['average', 'min', 'max'].includes(op.value));
        op.addEventListener('change', syncSkip);
        syncSkip();
    });
});

/*
 * «وابسته به پاسخ فیلدهای دیگر» (roadmap §84): the conditions open with the effect. Choosing «خیر» keeps
 * the rows on screen for a change of mind; the server reads them only when there is an effect.
 */
document.querySelectorAll('[data-field-dependency]').forEach(block => {
    const effect = block.querySelector('[data-dependency-effect]');
    const detail = block.querySelector('[data-dependency-detail]');
    if (!window.AnswerConditions) return;
    window.AnswerConditions.mount(detail, () => JSON.parse(detail.dataset.fields));
    const sync = () => {
        detail.classList.toggle('d-none', !effect.value);
        detail.querySelectorAll('[data-dependency-hint]').forEach(hint =>
            hint.classList.toggle('d-none', (hint.dataset.dependencyHint === 'require') !== (effect.value === 'REQUIRE')));
    };
    effect.addEventListener('change', () => {
        sync();
        if (effect.value && !detail.querySelector('.answer-condition')) detail.querySelector('[data-conditions-add]').click();
    });
    sync();
});
