/**
 * Opens a list row's edit dialog without rendering the list again.
 *
 * A row's edit button is an ordinary link to the list with ?editId=, which the server answers by
 * rendering the whole page with the dialog open. Marked up as
 *
 *   <a href="/asset-entries?editId=5&classId=3"
 *      data-edit-fragment-url="/asset-entries/5/edit-form"
 *      data-edit-dialog="#editModal">
 *
 * the click instead fetches the form alone, puts it into the dialog's .modal-content and shows the
 * dialog. The list, its filters, its scroll position and its column choices stay as they were.
 *
 * The link stays the source of truth: whenever this cannot finish — no fetch, no Bootstrap, a
 * session that ended (the answer is the sign-in page after a redirect), a refusal, a network
 * failure — the browser follows the link, which is exactly the behaviour before this script.
 * A middle click or a modified click (a new tab) is never intercepted.
 *
 * The form's save still posts normally. The Referer is then the list page, so
 * ListStateRedirectInterceptor brings the user back to the same filtered page.
 *
 * Served from this origin and bound by data-* attributes only: nothing here needs an inline
 * script or handler (panel CSP, AGENTS.md §7). The fetched markup is rendered and escaped by the
 * server; the CSP would refuse any script inside it anyway.
 */
(function () {
    'use strict';

    var BUSY_CLASS = 'disabled';

    /** Whether this click is one the dialog should take over, rather than the browser. */
    function shouldIntercept(event, link) {
        if (!link || event.defaultPrevented) return false;
        if (event.button !== undefined && event.button !== 0) return false;
        if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return false;
        return Boolean(link.getAttribute('data-edit-fragment-url') && link.getAttribute('data-edit-dialog'));
    }

    function follow(link) {
        window.location.assign(link.href);
    }

    /**
     * Loads the form into the dialog and shows it, or follows the link.
     *
     * @returns {Promise<'dialog'|'followed'>} what happened, for the tests
     */
    function open(link) {
        var dialog = document.querySelector(link.getAttribute('data-edit-dialog'));
        var content = dialog ? dialog.querySelector('.modal-content') : null;
        var modal = window.bootstrap && window.bootstrap.Modal;
        if (!content || !modal || typeof window.fetch !== 'function') {
            follow(link);
            return Promise.resolve('followed');
        }
        if (link.getAttribute('aria-busy') === 'true') {
            return Promise.resolve('dialog');
        }
        link.setAttribute('aria-busy', 'true');
        link.classList.add(BUSY_CLASS);
        return window.fetch(link.getAttribute('data-edit-fragment-url'), {
            credentials: 'same-origin',
            headers: {'Accept': 'text/html'}
        }).then(function (response) {
            // A redirect here is the sign-in page or an error page, never the form.
            if (!response.ok || response.redirected) {
                throw new Error('edit form unavailable: ' + response.status);
            }
            return response.text();
        }).then(function (html) {
            content.innerHTML = html;
            if (window.ChoiceSearch) window.ChoiceSearch.enhance(content);
            // remote-select.js initialises the searchable selects on shown.bs.modal.
            modal.getOrCreateInstance(dialog).show();
            return 'dialog';
        }).catch(function () {
            follow(link);
            return 'followed';
        }).then(function (outcome) {
            link.removeAttribute('aria-busy');
            link.classList.remove(BUSY_CLASS);
            return outcome;
        });
    }

    document.addEventListener('click', function (event) {
        var link = event.target && event.target.closest
            ? event.target.closest('a[data-edit-fragment-url]')
            : null;
        if (!shouldIntercept(event, link)) return;
        event.preventDefault();
        open(link);
    });

    window.PanelEditDialog = {shouldIntercept: shouldIntercept, open: open};
})();
