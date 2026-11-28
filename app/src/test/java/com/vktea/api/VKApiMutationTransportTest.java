package com.vktea.api;

import static org.junit.Assert.assertEquals;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class VKApiMutationTransportTest {
    @Test public void serverRetryHintAndRedirectDoNotRepeatMutation() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        try (ServerSocket server = new ServerSocket()) {
            server.bind(new InetSocketAddress("127.0.0.1", 0));
            Thread worker = new Thread(() -> {
                try {
                    while (!server.isClosed()) {
                        try (Socket socket = server.accept()) {
                            BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                            String requestLine = input.readLine();
                            String line;
                            while ((line = input.readLine()) != null && !line.isEmpty()) { }
                            requests.incrementAndGet();
                            boolean redirect = requestLine != null && requestLine.contains("/redirect");
                            String headers = redirect ? "HTTP/1.1 302 Found\r\nLocation: /unavailable\r\n"
                                    : "HTTP/1.1 503 Unavailable\r\nRetry-After: 0\r\n";
                            OutputStream out = socket.getOutputStream();
                            out.write((headers + "Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            out.flush();
                        }
                    }
                } catch (java.io.IOException ignored) { /* Server closes after the test. */ }
            });
            worker.setDaemon(true);
            worker.start();
            OkHttpClient client = VKApi.mutationClient(new OkHttpClient());
            String base = "http://127.0.0.1:" + server.getLocalPort();
            try (Response response = client.newCall(new Request.Builder().url(base + "/unavailable").build()).execute()) {
                assertEquals(503, response.code());
            }
            assertEquals(1, requests.get());
            try (Response response = client.newCall(new Request.Builder().url(base + "/redirect").build()).execute()) {
                assertEquals(302, response.code());
            }
            assertEquals(2, requests.get());
        }
    }
}
