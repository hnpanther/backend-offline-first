-- Reference documents may be a JPG or PNG picture as well as a PDF (2026-12-12).
--
-- A nameplate photo or a scanned P&ID sheet is often an image, and converting it to PDF first
-- was a step every administrator had to take by hand. The type is the one the file's own
-- signature proved at upload (ReferenceDocumentStorage.detectType), never the declared type or
-- the file name; the panel and the tablet show a picture as an image and a PDF in the bundled
-- viewer.
--
-- Only the CHECK changes. Every existing row is application/pdf and stays valid.
ALTER TABLE reference_documents DROP CONSTRAINT ck_reference_documents_pdf;
ALTER TABLE reference_documents
    ADD CONSTRAINT ck_reference_documents_type
        CHECK (mime_type IN ('application/pdf', 'image/jpeg', 'image/png'));
