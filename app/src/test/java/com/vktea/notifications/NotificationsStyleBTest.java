package com.vktea.notifications;

import static org.junit.Assert.*;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import androidx.recyclerview.widget.RecyclerView;
import com.vktea.ui.TeaActivity;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class NotificationsStyleBTest {
    @After public void cleanup() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
    }
    @Test public void styledNotificationKeepsItsNavigationTarget() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", true).commit();
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            RecyclerView parent = new RecyclerView(controller.get());
            parent.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(parent.getContext()));
            AtomicReference<NotificationEvent> opened = new AtomicReference<>();
            NotificationEvent event = new NotificationEvent("like", 1, "Алина", "", "", "", "");
            NotificationsAdapter adapter = new NotificationsAdapter(opened::set);
            adapter.submit(Collections.singletonList(event));
            NotificationsAdapter.Holder holder = adapter.onCreateViewHolder(parent, 0);
            adapter.onBindViewHolder(holder, 0);
            assertTrue(holder.itemView.getClipToOutline());
            assertEquals(View.GONE, ((ViewGroup) holder.itemView).getChildAt(1).getVisibility());
            holder.itemView.performClick();
            assertSame(event, opened.get());
        }
    }
}
