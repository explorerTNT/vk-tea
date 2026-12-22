package com.vktea.feed;

import static org.junit.Assert.*;
import com.google.android.material.tabs.TabLayout;
import com.vktea.R;
import com.vktea.ui.TeaActivity;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class NewsFeedStyleBTest {
    @Test public void tabsNavigateOnlyToExistingSections() {
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            List<Integer> opened = new ArrayList<>();
            TabLayout tabs = NewsFeedFragment.createStyleBNavigation(controller.get(), opened::add);
            assertEquals(4, tabs.getTabCount());
            tabs.selectTab(tabs.getTabAt(1));
            tabs.selectTab(tabs.getTabAt(2));
            tabs.selectTab(tabs.getTabAt(3));
            assertEquals(Arrays.asList(R.id.menu_videos, R.id.menu_audios, R.id.menu_groups), opened);
        }
    }

    @Test public void storiesAcceptNumericOrMissingCountAndResolveExtendedOwners() throws Exception {
        JSONObject response = new JSONObject("{count:2,items:[{stories:[{owner_id:7,id:11}]}," +
                "{stories:[{owner_id:-9,id:12}]},{stories:[]},{stories:[{owner_id:0,id:13}]}]," +
                "profiles:[{id:7,first_name:'Алина',last_name:'Тест',photo_100:'avatar'}]," +
                "groups:[{id:9,name:'Группа',photo_100:'group-avatar'}]}");
        List<NewsFeedFragment.Story> rows = NewsFeedFragment.parseStories(response);
        assertEquals(2, rows.size());
        assertEquals("Алина Тест", rows.get(0).name);
        assertEquals("avatar", rows.get(0).avatar);
        assertEquals("https://m.vk.com/story7_11", rows.get(0).link);
        assertEquals("Группа", rows.get(1).name);
        assertEquals("https://m.vk.com/story-9_12", rows.get(1).link);
        response.remove("count");
        assertEquals(2, NewsFeedFragment.parseStories(response).size());
    }
}
