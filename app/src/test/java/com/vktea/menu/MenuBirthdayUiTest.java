package com.vktea.menu;

import static org.junit.Assert.*;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import com.vktea.R;
import com.vktea.friends.Friend;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class MenuBirthdayUiTest {
    @Test public void birthdayNamesOpenCorrectProfileAndErrorHasExplicitRetry() {
        try (ActivityController<Host> controller = Robolectric.buildActivity(Host.class).setup()) {
            Host host = controller.get();
            LeftMenuAdapter adapter = new LeftMenuAdapter(Collections.emptyList(), null, 0);
            AtomicLong opened = new AtomicLong();
            AtomicInteger retries = new AtomicInteger();
            adapter.setBirthdayActions(opened::set, retries::incrementAndGet);
            Friend friend = new Friend(42, "Synthetic", "Friend", "", false, false, 0, 0, "", "1.1");
            BirthdayDates.Result result = BirthdayDates.select(Collections.singletonList(friend), BirthdayDatesTest.date(2026, 1, 1));
            adapter.setBirthdays(result, false);
            RecyclerView.ViewHolder header = adapter.onCreateViewHolder(new FrameLayout(host), adapter.getItemViewType(1));
            adapter.onBindViewHolder(header, 1);
            assertEquals(View.VISIBLE, header.itemView.findViewById(R.id.menu_birthdays).getVisibility());
            assertEquals(host.getString(R.string.menu_birthdays_today), ((TextView) header.itemView.findViewById(R.id.menu_birthdays_title)).getText());
            LinearLayout people = header.itemView.findViewById(R.id.menu_birthdays_people);
            assertEquals(1, people.getChildCount());
            people.getChildAt(0).performClick();
            assertEquals(42, opened.get());

            adapter.setBirthdays(result, true);
            adapter.onBindViewHolder(header, 1);
            assertEquals(View.GONE, header.itemView.findViewById(R.id.menu_birthdays_scroll).getVisibility());
            header.itemView.findViewById(R.id.menu_birthdays_retry).performClick();
            assertEquals(1, retries.get());

            adapter.setBirthdays(BirthdayDates.select(Collections.emptyList(), BirthdayDatesTest.date(2026, 1, 1)), false);
            adapter.onBindViewHolder(header, 1);
            assertEquals(View.GONE, header.itemView.findViewById(R.id.menu_birthdays).getVisibility());
        }
    }

    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) { setTheme(R.style.Theme_VKTea); super.onCreate(state); }
    }
}
