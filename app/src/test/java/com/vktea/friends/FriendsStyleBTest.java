package com.vktea.friends;

import static org.junit.Assert.*;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import androidx.recyclerview.widget.RecyclerView;
import com.vktea.R;
import com.vktea.ui.TeaActivity;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FriendsStyleBTest {
    @After public void cleanup() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void styledFriendKeepsProfileAndMessageActions() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", true).commit();
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            RecyclerView parent = new RecyclerView(controller.get());
            parent.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(parent.getContext()));
            AtomicInteger opened = new AtomicInteger(), messaged = new AtomicInteger();
            FriendsAdapter adapter = new FriendsAdapter(new FriendsAdapter.Listener() {
                @Override public void openProfile(Friend friend) { opened.incrementAndGet(); }
                @Override public void openChat(Friend friend) { messaged.incrementAndGet(); }
            });
            adapter.submit(Collections.singletonList(new Friend(1, "Имя", "", "", true, false, 0, 0, "")));
            FriendsAdapter.Holder holder = adapter.onCreateViewHolder(parent, 0);
            adapter.onBindViewHolder(holder, 0);
            assertTrue(holder.itemView.getClipToOutline());
            assertTrue(((ViewGroup.MarginLayoutParams) holder.itemView.getLayoutParams()).getMarginStart() > 0);
            assertEquals(View.GONE, ((ViewGroup) holder.itemView).getChildAt(1).getVisibility());
            holder.itemView.performClick(); holder.message.performClick();
            assertEquals(1, opened.get()); assertEquals(1, messaged.get());
            adapter.onViewRecycled(holder);
            assertFalse(holder.itemView.hasOnClickListeners());
        }
    }

    @Test public void classicFriendFollowsCoffeeWithoutSeparator() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            RecyclerView parent = new RecyclerView(controller.get());
            parent.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(parent.getContext()));
            FriendsAdapter adapter = new FriendsAdapter(new FriendsAdapter.Listener() {
                @Override public void openProfile(Friend friend) { }
                @Override public void openChat(Friend friend) { }
            });
            FriendsAdapter.Holder holder = adapter.onCreateViewHolder(parent, 0);
            assertFalse(holder.itemView.getClipToOutline());
            // Coffee user_item: строка без разделителя, имя в одну строку.
            assertEquals(View.GONE, ((ViewGroup) holder.itemView).getChildAt(1).getVisibility());
        }
    }
}
