package com.vktea.feed;

import static org.junit.Assert.assertEquals;

import androidx.recyclerview.widget.RecyclerView;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FeedAdapterUpdateTest {
    private static final class Events extends RecyclerView.AdapterDataObserver {
        final List<String> events = new ArrayList<>();
        @Override public void onChanged() { events.add("all"); }
        @Override public void onItemRangeChanged(int start, int count) { events.add("change:" + start + ":" + count); }
        @Override public void onItemRangeInserted(int start, int count) { events.add("insert:" + start + ":" + count); }
        @Override public void onItemRangeRemoved(int start, int count) { events.add("remove:" + start + ":" + count); }
    }

    private Post post(long id) {
        return new Post(42, "Synthetic", null, "", 0, Collections.emptyList(),
                0, 0, 0, 0, false, Post.TYPE_POST, 42, id);
    }

    @Test public void wallChangesKeepHeaderAndNotifyExactRanges() {
        ProfileFragment fragment = new ProfileFragment();
        ProfileFragment.ProfileAdapter adapter = fragment.new ProfileAdapter();
        adapter.setProfile(new JSONObject());
        Events events = new Events(); adapter.registerAdapterDataObserver(events);
        adapter.setWall(Arrays.asList(post(1), post(2)));
        assertEquals(Collections.singletonList("insert:1:2"), events.events);
        events.events.clear();
        adapter.setWall(Collections.singletonList(post(3)));
        assertEquals(Arrays.asList("change:1:1", "remove:2:1"), events.events);
        assertEquals(2, adapter.getItemCount());
        events.events.clear();
        adapter.setWall(Collections.emptyList());
        assertEquals(Collections.singletonList("remove:1:1"), events.events);
        assertEquals(1, adapter.getItemCount());
    }

    @Test public void commentsNotifyOnlyRowsAfterThePost() {
        PostActivity activity = Robolectric.buildActivity(PostActivity.class).get();
        ReflectionHelpers.setField(activity, "post", post(1));
        PostActivity.PostAdapter adapter = activity.new PostAdapter();
        Events events = new Events(); adapter.registerAdapterDataObserver(events);
        PostActivity.Comment first = new PostActivity.Comment(1, 42, "A", "", "A", 0, 0, false);
        PostActivity.Comment second = new PostActivity.Comment(2, 42, "B", "", "B", 0, 0, false);
        adapter.setComments(Arrays.asList(first, second));
        assertEquals(Collections.singletonList("insert:1:2"), events.events);
        events.events.clear();
        adapter.setComments(Collections.singletonList(second));
        assertEquals(Arrays.asList("change:1:1", "remove:2:1"), events.events);
        assertEquals(2, adapter.getItemCount());
    }
}
