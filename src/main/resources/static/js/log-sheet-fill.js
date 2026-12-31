(function () {
    'use strict';

    document.addEventListener('DOMContentLoaded', function () {
        var form = document.getElementById('fillForm');
        if (!form) return;

        var cards = Array.from(form.querySelectorAll('.log-sheet-entry-card'));
        var searchInput = document.getElementById('entrySearch');
        var clearSearchButton = document.getElementById('clearEntrySearch');
        var noResults = document.getElementById('entryNoResults');
        var progressBar = document.getElementById('fillProgressBar');
        var progressRoot = progressBar ? progressBar.closest('[role="progressbar"]') : null;
        var activeFilter = 'all';
        var dirty = false;
        var submitting = false;

        function normalizeSearch(value) {
            return String(value || '')
                .toLocaleLowerCase('fa-IR')
                .replace(/ي/g, 'ی')
                .replace(/ك/g, 'ک')
                .replace(/[\u064B-\u065F\u0670]/g, '')
                .replace(/[\u200c\u200d]/g, ' ')
                .replace(/\s+/g, ' ')
                .trim();
        }

        function formatFaNumber(value) {
            try {
                return Number(value).toLocaleString('fa-IR');
            } catch (ignored) {
                return String(value);
            }
        }

        function parseBound(raw) {
            if (raw === undefined || raw === null || raw === '') return null;
            var number = parseFloat(raw);
            return Number.isFinite(number) ? number : null;
        }

        function evaluateNumber(input) {
            var value = parseFloat(input.value);
            if (input.value === '' || !Number.isFinite(value)) return null;
            var dangerMin = parseBound(input.dataset.dangerMin);
            var dangerMax = parseBound(input.dataset.dangerMax);
            var warningMin = parseBound(input.dataset.warningMin);
            var warningMax = parseBound(input.dataset.warningMax);
            if (dangerMin !== null && value < dangerMin) return 'danger';
            if (dangerMax !== null && value > dangerMax) return 'danger';
            if (warningMin !== null && value < warningMin) return 'warning';
            if (warningMax !== null && value > warningMax) return 'warning';
            return 'ok';
        }

        /**
         * Why this value cannot be saved at all, or null — the entry limit (roadmap §40).
         *
         * Not a severity: a band paints a value that is stored, this names one the server will
         * refuse. Shown before the bands for that reason, and worded with the limit itself so a
         * limit set wrong is reported the first time it bites. Mirrors the server's
         * `FieldValidationSupport.entryLimitViolation`, which is the boundary; this only says it
         * early. A field with no data-entry-* attributes is never refused here.
         */
        function entryLimitMessage(input) {
            if (input.value === '') return null;
            var value = parseFloat(input.value);
            var min = parseBound(input.dataset.entryMin);
            var max = parseBound(input.dataset.entryMax);
            var wholeOnly = input.dataset.integerOnly === 'true';
            if (min === null && max === null && !wholeOnly) return null;
            if (!Number.isFinite(value)) return 'مقدار باید عدد باشد.';
            if (wholeOnly && value !== Math.round(value)) return 'فقط عدد صحیح پذیرفته می‌شود؛ ذخیره نمی‌شود.';
            if (min !== null && max !== null && (value < min || value > max)) {
                return 'مقدار باید بین ' + formatFaNumber(min) + ' و ' + formatFaNumber(max) + ' باشد؛ ذخیره نمی‌شود.';
            }
            if (min !== null && value < min) return 'مقدار باید حداقل ' + formatFaNumber(min) + ' باشد؛ ذخیره نمی‌شود.';
            if (max !== null && value > max) return 'مقدار باید حداکثر ' + formatFaNumber(max) + ' باشد؛ ذخیره نمی‌شود.';
            return null;
        }

        function updateNumberFeedback(input) {
            var wrap = input.closest('.fill-field-wrap');
            var feedback = wrap ? wrap.querySelector('.validation-feedback') : null;
            if (!feedback) return;

            var refused = entryLimitMessage(input);
            input.classList.toggle('is-invalid', refused !== null);
            if (refused !== null) {
                input.classList.remove('border-danger', 'border-warning');
                feedback.textContent = refused;
                feedback.className = 'validation-feedback small mt-1 fw-semibold text-danger';
                return;
            }

            var severity = evaluateNumber(input);
            input.classList.toggle('border-danger', severity === 'danger');
            input.classList.toggle('border-warning', severity === 'warning');

            if (severity === 'danger') {
                feedback.textContent = 'مقدار واردشده خارج از بازه خطر است.';
                feedback.className = 'validation-feedback small mt-1 fw-semibold text-danger';
            } else if (severity === 'warning') {
                feedback.textContent = 'مقدار واردشده خارج از بازه هشدار است.';
                feedback.className = 'validation-feedback small mt-1 fw-semibold text-warning';
            } else {
                feedback.textContent = '';
                feedback.className = 'validation-feedback small mt-1 d-none';
            }
        }

        /**
         * The severity of a chosen option, or of the worst of several.
         *
         * Mirrors the server's `FieldValidationSupport.evaluateOptionValue` exactly, including
         * the two things easy to get wrong: a multiselect takes the WORST of what was chosen,
         * and the comparison is trimmed but case-SENSITIVE, because the submit-time allow-list
         * is. A client that colours by a looser rule tells an operator a reading is fine that
         * the server then stores as a danger.
         */
        function evaluateChoice(select) {
            var dangers = (select.dataset.dangerOptions || '').split('|').filter(Boolean);
            var warnings = (select.dataset.warningOptions || '').split('|').filter(Boolean);
            if (dangers.length === 0 && warnings.length === 0) return null;

            var chosen = Array.prototype.slice.call(select.selectedOptions)
                .map(function (o) { return (o.value || '').trim(); })
                .filter(Boolean);
            if (chosen.length === 0) return null;

            var warned = false;
            for (var i = 0; i < chosen.length; i++) {
                if (dangers.indexOf(chosen[i]) !== -1) return 'danger';
                if (warnings.indexOf(chosen[i]) !== -1) warned = true;
            }
            return warned ? 'warning' : 'ok';
        }

        function updateChoiceFeedback(select) {
            var wrap = select.closest('.fill-field-wrap');
            var feedback = wrap ? wrap.querySelector('.validation-feedback') : null;
            if (!feedback) return;

            var severity = evaluateChoice(select);
            select.classList.toggle('border-danger', severity === 'danger');
            select.classList.toggle('border-warning', severity === 'warning');

            if (severity === 'danger') {
                feedback.textContent = 'گزینه انتخاب‌شده خطر محسوب می‌شود.';
                feedback.className = 'validation-feedback small mt-1 fw-semibold text-danger';
            } else if (severity === 'warning') {
                feedback.textContent = 'گزینه انتخاب‌شده هشدار محسوب می‌شود.';
                feedback.className = 'validation-feedback small mt-1 fw-semibold text-warning';
            } else {
                feedback.textContent = '';
                feedback.className = 'validation-feedback small mt-1 d-none';
            }
        }

        /**
         * Whether this asset holds a reading.
         *
         * Read off the summary the server rendered, not off any input. The card has no inputs any
         * more, and asking the dialog instead would answer a different question — "has somebody
         * typed something" rather than "is something stored" — which would light the card up for
         * values that were never saved. `form-data-display` stamps every row with
         * `data-param-state`, so this is the server's own verdict.
         */
        function entryHasMeaningfulData(card) {
            return !!card.querySelector('[data-stored="true"], [data-param-state="filled"]');
        }

        function updateCardState(card) {
            var filled = entryHasMeaningfulData(card);
            card.dataset.entryState = filled ? 'filled' : 'empty';
            card.classList.toggle('log-sheet-entry-filled', filled);

            var header = card.querySelector('.fill-entry-header');
            if (header) header.classList.toggle('log-sheet-entry-filled-header', filled);

            var badge = card.querySelector('[data-entry-state]');
            if (badge) {
                badge.classList.toggle('is-filled', filled);
                var icon = badge.querySelector('i');
                var text = badge.querySelector('span');
                if (icon) icon.className = filled ? 'bi bi-check-circle-fill' : 'bi bi-circle';
                if (text) text.textContent = filled ? 'دارای داده' : 'بدون داده';
            }

            // The button is rendered «تکمیل» or «ویرایش» by the server on load, and the first save
            // of an asset changes which of the two is true. Left alone it kept inviting the
            // operator to "complete" a row they had just completed.
            var editLabel = card.querySelector('.fill-entry-edit [data-edit-label]');
            if (editLabel) editLabel.textContent = filled ? 'ویرایش' : 'تکمیل';

            return filled;
        }

        function updateSummary() {
            var filledCount = cards.filter(function (card) { return card.dataset.entryState === 'filled'; }).length;
            var emptyCount = cards.length - filledCount;
            var percent = cards.length ? Math.round((filledCount * 100) / cards.length) : 0;

            document.getElementById('filledEntryCount').textContent = formatFaNumber(filledCount);
            document.getElementById('filledFilterCount').textContent = formatFaNumber(filledCount);
            document.getElementById('emptyFilterCount').textContent = formatFaNumber(emptyCount);
            document.getElementById('progressPercent').textContent = formatFaNumber(percent) + '٪';
            if (progressBar) progressBar.style.width = percent + '%';
            if (progressRoot) progressRoot.setAttribute('aria-valuenow', String(percent));

            var jumpButton = document.getElementById('jumpToFirstEmpty');
            if (jumpButton) jumpButton.disabled = emptyCount === 0;
        }

        function refreshAllStates() {
            cards.forEach(updateCardState);
            updateSummary();
        }

        function applyFilters() {
            var query = normalizeSearch(searchInput ? searchInput.value : '');
            var visibleCount = 0;

            cards.forEach(function (card) {
                var identity = card.querySelector('.fill-entry-identity');
                var haystack = normalizeSearch(identity ? identity.textContent : card.textContent);
                var matchesSearch = !query || haystack.indexOf(query) !== -1;
                var matchesState = activeFilter === 'all' || card.dataset.entryState === activeFilter;
                var visible = matchesSearch && matchesState;
                card.classList.toggle('d-none', !visible);
                if (visible) visibleCount += 1;
            });

            document.getElementById('visibleEntryCount').textContent = formatFaNumber(visibleCount);
            if (noResults) noResults.classList.toggle('d-none', visibleCount > 0 || cards.length === 0);
            if (clearSearchButton) clearSearchButton.classList.toggle('d-none', !query);
        }

        function setActiveFilter(filter) {
            activeFilter = filter;
            document.querySelectorAll('[data-entry-filter]').forEach(function (button) {
                var active = button.dataset.entryFilter === filter;
                button.classList.toggle('active', active);
                button.setAttribute('aria-pressed', String(active));
            });
            applyFilters();
        }

        /**
         * Unsaved state, which since each asset saves itself means the sheet's notes field only.
         * Readings can no longer be "unsaved": they are either stored or were never confirmed.
         */
        function setDirtyState(value) {
            dirty = value;
            document.querySelectorAll('.fill-save-state').forEach(function (state) {
                state.classList.toggle('is-dirty', dirty);
                state.classList.toggle('is-saved', !dirty);
                state.innerHTML = dirty
                    ? '<i class="bi bi-exclamation-circle-fill" aria-hidden="true"></i><span>توضیحات ذخیره‌نشده دارید</span>'
                    : '<i class="bi bi-check-circle-fill" aria-hidden="true"></i><span>مقادیر هر دارایی هنگام ثبت ذخیره می‌شود</span>';
            });
        }

        function setEntryExpanded(card, expanded) {
            var collapseElement = card.querySelector('.fill-entry-collapse');
            if (!collapseElement) return;
            if (window.bootstrap && window.bootstrap.Collapse) {
                window.bootstrap.Collapse.getOrCreateInstance(collapseElement, {toggle: false})[expanded ? 'show' : 'hide']();
            } else {
                collapseElement.classList.toggle('show', expanded);
            }
            updateEntryToggle(card, expanded);
        }

        function updateEntryToggle(card, expanded) {
            var toggle = card.querySelector('.fill-entry-toggle');
            if (toggle) {
                toggle.setAttribute('aria-expanded', String(expanded));
                var icon = toggle.querySelector('i');
                if (icon) icon.className = expanded ? 'bi bi-chevron-up' : 'bi bi-chevron-down';
            }
        }

        cards.forEach(function (card) {
            var identity = card.querySelector('.fill-entry-identity');
            card.dataset.entrySearch = normalizeSearch(identity ? identity.textContent : '');

            var collapseElement = card.querySelector('.fill-entry-collapse');
            if (collapseElement) {
                collapseElement.addEventListener('shown.bs.collapse', function () { updateEntryToggle(card, true); });
                collapseElement.addEventListener('hidden.bs.collapse', function () { updateEntryToggle(card, false); });
            }
        });

        // -- the per-asset dialogs ----------------------------------------------------------

        function cardFor(entryId) {
            return cards.find(function (card) { return card.dataset.entryId === String(entryId); });
        }

        /**
         * One asset's fields, encoded exactly as the full-page form used to encode them.
         *
         * The shapes the server's `parseFieldValue` reads are not incidental and have to be
         * reproduced here rather than approximated:
         *   - a checkbox is a hidden `false` followed by `true` when ticked, and the pair
         *     ["false","true"] is what the server reads as true; skipping the unticked box
         *     leaves ["false"], which is how it reads false;
         *   - a multiselect contributes one value per selected option;
         *   - an attachment field contributes one hidden input per file already uploaded;
         *   - an empty text input contributes an empty string, NOT nothing. That empty string is
         *     what clears a value; omitting the key would leave the old one standing instead.
         * Iterating every named element and skipping only unchecked boxes produces all four.
         *
         * `fd_present_<entryId>` is sent FIRST and unconditionally, and it is not a field. An
         * emptied multiselect contributes nothing at all, so an asset whose fields are all
         * multiselects, all cleared, would otherwise post a body with no parameters for this
         * entry — which the server cannot tell from a save that never mentioned the asset. It
         * skipped it, answered success, and the reading the operator had just removed was still
         * there. The marker says "this asset was submitted" so that "cleared" and "not submitted"
         * stop being the same request.
         */
        function collectEntryFields(dialog, entryId) {
            var params = new URLSearchParams();
            params.append('fd_present_' + entryId, '1');
            dialog.querySelectorAll('input[name], select[name], textarea[name]').forEach(function (el) {
                if (el.disabled || el.name.indexOf('fd_') !== 0) return;
                if (el.type === 'checkbox' || el.type === 'radio') {
                    if (el.checked) params.append(el.name, el.value);
                    return;
                }
                if (el.tagName === 'SELECT' && el.multiple) {
                    Array.from(el.selectedOptions).forEach(function (option) {
                        params.append(el.name, option.value);
                    });
                    return;
                }
                params.append(el.name, el.value);
            });
            return params;
        }

        function setDialogState(dialog, kind, message) {
            var slot = dialog.querySelector('[data-dialog-state]');
            if (!slot) return;
            slot.className = 'fill-modal-state' + (kind ? ' is-' + kind : '');
            slot.textContent = message || '';
        }

        /**
         * POSTs the fields and resolves with the re-rendered summary markup.
         *
         * Not `AppCsrf.postJson`: this endpoint answers with an HTML fragment and that helper
         * parses JSON. The guards it documents are reproduced instead, because each one is a way
         * this call fails silently otherwise - above all `redirect: 'manual'`, since an expired
         * session answers a POST with a redirect that fetch would follow into a 200 carrying a
         * login page.
         */
        async function postFields(url, params) {
            var contentType = {'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8'};
            var response = await fetch(url, {
                method: 'POST',
                headers: window.AppCsrf ? window.AppCsrf.headers(contentType) : contentType,
                body: params.toString(),
                credentials: 'same-origin',
                redirect: 'manual'
            });
            if (response.type === 'opaqueredirect' || response.status === 0
                || (response.status >= 300 && response.status < 400)) {
                // The web chain answers BOTH an expired session and a refused request with a redirect,
                // so this message has to cover both rather than name one of them.
                throw new Error('درخواست پذیرفته نشد. ممکن است نشست شما منقضی شده باشد — صفحه را تازه‌سازی کنید.');
            }
            var text = await response.text();
            if (!response.ok) {
                // A refusal the server WORDED for the operator arrives as plain text with a 4xx
                // (see FragmentRequestException) - a required question left blank, a number that
                // is not a number. Showing the status code instead would hide the one sentence
                // that says what to do. Anything long is markup from an unexpected failure and
                // is replaced by the generic line rather than injected into the page.
                var reason = (text || '').trim();
                throw new Error(reason && reason.length <= 400 && reason.indexOf('<') !== 0
                        ? reason
                        : 'ذخیره نشد (خطای ' + response.status + ').');
            }
            return text;
        }

        async function saveDialog(button) {
            var dialog = button.closest('.fill-entry-modal');
            var card = cardFor(button.dataset.saveEntry);
            if (!dialog || !card) return;

            button.disabled = true;
            setDialogState(dialog, 'busy', 'در حال ذخیره…');
            try {
                var html = await postFields(button.dataset.saveUrl,
                        collectEntryFields(dialog, button.dataset.saveEntry));
                var target = card.querySelector('[data-entry-summary]');
                if (target) {
                    target.outerHTML = html;
                    // The tiles in the replacement arrived unbound; without this the lightbox
                    // stops opening for exactly the asset that was just edited.
                    if (window.AppAttachments) {
                        window.AppAttachments.initGalleries(card);
                    }
                    // Band info marks in the new summary need their Bootstrap popovers bound
                    // (roadmap §50) — data-bs-toggle alone does not initialise them.
                    if (window.AppPopovers) {
                        window.AppPopovers.init(card);
                    }
                }
                updateCardState(card);
                updateSummary();
                applyFilters();
                setDialogState(dialog, '', '');
                window.FieldDependencies.forgetUnasked(dialog);
                if (window.bootstrap && window.bootstrap.Modal) {
                    window.bootstrap.Modal.getOrCreateInstance(dialog).hide();
                }
            } catch (error) {
                // Left open on purpose: closing would discard what the operator typed, and the
                // reason it failed is usually something they can act on.
                setDialogState(dialog, 'error', error.message || 'ذخیره نشد.');
            } finally {
                button.disabled = false;
            }
        }

        /*
         * The round's own questions save on their own, without leaving the page.
         *
         * Same three moves as the per-asset dialog and for the same reasons: collect every named
         * control in the section (so an emptied text input still posts the empty string that
         * CLEARS a value), post it with `postFields` — which reproduces the CSRF header and the
         * `redirect: 'manual'` guard that stops an expired session being swapped in as a login
         * page — and swap in the markup the SERVER rendered, so the browser never formats a
         * value and what is on screen afterwards is what is stored.
         *
         * `sfd_present` rides along first and unconditionally: a cleared <select multiple> posts
         * nothing at all, so without it a section whose questions were all multiselects, all
         * emptied, would be indistinguishable from a request that never carried the section.
         */
        function collectSheetFormFields(section) {
            var params = new URLSearchParams();
            params.append('sfd_present', '1');
            section.querySelectorAll('input[name], select[name], textarea[name]').forEach(function (el) {
                if (el.disabled || el.name.indexOf('sfd_') !== 0 || el.name === 'sfd_present') return;
                if (el.type === 'checkbox' || el.type === 'radio') {
                    if (el.checked) params.append(el.name, el.value);
                    return;
                }
                if (el.tagName === 'SELECT' && el.multiple) {
                    Array.from(el.selectedOptions).forEach(function (option) {
                        params.append(el.name, option.value);
                    });
                    return;
                }
                params.append(el.name, el.value);
            });
            return params;
        }

        /**
         * Saves the round's own answers and swaps in what the server stored. The server refuses an
         * unanswered required question here, so this is also the check «تأیید نهایی» makes first on a
         * round that needs its answers.
         *
         * @returns {Promise<boolean>} whether the answers are stored; the reason stands in the section
         */
        async function saveSheetForm(section) {
            var button = section.querySelector('[data-sheet-form-save]');
            var state = section.querySelector('[data-sheet-form-state]');
            button.disabled = true;
            if (state) {
                state.textContent = 'در حال ذخیره…';
                state.classList.remove('text-danger');
            }
            try {
                var html = await postFields(section.dataset.saveUrl, collectSheetFormFields(section));
                var replacement = document.createRange().createContextualFragment(html)
                        .querySelector('[data-sheet-form]');
                if (replacement) {
                    section.replaceWith(replacement);
                    // The new node arrived unbound, including its own save button.
                    bindSheetForm(replacement);
                    window.FieldDependencies.mount(replacement);
                    // And unenhanced: the search / free-entry box (choice-search.js) is
                    // added on DOMContentLoaded, which the replacement missed.
                    if (window.ChoiceSearch) window.ChoiceSearch.enhance(replacement);
                    if (window.SignaturePad) window.SignaturePad.init(replacement);
                    if (window.AppPopovers) window.AppPopovers.init(replacement);
                    replacement.querySelectorAll('.fill-field-number').forEach(updateNumberFeedback);
                    replacement.querySelectorAll('.fill-field-choice').forEach(updateChoiceFeedback);
                } else if (state) {
                    state.textContent = 'ذخیره شد.';
                }
                return true;
            } catch (error) {
                // Left as it is on purpose: re-rendering would discard what was typed, and
                // the reason is usually something the operator can act on.
                if (state) {
                    state.textContent = error.message || 'ذخیره نشد.';
                    state.classList.add('text-danger');
                }
                return false;
            } finally {
                button.disabled = false;
            }
        }

        function bindSheetForm(section) {
            var button = section.querySelector('[data-sheet-form-save]');
            if (button) button.addEventListener('click', function () { saveSheetForm(section); });
        }

        document.querySelectorAll('[data-sheet-form]').forEach(function (section) {
            bindSheetForm(section);
            section.querySelectorAll('.fill-field-number').forEach(updateNumberFeedback);
            section.querySelectorAll('.fill-field-choice').forEach(updateChoiceFeedback);
            section.addEventListener('input', function (event) {
                if (event.target.classList.contains('fill-field-number')) updateNumberFeedback(event.target);
                if (event.target.classList.contains('fill-field-choice')) updateChoiceFeedback(event.target);
            });
            section.addEventListener('change', function (event) {
                if (event.target.classList.contains('fill-field-number')) updateNumberFeedback(event.target);
                if (event.target.classList.contains('fill-field-choice')) updateChoiceFeedback(event.target);
            });
        });

        function bindDialog(dialog) {
            const save = dialog.querySelector('.fill-modal-save');
            save.addEventListener('click', () => saveDialog(save));
            window.FieldDependencies.mount(dialog);
            dialog.querySelectorAll('.fill-field-number').forEach(updateNumberFeedback);
            dialog.querySelectorAll('.fill-field-choice').forEach(updateChoiceFeedback);
            dialog.addEventListener('input', function (event) {
                if (event.target.classList.contains('fill-field-number')) updateNumberFeedback(event.target);
                if (event.target.classList.contains('fill-field-choice')) updateChoiceFeedback(event.target);
            });
            dialog.addEventListener('change', function (event) {
                if (event.target.classList.contains('fill-field-number')) updateNumberFeedback(event.target);
                if (event.target.classList.contains('fill-field-choice')) updateChoiceFeedback(event.target);
            });
            dialog.addEventListener('show.bs.modal', function () { setDialogState(dialog, '', ''); });
            dialog.addEventListener('shown.bs.modal', function () {
                var first = dialog.querySelector('.fill-field:not([type="hidden"])');
                if (first) first.focus({preventScroll: true});
            });
        }

        document.querySelectorAll('.fill-entry-modal').forEach(bindDialog);

        // Fetch a single entry from this panel server. Cache its actual nodes so a draft or
        // an upload in progress survives closing and reopening the dialog.
        const detailLoads = new Map();
        const waiting = [];
        let fetching = 0;
        async function fetchDetails(card) {
            if (fetching >= 4) await new Promise(resolve => waiting.push(resolve));
            fetching++;
            try {
                const response = await fetch(card.dataset.detailUrl, {credentials: 'same-origin', redirect: 'error'});
                if (!response.ok) throw new Error();
                const fragment = document.createElement('template');
                fragment.innerHTML = await response.text();
                const detail = fragment.content.querySelector('[data-entry-detail]');
                if (!detail || detail.dataset.entryDetail !== card.dataset.entryId) throw new Error();
                const dialog = detail.querySelector('.fill-entry-modal');
                const summary = detail.querySelector('[data-entry-summary]');
                if (!dialog || !summary) throw new Error();
                dialog.querySelector('.fill-modal-index').textContent = card.querySelector('.fill-entry-number').textContent;
                card.querySelector('[data-entry-summary]').replaceWith(summary);
                document.getElementById('entryDialogs').append(dialog);
                bindDialog(dialog);
                if (window.AppAttachments) {
                    window.AppAttachments.initGalleries(card);
                    window.AppAttachments.initUploaders(dialog);
                }
                if (window.SignaturePad) window.SignaturePad.init(dialog);
                if (window.LookupField) window.LookupField.init(dialog);
                if (window.initPersianDateTimePickers) window.initPersianDateTimePickers(dialog);
                if (window.AppPopovers) window.AppPopovers.init(card);
                return dialog;
            } finally {
                fetching--;
                if (waiting.length) waiting.shift()();
            }
        }
        function loadDetails(card) {
            if (!detailLoads.has(card)) {
                detailLoads.set(card, fetchDetails(card).catch(() => {
                    detailLoads.delete(card);
                    const slot = card.querySelector('[data-entry-summary]');
                    if (slot) slot.textContent = 'دریافت اطلاعات تجهیز انجام نشد. برای تلاش دوباره روی تکمیل یا ویرایش بزنید.';
                    return null;
                }));
            }
            return detailLoads.get(card);
        }
        let openRequest = 0;
        for (const card of cards.filter(item => item.dataset.detailUrl)) {
            card.querySelector('.fill-entry-collapse').addEventListener('show.bs.collapse', () => loadDetails(card));
            const button = card.querySelector('.fill-entry-edit');
            button.addEventListener('click', async () => {
                const request = ++openRequest;
                button.disabled = true;
                button.setAttribute('aria-busy', 'true');
                try {
                    const dialog = await loadDetails(card);
                    if (!dialog) { setEntryExpanded(card, true); return; }
                    if (request === openRequest) {
                        dialog.addEventListener('hidden.bs.modal', () => button.focus(), {once: true});
                        bootstrap.Modal.getOrCreateInstance(dialog).show(button);
                    }
                } finally {
                    button.disabled = false;
                    button.removeAttribute('aria-busy');
                }
            });
        }

        document.querySelectorAll('[data-entry-filter]').forEach(function (button) {
            button.addEventListener('click', function () { setActiveFilter(button.dataset.entryFilter); });
        });

        if (searchInput) searchInput.addEventListener('input', applyFilters);
        if (clearSearchButton) clearSearchButton.addEventListener('click', function () {
            searchInput.value = '';
            searchInput.focus();
            applyFilters();
        });

        var resetButton = document.getElementById('resetEntryFilters');
        if (resetButton) resetButton.addEventListener('click', function () {
            if (searchInput) searchInput.value = '';
            setActiveFilter('all');
        });

        var jumpButton = document.getElementById('jumpToFirstEmpty');
        if (jumpButton) jumpButton.addEventListener('click', function () {
            if (searchInput) searchInput.value = '';
            setActiveFilter('all');
            var target = cards.find(function (card) { return card.dataset.entryState === 'empty'; });
            if (!target) return;
            setEntryExpanded(target, true);
            target.scrollIntoView({behavior: 'smooth', block: 'center'});
            window.setTimeout(function () {
                var openButton = target.querySelector('.fill-entry-edit');
                if (openButton) openButton.click();
            }, 350);
        });

        document.getElementById('collapseAllEntries').addEventListener('click', function () {
            cards.filter(function (card) { return !card.classList.contains('d-none'); })
                .forEach(function (card) { setEntryExpanded(card, false); });
        });
        document.getElementById('expandAllEntries').addEventListener('click', function () {
            cards.filter(function (card) { return !card.classList.contains('d-none'); })
                .forEach(function (card) { setEntryExpanded(card, true); });
        });

        var answersChecked = false;

        form.addEventListener('submit', function (event) {
            if (submitting) {
                event.preventDefault();
                return;
            }
            var submitter = event.submitter;
            var questions = document.querySelector('[data-sheet-form][data-require-answers="true"]');
            if (submitter && submitter.id === 'finalSubmitBtn' && questions && !answersChecked) {
                // A refusal on the completion itself would answer with another page and lose what is
                // typed in this one, so the answers are saved — and checked — before it is sent.
                event.preventDefault();
                saveSheetForm(questions).then(function (stored) {
                    if (!stored) {
                        (document.querySelector('[data-sheet-form]') || questions).scrollIntoView({ block: 'start' });
                        return;
                    }
                    answersChecked = true;
                    form.requestSubmit(submitter);
                    answersChecked = false;
                });
                return;
            }
            if (submitter && submitter.id === 'finalSubmitBtn') {
                var confirmed = window.confirm('با تأیید نهایی، لاگ شیت ثبت قطعی می‌شود. آیا از ادامه مطمئن هستید؟');
                if (!confirmed) {
                    event.preventDefault();
                    return;
                }
            }
            submitting = true;
            dirty = false;
            form.classList.add('is-submitting');
        });

        window.addEventListener('beforeunload', function (event) {
            if (!dirty || submitting) return;
            event.preventDefault();
            event.returnValue = '';
        });

        var notesField = document.getElementById('logSheetNotes');
        if (notesField) {
            var savedNotes = notesField.value;
            notesField.addEventListener('input', function () {
                setDirtyState(notesField.value !== savedNotes);
            });
        }

        refreshAllStates();
        applyFilters();
        setDirtyState(false);
    });
})();
