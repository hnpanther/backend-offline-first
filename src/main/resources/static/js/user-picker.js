/**
 * Searchable multi-select user picker (offline, no external deps).
 * The people already chosen come from a <script type="application/json" id="userPickerData">
 * island of [{ id, label, username, active }]; everyone else is searched at data-options-url.
 */
(function () {
    'use strict';

    function readUserPickerData() {
        const island = document.getElementById('userPickerData');
        if (island && island.textContent.trim()) {
            try {
                const parsed = JSON.parse(island.textContent);
                return Array.isArray(parsed) ? parsed : [];
            } catch (e) {
                return [];
            }
        }
        return [];
    }

    class UserPicker {
        constructor(root) {
            this.root = root;
            this.fieldName = root.dataset.name;
            this.optionsUrl = root.dataset.optionsUrl;
            this.known = new Map(readUserPickerData().map(user => [user.id, user]));
            this.selected = new Set(
                (root.dataset.selected || '').split(',').map(s => s.trim()).filter(Boolean)
            );
            this.focusIndex = -1;
            this.filtered = [];
            this.notice = 'در حال جستجو…';
            this.request = 0;

            this.chipsEl = root.querySelector('.user-picker__chips');
            this.searchEl = root.querySelector('.user-picker__search');
            this.dropdownEl = root.querySelector('.user-picker__dropdown');
            this.hiddenEl = root.querySelector('.user-picker__hidden');
            // The count sits in the label, beside this element rather than inside it.
            this.countEl = (root.closest('.user-picker-wrap') || root).querySelector('.user-picker__count');
            this.clearEl = root.querySelector('.user-picker__clear');

            this.render();
            this.bindEvents();
        }

        bindEvents() {
            this.searchEl.addEventListener('focus', () => {
                this.open();
                this.search();
            });
            this.searchEl.addEventListener('input', () => {
                this.focusIndex = -1;
                clearTimeout(this.timer);
                this.timer = setTimeout(() => this.search(), 250);
                this.open();
            });
            this.searchEl.addEventListener('keydown', (e) => this.onSearchKeydown(e));

            this.clearEl.addEventListener('click', (e) => {
                e.preventDefault();
                this.selected.clear();
                this.render();
            });
        }

        onSearchKeydown(e) {
            if (e.key === 'ArrowDown') {
                e.preventDefault();
                this.focusIndex = Math.min(this.focusIndex + 1, this.filtered.length - 1);
                this.renderDropdown();
                this.open();
            } else if (e.key === 'ArrowUp') {
                e.preventDefault();
                this.focusIndex = Math.max(this.focusIndex - 1, 0);
                this.renderDropdown();
                this.open();
            } else if (e.key === 'Enter') {
                e.preventDefault();
                if (this.focusIndex >= 0 && this.filtered[this.focusIndex]) {
                    this.toggle(this.filtered[this.focusIndex].id);
                }
            } else if (e.key === 'Escape') {
                this.close();
                this.searchEl.blur();
            }
        }

        open() {
            this.root.classList.add('user-picker--open');
            this.renderDropdown();
        }

        close() {
            this.root.classList.remove('user-picker--open');
            this.focusIndex = -1;
        }

        toggle(userId) {
            if (this.selected.has(userId)) {
                this.selected.delete(userId);
            } else {
                this.selected.add(userId);
            }
            this.render();
            this.searchEl.focus();
        }

        /** An answer to an older search is dropped, or a slow one would replace what was asked since. */
        async search() {
            const request = ++this.request;
            const sep = this.optionsUrl.includes('?') ? '&' : '?';
            let found = [];
            let notice = 'نتیجه‌ای یافت نشد';
            try {
                const response = await fetch(this.optionsUrl + sep + 'limit=30&q=' + encodeURIComponent(this.searchEl.value.trim()),
                    { headers: { Accept: 'application/json' }, credentials: 'same-origin' });
                if (!response.ok) throw new Error(String(response.status));
                found = await response.json();
            } catch (e) {
                notice = 'جستجو ممکن نشد. دوباره تلاش کنید.';
            }
            if (request !== this.request) return;
            found.forEach(user => this.known.set(user.id, user));
            this.filtered = found;
            this.notice = notice;
            this.focusIndex = Math.min(this.focusIndex, found.length - 1);
            this.renderDropdown();
        }

        renderDropdown() {
            this.dropdownEl.innerHTML = '';

            if (this.filtered.length === 0) {
                this.dropdownEl.innerHTML = '<div class="user-picker__empty">' + escapeHtml(this.notice) + '</div>';
                return;
            }

            this.filtered.forEach((user, index) => {
                const isSelected = this.selected.has(user.id);
                const option = document.createElement('div');
                option.className = 'user-picker__option' +
                    (isSelected ? ' user-picker__option--selected' : '') +
                    (index === this.focusIndex ? ' user-picker__option--focused' : '');
                option.dataset.userId = user.id;
                option.innerHTML =
                    '<div class="user-picker__option-label">' +
                    '  <div>' + escapeHtml(user.label) + '</div>' +
                    '<div class="user-picker__option-sub">' + escapeHtml(user.username) + (user.active ? '' : ' — غیرفعال') + '</div>' +
                    '</div>' +
                    (isSelected ? '<i class="bi bi-check-circle-fill user-picker__option-check"></i>' : '<i class="bi bi-plus-circle user-picker__option-check" style="opacity:.35"></i>');

                option.addEventListener('click', () => this.toggle(user.id));
                this.dropdownEl.appendChild(option);
            });
        }

        renderChips() {
            this.chipsEl.innerHTML = '';
            this.selected.forEach(id => {
                const user = this.known.get(id) || { id, label: id };
                const chip = document.createElement('span');
                chip.className = 'user-picker__chip';
                chip.innerHTML =
                    '<span class="user-picker__chip-text">' + escapeHtml(user.label) + '</span>' +
                    '<button type="button" class="user-picker__chip-remove" aria-label="حذف">&times;</button>';
                chip.querySelector('.user-picker__chip-remove').addEventListener('click', () => {
                    this.selected.delete(user.id);
                    this.render();
                });
                this.chipsEl.appendChild(chip);
            });
        }

        renderHiddenInputs() {
            this.hiddenEl.innerHTML = '';
            this.selected.forEach(id => {
                const input = document.createElement('input');
                input.type = 'hidden';
                input.name = this.fieldName;
                input.value = id;
                this.hiddenEl.appendChild(input);
            });
        }

        renderCount() {
            if (this.countEl) {
                this.countEl.textContent = this.selected.size + ' نفر انتخاب شده';
            }
        }

        render() {
            this.renderChips();
            this.renderHiddenInputs();
            this.renderCount();
            this.renderDropdown();
        }
    }

    function escapeHtml(text) {
        const div = document.createElement('div');
        div.textContent = text;
        return div.innerHTML;
    }

    window.initUserPickers = function () {
        document.querySelectorAll('.user-picker').forEach(el => {
            if (!el._userPicker) {
                el._userPicker = new UserPicker(el);
            }
        });
    };

    if (!window.__userPickerClickBound) {
        window.__userPickerClickBound = true;
        document.addEventListener('click', (e) => {
            document.querySelectorAll('.user-picker--open').forEach((root) => {
                if (!root.contains(e.target)) {
                    root._userPicker?.close();
                }
            });
        });
    }

    document.addEventListener('DOMContentLoaded', window.initUserPickers);
})();
