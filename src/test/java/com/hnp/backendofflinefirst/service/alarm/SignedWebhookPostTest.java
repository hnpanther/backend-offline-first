package com.hnp.backendofflinefirst.service.alarm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** What a receiver that misbehaves on the wire may cost the one thread that delivers to all of them. */
class SignedWebhookPostTest {

    private static SignedWebhookPost.Response sendTo(String answer, int keepBodyBytes) throws Exception {
        AlarmSettings settings = new AlarmSettings();
        org.springframework.test.util.ReflectionTestUtils.setField(settings, "connectTimeoutMs", 500);
        org.springframework.test.util.ReflectionTestUtils.setField(settings, "requestTimeoutMs", 700);
        SignedWebhookPost post = new SignedWebhookPost(settings, new AlarmWebhookTargetPolicy("127.0.0.1", false));
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread receiver = Thread.ofVirtual().start(() -> {
                try (Socket socket = server.accept()) {
                    OutputStream out = socket.getOutputStream();
                    out.write(answer.getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    // Holds the connection open and sends nothing more.
                    Thread.sleep(60_000);
                } catch (Exception ignored) {
                    // The test is over.
                }
            });
            try {
                return post.send(new SignedWebhookPost.Request("http://127.0.0.1:" + server.getLocalPort() + "/hook",
                        "event-1", "TEST", "{}".getBytes(StandardCharsets.UTF_8), "secret", null, "test"), keepBodyBytes);
            } finally {
                receiver.interrupt();
            }
        }
    }

    @Test
    @Timeout(20)
    @DisplayName("a receiver that answers and then stalls inside the body is given up within the request's time")
    void aBodyThatNeverEndsIsGivenUp() throws Exception {
        long started = System.nanoTime();
        SignedWebhookPost.Response response =
                sendTo("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 50\r\n\r\n{\"id\":", 1000);

        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(5_000);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.delivered()).as("its answer is wanted, so it is asked again under the same event id").isFalse();
        assertThat(response.body()).as("half an answer is not read as one").isEmpty();
        assertThat(sendTo("HTTP/1.1 200 OK\r\nContent-Length: 50\r\n\r\n{", 0).delivered())
                .as("an alarm's receiver is asked for its status only").isTrue();
    }

    @Test
    @Timeout(20)
    @DisplayName("a receiver that never answers is a failure that is tried again")
    void noAnswerIsAFailure() throws Exception {
        SignedWebhookPost.Response response = sendTo("", 1000);
        assertThat(response.delivered()).isFalse();
        assertThat(response.statusCode()).isNull();
    }

    @Test
    @Timeout(20)
    @DisplayName("a complete answer is read whole although the connection stays open")
    void aCompleteAnswerIsRead() throws Exception {
        SignedWebhookPost.Response response = sendTo("HTTP/1.1 200 OK\r\nContent-Length: 8\r\n\r\n{\"id\":7}", 1000);
        assertThat(new String(response.body(), StandardCharsets.US_ASCII)).isEqualTo("{\"id\":7}");
    }
}
