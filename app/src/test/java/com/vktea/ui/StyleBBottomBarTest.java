package com.vktea.ui;

import static org.junit.Assert.*;

import android.content.Context;
import android.view.ContextThemeWrapper;
import com.vktea.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StyleBBottomBarTest {
    @Test public void shortcutsSelectExistingDestinationsAndReflectCurrentSection() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        List<Integer> selected = new ArrayList<>();
        StyleBBottomBar bar = new StyleBBottomBar(context, selected::add);
        for (int id : new int[]{R.id.style_b_nav_feed, R.id.style_b_nav_media,
                R.id.style_b_nav_messages, R.id.style_b_nav_groups, R.id.style_b_nav_profile}) {
            assertTrue(bar.findViewById(id).performClick());
        }
        assertEquals(Arrays.asList(R.id.style_b_nav_feed, R.id.style_b_nav_media,
                R.id.style_b_nav_messages, R.id.style_b_nav_groups, R.id.style_b_nav_profile), selected);
        bar.setSelectedSection(R.id.menu_audios);
        assertTrue(bar.findViewById(R.id.style_b_nav_media).isSelected());
        assertEquals(context.getString(R.string.style_b_nav_music),
                bar.findViewById(R.id.style_b_nav_media).getContentDescription());
        assertTrue(bar.findViewById(R.id.style_b_nav_media).performClick());
        assertEquals(Integer.valueOf(R.id.style_b_nav_media), selected.get(selected.size() - 1));
        bar.setSelectedSection(R.id.menu_videos);
        assertEquals(context.getString(R.string.style_b_nav_music),
                bar.findViewById(R.id.style_b_nav_media).getContentDescription());
        assertFalse("Video is not the music shortcut", bar.findViewById(R.id.style_b_nav_media).isSelected());
        assertTrue(bar.findViewById(R.id.style_b_nav_media).performClick());
        assertEquals(Integer.valueOf(R.id.style_b_nav_media), selected.get(selected.size() - 1));
        bar.setSelectedSection(R.id.menu_messages);
        assertTrue(bar.findViewById(R.id.style_b_nav_messages).isSelected());
        assertFalse(bar.findViewById(R.id.style_b_nav_media).isSelected());
        bar.setUnreadCount(105);
        assertEquals(context.getString(R.string.style_b_nav_unread, 105),
                bar.findViewById(R.id.style_b_nav_messages).getContentDescription());
        bar.setUnreadCount(0);
        assertEquals(context.getString(R.string.style_b_nav_messages),
                bar.findViewById(R.id.style_b_nav_messages).getContentDescription());
    }
}
