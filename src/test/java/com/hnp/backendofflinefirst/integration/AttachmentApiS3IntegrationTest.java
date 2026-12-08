package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.support.SeaweedFsTestStore;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

/**
 * Every attachment API test again, with the bytes in a SeaweedFS bucket instead of on disk: upload,
 * the content check, download, a {@code Range} answered with {@code 206}, delete, a missing object
 * answered with {@code 409}, evidence of a voided sync, form files and corrections. The application
 * must not behave differently in anything a client can see when only {@code app.storage.type}
 * changes.
 */
class AttachmentApiS3IntegrationTest extends AttachmentApiIntegrationTest {

    @DynamicPropertySource
    static void useSeaweedFs(DynamicPropertyRegistry registry) {
        SeaweedFsTestStore.useAsAttachmentStore(registry, "api-" + UUID.randomUUID() + "/");
    }
}
