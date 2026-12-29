package com.vktea.msg;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Редактирование не должно терять вложения и пересылки сообщения. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class MessageForwarderEditTest {
    @Test public void editResendsMediaAndAsksToKeepForwards() throws Exception {
        Map<String, String> fields = edit(message(true, true), "Edited text");
        assertEquals("42", fields.get("peer_id"));
        assertEquals("15", fields.get("message_id"));
        assertEquals("Edited text", fields.get("message"));
        assertEquals("photo-91_73_key,doc42_5", fields.get("attachment"));
        assertEquals("1", fields.get("keep_forward_messages"));
    }

    @Test public void plainTextEditSendsNeitherAttachmentsNorForwardFlag() throws Exception {
        Map<String, String> fields = edit(message(false, false), "Edited text");
        assertEquals("15", fields.get("message_id"));
        assertFalse(fields.containsKey("attachment"));
        assertFalse(fields.containsKey("keep_forward_messages"));
    }

    private static ChatMessage message(boolean attachments, boolean forwards) {
        return new ChatMessage(15, true, 42, "", "", "Original", System.currentTimeMillis() / 1000L,
                attachments ? Arrays.asList(
                        new ChatAttachment("photo", "Photo", "", "", "", 0, 0, 0, 73, -91, "key"),
                        new ChatAttachment("link", "Link", "", "", "https://example.com", 0, 0, 0, 0, 0, null),
                        new ChatAttachment("doc", "Doc", "", "", "", 0, 0, 0, 5, 42, ""))
                        : Collections.emptyList(),
                -1,
                forwards ? Collections.singletonList(
                        new ChatMessage(9, false, 7, "Author", "", "Fwd", 1, Collections.emptyList()))
                        : Collections.emptyList(),
                null);
    }

    private static Map<String, String> edit(ChatMessage message, String text) throws Exception {
        AtomicReference<Request> captured = new AtomicReference<>();
        AtomicInteger failures = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            captured.set(chain.request());
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("Synthetic").body(ResponseBody.create(
                            MediaType.get("application/json"), "{\"response\":1}")).build();
        }).build();
        MessageForwarder forwarder = new MessageForwarder(client,
                HttpUrl.get("https://synthetic.invalid/"),
                () -> new MessageForwarder.Credentials("synthetic-token", "", "42"));
        try {
            forwarder.editMessage(42, message, text, new MessageForwarder.Callback() {
                @Override public void complete(JSONObject result) { }
                @Override public void failed() { failures.incrementAndGet(); }
            });
            for (int i = 0; i < 300 && captured.get() == null; i++) {
                Thread.sleep(10);
                shadowOf(Looper.getMainLooper()).idle();
            }
            shadowOf(Looper.getMainLooper()).idle();
        } finally {
            forwarder.close();
        }
        assertNotNull("request was not sent", captured.get());
        assertEquals("/method/messages.edit", captured.get().url().encodedPath());
        FormBody body = (FormBody) captured.get().body();
        Map<String, String> fields = new HashMap<>();
        for (int i = 0; i < body.size(); i++) fields.put(body.name(i), body.value(i));
        return fields;
    }
}
