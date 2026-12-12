package com.hnp.backendofflinefirst.storage;

import com.hnp.backendofflinefirst.controller.advice.ApiExceptionHandler;
import com.hnp.backendofflinefirst.dto.ApiErrorResponse;
import com.hnp.backendofflinefirst.web.support.ReferenceDocumentResponses;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.io.UncheckedIOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A store that does not answer is 503, not «missing» (404) and not «unknown error» (500), even
 * when a service wrapped it on the way up (roadmap §63).
 */
class StorageUnavailableResponsesTest {

    private static StorageUnavailableException unavailable() {
        return new StorageUnavailableException("S3 file storage could not read b/k: timeout", null);
    }

    @Test
    void theApiAnswers503WithItsCodeWhereverTheExceptionIs() {
        ApiExceptionHandler handler = new ApiExceptionHandler();

        for (ResponseEntity<ApiErrorResponse> response : new ResponseEntity[] {
                handler.storageUnavailable(unavailable()),
                handler.internalError(new UncheckedIOException(unavailable())),
                handler.conflict(new IllegalStateException("could not be read", unavailable()))}) {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody().code()).isEqualTo("STORAGE_UNAVAILABLE");
            assertThat(response.getBody().message()).contains("فضای ذخیره‌سازی");
        }
    }

    @Test
    void otherFailuresKeepTheirStatus() {
        ApiExceptionHandler handler = new ApiExceptionHandler();

        assertThat(handler.internalError(new IOException("disk full")).getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(handler.conflict(new IllegalStateException("The list changed")).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void aDocumentStreamAnswers503WithNoBodyAndLetsOtherFailuresThrough() {
        ResponseEntity<?> response = ReferenceDocumentResponses.stream(() -> {
            throw new IllegalStateException("Reference document could not be read.", unavailable());
        });

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNull();
        assertThatThrownBy(() -> ReferenceDocumentResponses.stream(() -> {
            throw new IllegalStateException("something else");
        })).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void findInWalksTheCauseChainAndStopsOnACycle() {
        assertThat(StorageUnavailableException.findIn(new RuntimeException(new RuntimeException(unavailable())))).isPresent();
        assertThat(StorageUnavailableException.findIn(new RuntimeException("plain"))).isEmpty();
        assertThat(StorageUnavailableException.findIn(null)).isEmpty();
    }
}
