(function () {
    'use strict';

    /**
     * The site's zone, as the server reads the hidden value (DateUtils.TEHRAN). The browser's zone
     * must never decide what a deadline means: a supervisor in Tokyo and an operator in Tehran pick
     * and read the same hour.
     */
    var SITE_ZONE = 'Asia/Tehran';

    var initialized = new WeakSet();

    function pad2(value) {
        return String(value).padStart(2, '0');
    }

    function formatLocalDateTime(date) {
        return date.getFullYear() + '-' + pad2(date.getMonth() + 1) + '-' + pad2(date.getDate()) +
            'T' + pad2(date.getHours()) + ':' + pad2(date.getMinutes());
    }

    function parseLocalDateTime(value) {
        var match = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/.exec(value);
        if (!match) {
            return null;
        }
        return new Date(
            parseInt(match[1], 10),
            parseInt(match[2], 10) - 1,
            parseInt(match[3], 10),
            parseInt(match[4], 10),
            parseInt(match[5], 10),
            0,
            0
        );
    }

    /** A Date whose local fields (year … minute) read as the site's clock at that instant. */
    function siteWallDate(epochMs) {
        var parts = new Intl.DateTimeFormat('en-US', {
            timeZone: SITE_ZONE,
            year: 'numeric',
            month: '2-digit',
            day: '2-digit',
            hour: '2-digit',
            minute: '2-digit',
            hourCycle: 'h23'
        }).formatToParts(new Date(epochMs)).reduce(function (acc, part) {
            acc[part.type] = part.value;
            return acc;
        }, {});
        return new Date(
            parseInt(parts.year, 10),
            parseInt(parts.month, 10) - 1,
            parseInt(parts.day, 10),
            parseInt(parts.hour, 10),
            parseInt(parts.minute, 10),
            0,
            0
        );
    }

    /** «Now» for the calendar library: today's mark, «امروز» and the hour an empty field opens on. */
    window.persianDateTimeNow = function () {
        return siteWallDate(Date.now());
    };

    /**
     * The library draws its content when the page loads. An empty field is drawn again as it opens,
     * or a page left open for an hour would offer the hour it was loaded at.
     */
    function openOnCurrentTime(picker) {
        var popover = picker.getBsPopoverInstance();
        if (!popover || picker.getSelectedDate()) {
            return;
        }
        picker.setting.selectedDateToShow = window.persianDateTimeNow();
        popover.setContent({
            '.popover-header': picker.getPopoverHeaderTitle(picker.setting),
            '.popover-body': picker.getDateTimePickerBodyHtml(picker.setting)
        });
    }

    /** Parses hidden field value: yyyy-MM-ddTHH:mm or legacy epoch millis. */
    function parseInitialValue(raw) {
        if (!raw || !String(raw).trim()) {
            return null;
        }
        raw = String(raw).trim();
        if (/^\d+$/.test(raw)) {
            var ms = parseInt(raw, 10);
            return isNaN(ms) ? null : siteWallDate(ms);
        }
        return parseLocalDateTime(raw);
    }

    function syncHidden(picker, hidden) {
        var selected = picker.getSelectedDate();
        hidden.value = selected ? formatLocalDateTime(selected) : '';
    }

    function initContainer(container) {
        if (!container || initialized.has(container)) {
            return;
        }
        if (typeof mds === 'undefined' || !mds.MdsPersianDateTimePicker) {
            return;
        }

        var textInput = container.querySelector('.persian-datetime-text');
        var hidden = container.querySelector('.persian-datetime-value');
        if (!textInput || !hidden) {
            return;
        }

        var uid = 'pdtp-' + Math.random().toString(36).slice(2, 11);
        textInput.id = uid;

        var initial = parseInitialValue(hidden.value);
        // A filter that means a whole day offers no hour (V78).
        var dayOnly = container.getAttribute('data-day-only') === 'true';
        var options = {
            targetTextSelector: '#' + uid,
            enableTimePicker: !dayOnly,
            textFormat: dayOnly ? 'yyyy/MM/dd' : 'yyyy/MM/dd HH:mm',
            persianNumber: true,
            placement: 'bottom'
        };
        if (initial) {
            options.selectedDate = initial;
            options.selectedDateToShow = initial;
        }

        var picker = new mds.MdsPersianDateTimePicker(textInput, options);
        if (initial) {
            syncHidden(picker, hidden);
        }

        function onPickerClose() {
            syncHidden(picker, hidden);
        }

        textInput.addEventListener('show.bs.popover', function () {
            openOnCurrentTime(picker);
        });
        textInput.addEventListener('hidden.bs.popover', onPickerClose);

        var form = container.closest('form');
        if (form) {
            form.addEventListener('submit', function (evt) {
                syncHidden(picker, hidden);
                if (container.getAttribute('data-required') === 'true' && !hidden.value.trim()) {
                    evt.preventDefault();
                    textInput.classList.add('is-invalid');
                    textInput.focus();
                } else {
                    textInput.classList.remove('is-invalid');
                }
            });
        }

        initialized.add(container);
        container.setAttribute('data-pdtp-init', '1');
    }

    function initAll(root) {
        var scope = root || document;
        scope.querySelectorAll('.persian-datetime').forEach(function (el) {
            initContainer(el);
        });
    }

    document.addEventListener('DOMContentLoaded', function () {
        initAll(document);
        document.querySelectorAll('.modal').forEach(function (modal) {
            modal.addEventListener('shown.bs.modal', function () {
                initAll(modal);
            });
        });
    });

    window.initPersianDateTimePickers = initAll;
})();
