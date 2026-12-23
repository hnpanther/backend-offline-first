/**
 * The standard printed page: printing waits for the pictures. A page printed while a photograph is
 * still arriving has a hole where the evidence should be, and nobody notices on paper.
 */
(function () {
    'use strict';

    const button = document.querySelector('[data-print-now]');
    const status = document.querySelector('[data-print-status]');
    const images = Array.from(document.querySelectorAll('[data-print-image]'));
    let missing = 0;

    function settled(image) {
        return new Promise((resolve) => {
            const done = () => {
                if (image.naturalWidth === 0) {
                    missing += 1;
                    image.classList.add('is-missing');
                    const note = document.createElement('span');
                    note.className = 'missing-image';
                    note.textContent = 'تصویر بارگذاری نشد';
                    image.after(note);
                }
                resolve();
            };
            if (image.complete) {
                done();
            } else {
                image.addEventListener('load', done, {once: true});
                image.addEventListener('error', done, {once: true});
            }
        });
    }

    button.addEventListener('click', () => window.print());

    const fonts = document.fonts ? document.fonts.ready : Promise.resolve();
    Promise.all([fonts, ...images.map(settled)]).then(() => {
        button.disabled = false;
        status.textContent = missing === 0 ? ''
            : missing + ' تصویر بارگذاری نشد؛ پیش از چاپ صفحه را تازه کنید.';
        status.classList.toggle('is-problem', missing > 0);
    });
})();
