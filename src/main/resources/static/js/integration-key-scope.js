// The scope dialog is one form for every key: the row's button carries the key's action
// URL and its current scope, and the boxes are ticked from those before it opens. The
// form is rendered with th:action so Thymeleaf adds its CSRF field; only the action
// changes here.
//
// The form list (V68) is only in force under «فرم‌های انتخاب‌شده», so its boxes are disabled
// under the other two choices — on the issue form and in the dialog alike. A disabled box
// does not post, which is also what the server would do with it.
function syncFormScope(container) {
    var selected = container.querySelector('input.scope-form-mode[value="SELECTED"]');
    var on = !!(selected && selected.checked);
    container.querySelectorAll('input.scope-form').forEach(function (box) {
        box.disabled = !on;
    });
}

document.querySelectorAll('.js-form-scope').forEach(function (container) {
    container.querySelectorAll('input.scope-form-mode').forEach(function (radio) {
        radio.addEventListener('change', function () { syncFormScope(container); });
    });
    syncFormScope(container);
});

document.querySelectorAll('.js-edit-scope').forEach(function (button) {
    button.addEventListener('click', function () {
        var form = document.getElementById('scopeForm');
        var modalEl = document.getElementById('scopeModal');
        if (!form || !modalEl) return;
        form.setAttribute('action', button.dataset.action);
        document.getElementById('scopeModalClient').textContent = button.dataset.client || '';
        var categories = (button.dataset.categories || '').split(' ').filter(Boolean);
        var statuses = (button.dataset.statuses || '').split(' ').filter(Boolean);
        var formMode = button.dataset.formScope || 'NONE';
        var forms = (button.dataset.forms || '').split(' ').filter(Boolean);
        form.querySelectorAll('input.scope-category').forEach(function (box) {
            box.checked = categories.indexOf(box.value) !== -1;
        });
        form.querySelectorAll('input.scope-status').forEach(function (box) {
            box.checked = statuses.indexOf(box.value) !== -1;
        });
        form.querySelectorAll('input.scope-form-mode').forEach(function (radio) {
            radio.checked = radio.value === formMode;
        });
        form.querySelectorAll('input.scope-form').forEach(function (box) {
            box.checked = forms.indexOf(box.value) !== -1;
        });
        // The attachment grant (V69): 'yes' / 'no' rather than a boolean string, so nothing on the
        // way can read «false» as true.
        var attachmentBox = form.querySelector('input.scope-attachment-access');
        if (attachmentBox) attachmentBox.checked = button.dataset.attachmentAccess === 'yes';
        // V71: the status-report grant, the same 'yes' / 'no' shape.
        var needStatusBox = form.querySelector('input.scope-need-status-write');
        if (needStatusBox) needStatusBox.checked = button.dataset.needStatusWrite === 'yes';
        var formScope = form.querySelector('.js-form-scope');
        if (formScope) syncFormScope(formScope);
        bootstrap.Modal.getOrCreateInstance(modalEl).show();
    });
});
