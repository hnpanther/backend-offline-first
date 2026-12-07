/*
 * Length counter and preview for the field-hint textarea.
 * The server is the boundary (500 Unicode code points). This only shows the operator
 * the same count, and the preview is text — a hint that looks like HTML stays literal.
 */
(function () {
    function codePoints(value) {
        return Array.from(value).length;
    }

    function bind(root) {
        var area = root.querySelector('[data-field-help]');
        var count = root.querySelector('[data-field-help-count]');
        var preview = root.querySelector('[data-field-help-preview]');
        if (!area || !count || !preview) {
            return;
        }
        function paint() {
            var n = codePoints(area.value);
            count.textContent = n + ' / 500';
            count.classList.toggle('text-danger', n > 500);
            var shown = area.value.replace(/^\s+|\s+$/g, '');
            preview.textContent = shown;
            preview.classList.toggle('d-none', shown.length === 0);
        }
        area.addEventListener('input', paint);
        paint();
    }

    document.querySelectorAll('[data-field-help-editor]').forEach(bind);
    globalThis.fieldHelpCodePoints = codePoints;
})();
