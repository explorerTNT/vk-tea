package com.vktea;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Measures the actual layouts without starting a session or making VK requests. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w360dp-h720dp")
public class ToolbarHeightConsistencyTest {
    @Test public void toolbarHeightMatchesAcrossMainChatPostAndOtherScreens() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        View main = inflate(context, R.layout.activity_main);
        int expected = main.findViewById(R.id.main_toolbar).getHeight();
        assertTrue(expected > 0);

        View chat = inflate(context, R.layout.activity_chat);
        ViewGroup chatToolbar = chat.findViewById(R.id.chat_toolbar);
        assertEquals(expected, chatToolbar.getHeight());

        TextView status = chat.findViewById(R.id.chat_peer_status);
        status.setText("Synthetic online status");
        status.setVisibility(View.VISIBLE);
        layout(chat);
        assertEquals(expected, chatToolbar.getHeight());
        Rect bounds = new Rect(0, 0, status.getWidth(), status.getHeight());
        chatToolbar.offsetDescendantRectToMyCoords(status, bounds);
        assertTrue("The status must remain inside the toolbar", bounds.top >= 0 && bounds.bottom <= expected);

        assertHeight(context, R.layout.activity_post, R.id.post_toolbar, expected);
        assertHeight(context, R.layout.activity_new_post, R.id.newpost_toolbar, expected);
        assertHeight(context, R.layout.activity_photo_discussion, R.id.discussion_toolbar, expected);
        assertHeight(context, R.layout.activity_search, R.id.search_toolbar, expected);
    }

    @Test public void chatNameAndStatusRemainReadableWithLargeSystemFont() {
        Context application = RuntimeEnvironment.getApplication();
        Configuration configuration = new Configuration(application.getResources().getConfiguration());
        configuration.fontScale = 2f;
        Context context = new ContextThemeWrapper(application.createConfigurationContext(configuration), R.style.Theme_VKTea);
        View main = inflate(context, R.layout.activity_main);
        int expected = main.findViewById(R.id.main_toolbar).getHeight();
        View chat = inflate(context, R.layout.activity_chat);
        TextView name = chat.findViewById(R.id.chat_peer_name);
        TextView status = chat.findViewById(R.id.chat_peer_status);
        name.setText("Synthetic conversation");
        status.setText("Online");
        status.setVisibility(View.VISIBLE);
        layout(chat);
        ViewGroup chatToolbar = chat.findViewById(R.id.chat_toolbar);
        assertEquals(expected, chatToolbar.getHeight());
        assertTrue("Name needs visible horizontal space", name.getWidth() > 0);
        assertTrue("Name should fit vertically", name.getLineHeight() <= name.getHeight());
        assertTrue("Status needs visible horizontal space", status.getWidth() > 0);
        assertTrue("Status should fit vertically", status.getLineHeight() <= status.getHeight());
        assertInsideToolbar(chatToolbar, name, expected);
        assertInsideToolbar(chatToolbar, status, expected);
        assertHeight(context, R.layout.activity_post, R.id.post_toolbar, expected);
        assertHeight(context, R.layout.activity_new_post, R.id.newpost_toolbar, expected);
        assertHeight(context, R.layout.activity_photo_discussion, R.id.discussion_toolbar, expected);
        assertHeight(context, R.layout.activity_search, R.id.search_toolbar, expected);
    }

    private static void assertHeight(Context context, int layout, int toolbar, int expected) {
        assertEquals(expected, inflate(context, layout).findViewById(toolbar).getHeight());
    }

    private static void assertInsideToolbar(ViewGroup toolbar, View child, int expected) {
        Rect bounds = new Rect(0, 0, child.getWidth(), child.getHeight());
        toolbar.offsetDescendantRectToMyCoords(child, bounds);
        assertTrue("Text must remain within the toolbar", bounds.top >= 0 && bounds.bottom <= expected);
    }

    private static View inflate(Context context, int layout) {
        View root = LayoutInflater.from(context).inflate(layout, null, false);
        layout(root);
        return root;
    }

    private static void layout(View root) {
        int width = Math.round(360 * root.getResources().getDisplayMetrics().density);
        int height = Math.round(720 * root.getResources().getDisplayMetrics().density);
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, width, height);
    }
}
