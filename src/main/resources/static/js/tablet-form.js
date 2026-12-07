/**
 * Shows the SIM block and the APK version only when the tablet form says they apply.
 * Hidden inputs still post; the server drops a SIM or a version the choice no longer asks for.
 */
(function () {
    function sync(root) {
        var sim = root.querySelector('[data-tablet-has-sim]');
        var channel = root.querySelector('[data-tablet-channel]');
        var simBlock = root.querySelector('[data-tablet-sim]');
        var versionBlock = root.querySelector('[data-tablet-version]');
        if (sim && simBlock) {
            simBlock.hidden = !sim.checked;
        }
        if (channel && versionBlock) {
            versionBlock.hidden = channel.value !== 'APK';
        }
    }

    function bind(root) {
        if (!root || root.dataset.tabletBound === '1') {
            if (root) {
                sync(root);
            }
            return;
        }
        root.dataset.tabletBound = '1';
        var sim = root.querySelector('[data-tablet-has-sim]');
        var channel = root.querySelector('[data-tablet-channel]');
        if (sim) {
            sim.addEventListener('change', function () { sync(root); });
        }
        if (channel) {
            channel.addEventListener('change', function () { sync(root); });
        }
        sync(root);
    }

    document.querySelectorAll('[data-tablet-form]').forEach(bind);
    document.addEventListener('shown.bs.modal', function (event) {
        var form = event.target.querySelector('[data-tablet-form]');
        if (form) {
            bind(form);
        }
    });
})();
