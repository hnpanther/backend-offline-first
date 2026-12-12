/*
 * The panel's viewer for reference documents (V60, roadmap §61 A): a PDF through pdf.js, and since
 * V64 a JPG or PNG picture as an image (`data-document-type`, the type the server proved at upload).
 *
 * pdf.js is bundled under /vendor/pdfjs (the legacy build: an air-gapped plant's browsers are not
 * the newest), so nothing is fetched from the internet. It is imported only when a document is
 * first opened, so a page that lists documents costs nothing until somebody reads one.
 *
 * What it deliberately does not do: no text layer, no annotation layer, no form fields, no
 * scripting — pages are drawn onto canvases, so a link inside a PDF cannot be followed and
 * nothing in the file runs. pdf.js fetches the bytes with `Range` requests, so page 1 of a large
 * manual appears before the rest has arrived.
 *
 * Any element with `data-reference-document` and `data-document-url` opens it — including ones
 * that arrive later in a fetched fragment (the fill page's per-asset dialog), because the click is
 * caught on the document, not on the button.
 */
const modalEl = document.getElementById('referenceDocumentViewer');

if (modalEl) {
    const base = new URL(modalEl.dataset.pdfjsBase || '/vendor/pdfjs/', window.location.href);
    const titleEl = modalEl.querySelector('[data-viewer-title]');
    const statusEl = modalEl.querySelector('[data-viewer-status]');
    const pagesHost = modalEl.querySelector('[data-viewer-pages-host]');
    const pagesLabel = modalEl.querySelector('[data-viewer-pages]');
    const zoomLabel = modalEl.querySelector('[data-viewer-zoom-label]');
    const body = modalEl.querySelector('[data-viewer-body]');

    const ZOOM_STEPS = [0.5, 0.75, 1, 1.25, 1.5, 2, 3];
    let zoomIndex = 2;
    let pdfjs = null;
    let loadingTask = null;
    let pdfDocument = null;
    let observer = null;
    let image = null;
    let generation = 0;
    const renderTasks = new Set();

    const faNumber = (n) => Number(n).toLocaleString('fa-IR');

    function setStatus(text, isError) {
        statusEl.textContent = text || '';
        statusEl.hidden = !text;
        statusEl.classList.toggle('is-error', Boolean(isError));
    }

    async function loadLibrary() {
        if (!pdfjs) {
            pdfjs = await import(new URL('pdf.min.mjs', base).href);
            pdfjs.GlobalWorkerOptions.workerSrc = new URL('pdf.worker.min.mjs', base).href;
        }
        return pdfjs;
    }

    /** The operator's sentence for a failure; the technical one stays in the console. */
    function messageFor(error) {
        const name = error && error.name;
        const status = error && typeof error.status === 'number' ? error.status : null;
        if (name === 'PasswordException') return 'این سند رمز دارد و در برنامه باز نمی‌شود.';
        if (name === 'InvalidPDFException') return 'فایل این سند خراب است یا PDF نیست.';
        if (name === 'InvalidImage') return 'فایل این تصویر خراب است و نمایش داده نمی‌شود.';
        if (status === 403) return 'دسترسی به این سند را ندارید.';
        if (status === 503) return 'فضای ذخیره‌سازی فایل در دسترس نیست. چند دقیقه بعد دوباره تلاش کنید.';
        if (status === 404 || name === 'MissingPDFException') return 'این سند دیگر منتشر نیست یا پیدا نشد.';
        if (status === 0 || name === 'UnexpectedResponseException' || (error && /fetch|network/i.test(String(error.message)))) {
            return 'ارتباط با سرور برقرار نشد؛ سند فقط با اتصال به سرور باز می‌شود.';
        }
        return 'باز کردن سند ممکن نشد.';
    }

    function cancelRendering() {
        renderTasks.forEach((task) => { try { task.cancel(); } catch (ignored) { /* already done */ } });
        renderTasks.clear();
        if (observer) {
            observer.disconnect();
            observer = null;
        }
    }

    function reset() {
        generation += 1;
        cancelRendering();
        pagesHost.replaceChildren();
        pagesLabel.textContent = '';
        if (loadingTask) {
            loadingTask.destroy();
            loadingTask = null;
        }
        pdfDocument = null;
        image = null;
    }

    function isImageType(type) {
        return type === 'image/jpeg' || type === 'image/png';
    }

    /** The picture at the zoom step: fitted to the width (never enlarged past its own size), then scaled. */
    function layoutImage() {
        if (!image || !image.naturalWidth) return;
        const available = Math.max(240, body.clientWidth - 32);
        const fit = Math.min(1, available / image.naturalWidth);
        image.style.width = Math.floor(image.naturalWidth * fit * ZOOM_STEPS[zoomIndex]) + 'px';
        zoomLabel.textContent = faNumber(Math.round(ZOOM_STEPS[zoomIndex] * 100)) + '٪';
    }

    /**
     * An image element cannot say why it failed, so a failure asks the same URL once more with
     * HEAD: a status names the reason (403, 404, 503), a 200 means the bytes are not a picture the
     * browser can draw, and no answer at all means the server is unreachable.
     */
    function openImage(url, title, mine) {
        const img = document.createElement('img');
        img.className = 'reference-viewer-image';
        img.alt = title || 'سند';
        img.decoding = 'async';
        img.addEventListener('load', () => {
            if (mine !== generation) return;
            image = img;
            pagesHost.replaceChildren(img);
            setStatus('');
            layoutImage();
        });
        img.addEventListener('error', async () => {
            if (mine !== generation) return;
            let failure = { status: 0 };
            try {
                const response = await fetch(url, { method: 'HEAD', credentials: 'same-origin', cache: 'no-store' });
                failure = response.ok ? { name: 'InvalidImage' } : { status: response.status };
            } catch (ignored) { /* unreachable: status 0 */ }
            if (mine !== generation) return;
            console.warn('Reference document image could not be shown', failure);
            setStatus(messageFor(failure), true);
        });
        img.src = url;
    }

    async function renderPage(holder, mine) {
        if (holder.dataset.rendered === String(zoomIndex) || !pdfDocument) return;
        holder.dataset.rendered = String(zoomIndex);
        const page = await pdfDocument.getPage(Number(holder.dataset.page));
        if (mine !== generation) return;
        const viewport = page.getViewport({ scale: Number(holder.dataset.scale) });
        const ratio = window.devicePixelRatio || 1;
        const pixels = page.getViewport({ scale: Number(holder.dataset.scale) * ratio });
        const canvas = document.createElement('canvas');
        canvas.width = Math.floor(pixels.width);
        canvas.height = Math.floor(pixels.height);
        canvas.style.width = Math.floor(viewport.width) + 'px';
        canvas.style.height = Math.floor(viewport.height) + 'px';
        canvas.setAttribute('aria-label', 'صفحه ' + faNumber(holder.dataset.page));
        const task = page.render({ canvas, viewport: pixels });
        renderTasks.add(task);
        try {
            await task.promise;
            if (mine === generation) holder.replaceChildren(canvas);
        } catch (error) {
            if (error && error.name !== 'RenderingCancelledException') {
                holder.dataset.rendered = '';
                console.warn('Reference document page could not be drawn', error);
            }
        } finally {
            renderTasks.delete(task);
        }
    }

    /** One placeholder per page, sized from page 1; a page is drawn when it nears the screen. */
    async function layoutPages(mine) {
        cancelRendering();
        pagesHost.replaceChildren();
        const first = await pdfDocument.getPage(1);
        if (mine !== generation) return;
        const natural = first.getViewport({ scale: 1 });
        const available = Math.max(240, body.clientWidth - 32);
        const scale = (available / natural.width) * ZOOM_STEPS[zoomIndex];
        zoomLabel.textContent = faNumber(Math.round(ZOOM_STEPS[zoomIndex] * 100)) + '٪';
        observer = new IntersectionObserver((entries) => {
            entries.forEach((entry) => {
                if (entry.isIntersecting) renderPage(entry.target, mine);
            });
        }, { root: body, rootMargin: '600px 0px' });
        for (let n = 1; n <= pdfDocument.numPages; n += 1) {
            const holder = document.createElement('div');
            holder.className = 'reference-viewer-page';
            holder.dataset.page = String(n);
            holder.dataset.scale = String(scale);
            holder.style.width = Math.floor(natural.width * scale) + 'px';
            holder.style.minHeight = Math.floor(natural.height * scale) + 'px';
            pagesHost.appendChild(holder);
            observer.observe(holder);
        }
    }

    async function open(url, title, type) {
        reset();
        const mine = generation;
        titleEl.textContent = title || 'سند';
        setStatus('در حال باز کردن سند…');
        window.bootstrap.Modal.getOrCreateInstance(modalEl).show();
        if (isImageType(type)) {
            openImage(url, title, mine);
            return;
        }
        try {
            const lib = await loadLibrary();
            if (mine !== generation) return;
            loadingTask = lib.getDocument({
                url,
                withCredentials: true,
                disableAutoFetch: true,
                rangeChunkSize: 256 * 1024,
                enableXfa: false,
                cMapUrl: new URL('cmaps/', base).href,
                cMapPacked: true,
                standardFontDataUrl: new URL('standard_fonts/', base).href,
                wasmUrl: new URL('wasm/', base).href,
                iccUrl: new URL('iccs/', base).href
            });
            pdfDocument = await loadingTask.promise;
            if (mine !== generation) return;
            pagesLabel.textContent = faNumber(pdfDocument.numPages) + ' صفحه';
            setStatus('');
            await layoutPages(mine);
        } catch (error) {
            if (mine !== generation) return;
            console.warn('Reference document could not be opened', error);
            setStatus(messageFor(error), true);
        }
    }

    document.addEventListener('click', (event) => {
        const trigger = event.target.closest('[data-reference-document]');
        if (!trigger || !trigger.dataset.documentUrl) return;
        event.preventDefault();
        open(trigger.dataset.documentUrl, trigger.dataset.documentTitle, trigger.dataset.documentType);
    });

    modalEl.querySelectorAll('[data-viewer-zoom]').forEach((button) => {
        button.addEventListener('click', () => {
            if (!pdfDocument && !image) return;
            const step = button.dataset.viewerZoom === 'in' ? 1 : -1;
            const next = Math.min(ZOOM_STEPS.length - 1, Math.max(0, zoomIndex + step));
            if (next === zoomIndex) return;
            zoomIndex = next;
            if (image) layoutImage();
            else layoutPages(generation);
        });
    });

    modalEl.addEventListener('hidden.bs.modal', () => {
        reset();
        setStatus('');
    });
}
