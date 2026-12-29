package com.vktea.msg.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.msg.ChatActivity;
import com.vktea.msg.ChatMessage;
import com.vktea.msg.info.ChatInfoModels.Page;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Поиск по переписке без сети: печать не сыплет запросами, результат открывает чат на найденном сообщении. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ChatSearchActivityTest {
    private static final long PEER = ChatInfoFixtures.PEER;
    private ActivityController<TestActivity> controller;
    private TestActivity activity;
    private FakeChatInfoRepository repository;

    @Before public void session() {
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-chat-search-token", "42");
        controller = Robolectric.buildActivity(TestActivity.class, new Intent(RuntimeEnvironment.getApplication(),
                TestActivity.class).putExtra(ChatSearchActivity.EXTRA_PEER_ID, PEER)
                .putExtra(ChatSearchActivity.EXTRA_TITLE, "Synthetic room")).setup();
        activity = controller.get();
        repository = activity.fake;
    }

    @After public void close() {
        controller.close();
        Session.clear(RuntimeEnvironment.getApplication());
    }

    private EditText input() { return activity.findViewById(R.id.chat_search_input); }
    private TextView state() { return activity.findViewById(R.id.chat_search_state); }

    private RecyclerView list() {
        RecyclerView list = activity.findViewById(R.id.chat_search_list);
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 1080, 1920);
        return list;
    }

    private void type(String text) {
        input().setText(text);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
    }

    /** @param ids в порядке ответа VK (сначала свежие); входящие имеют чётный id, мои нечётный. */
    private void answer(long... ids) throws Exception {
        StringBuilder items = new StringBuilder();
        for (long id : ids) {
            boolean own = id % 2 == 1;
            if (items.length() > 0) items.append(',');
            items.append("{\"id\":").append(id).append(",\"from_id\":").append(own ? 42 : 7)
                    .append(",\"date\":1000,\"text\":\"Synthetic ").append(id).append("\",\"out\":")
                    .append(own ? 1 : 0).append("}");
        }
        JSONObject response = new JSONObject("{\"response\":{\"count\":" + ids.length + ",\"items\":[" + items
                + "],\"profiles\":[{\"id\":42,\"first_name\":\"Me\",\"last_name\":\"Tester\"},"
                + "{\"id\":7,\"first_name\":\"Peer\",\"last_name\":\"Tester\"}]}}");
        // Тот же разбор, что и в настоящем репозитории: сначала свежие.
        repository.search.success(ChatInfoParser.search(response, PEER, 0));
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void typingWaitsForAPauseAndSendsOneRequest() {
        input().setText("re");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
        input().setText("report");
        assertEquals(0, repository.count("search"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
        assertEquals(1, repository.count("search"));
        assertEquals("search report 0", repository.last());
        assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_search_progress).getVisibility());
    }

    @Test public void theHintNamesTheChat() {
        assertEquals(activity.getString(R.string.chat_search_hint, "Synthetic room"), input().getHint().toString());
    }

    @Test public void theKeyboardSearchKeyRunsAtOnce() {
        input().setText("now");
        input().onEditorAction(EditorInfo.IME_ACTION_SEARCH);
        assertEquals(1, repository.count("search"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
        assertEquals(1, repository.count("search"));
    }

    @Test public void resultsOpenTheChatAtTheFoundMessage() throws Exception {
        type("synthetic");
        // VK отдаёт найденные сообщения от свежих к старым, как и история.
        answer(5, 4);
        RecyclerView list = list();
        assertEquals(2, list.getAdapter().getItemCount());
        assertEquals(View.GONE, state().getVisibility());
        // Здесь экран настоящий: проверяем и сам переход, и его параметры.
        activity.forward = true;
        list.getChildAt(0).findViewById(R.id.msg_wrap).performClick();
        assertEquals(1, activity.opened.size());
        assertEquals(5L, activity.opened.get(0).id);
        Intent chat = shadowOf(activity).getNextStartedActivity();
        assertEquals(ChatActivity.class.getName(), chat.getComponent().getClassName());
        assertEquals(PEER, chat.getLongExtra(ChatActivity.EXTRA_PEER_ID, 0));
        assertEquals(5L, chat.getLongExtra(ChatActivity.EXTRA_MESSAGE_ID, 0));
        assertEquals("Synthetic room", chat.getStringExtra(ChatActivity.EXTRA_TITLE));
    }

    @Test public void aTapOnTheSenderOpensTheirProfile() throws Exception {
        type("synthetic");
        answer(4);
        list().getChildAt(0).findViewById(R.id.msg_sender_photo).performClick();
        assertEquals(Long.valueOf(7), activity.profile);
    }

    @Test public void nothingFoundIsExplainedAndAnEmptyQueryAsksNothing() throws Exception {
        assertEquals(activity.getString(R.string.chat_search_prompt), state().getText().toString());
        type("quiet");
        answer();
        assertEquals(activity.getString(R.string.chat_search_nothing), state().getText().toString());
        input().setText("");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
        assertEquals(1, repository.count("search"));
        assertEquals(activity.getString(R.string.chat_search_prompt), state().getText().toString());
        assertEquals(View.GONE, activity.findViewById(R.id.chat_search_retry).getVisibility());
    }

    @Test public void aRefusalShowsItsCodeAndRetryAsksAgain() {
        type("fail");
        repository.search.error(ChatInfoFixtures.api(15));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(View.VISIBLE, state().getVisibility());
        assertTrue(state().getText().toString().contains("15"));
        View retry = activity.findViewById(R.id.chat_search_retry);
        assertEquals(View.VISIBLE, retry.getVisibility());
        retry.performClick();
        assertEquals(2, repository.count("search"));
        assertEquals("search fail 0", repository.last());
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    public static class TestActivity extends ChatSearchActivity {
        final FakeChatInfoRepository fake = new FakeChatInfoRepository();
        final List<ChatMessage> opened = new ArrayList<>();
        Long profile;
        /** Пропускать переход дальше, как это делает настоящий экран. */
        boolean forward;
        @Override protected ChatInfoRepository createRepository() { return fake; }
        @Override protected void openMessage(ChatMessage message) {
            opened.add(message);
            if (forward) super.openMessage(message);
        }
        @Override protected void openProfile(long userId) { profile = userId; }
    }
}
