package com.vktea.documents;

import static org.junit.Assert.*;
import android.content.Context;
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
import java.util.concurrent.atomic.AtomicLong;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class DocumentsStyleBTest {
    @After public void cleanup() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
    }
    @Test public void styledDocumentStillInvokesRealOpenCallback() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", true).commit();
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            RecyclerView parent = new RecyclerView(controller.get());
            parent.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(parent.getContext()));
            AtomicLong opened = new AtomicLong();
            DocumentsFragment.DocumentsAdapter adapter = new DocumentsFragment.DocumentsAdapter(item -> opened.set(item.id));
            adapter.replace(Collections.singletonList(new DocumentItem(42, 1, "Тест.pdf", "pdf", 1, "https://vk.com/doc1")));
            DocumentsFragment.DocumentsAdapter.Holder holder = adapter.onCreateViewHolder(parent, 0);
            adapter.onBindViewHolder(holder, 0);
            assertTrue(holder.itemView.getClipToOutline());
            assertTrue(((ViewGroup.MarginLayoutParams) holder.itemView.getLayoutParams()).getMarginStart() > 0);
            holder.itemView.performClick();
            assertEquals(42, opened.get());
        }
    }
}
