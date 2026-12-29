package com.vktea.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

/** The style B pill must not expose the transparent stretch of the classic repost counter. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StyleBPostCardTest {
    private Context context;
    private ActivityController<PostPhotoIntegrationTest.WallHost> controller;
    private Activity themed;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putBoolean("style_b", true).commit();
        controller = Robolectric.buildActivity(PostPhotoIntegrationTest.WallHost.class).setup();
        themed = controller.get();
    }

    @After public void tearDown() {
        if (controller != null) controller.close();
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().remove("style_b").commit();
    }

    @Test public void styleBRepostPillWrapsContentNextToComments() {
        View card = laidOutCard();
        StyleBPostCard.apply(card);
        relayout(card);
        TextView reposts = card.findViewById(R.id.post_reposts);
        TextView comments = card.findViewById(R.id.post_comments);
        RelativeLayout.LayoutParams rule = (RelativeLayout.LayoutParams) reposts.getLayoutParams();
        assertEquals(0, rule.getRule(RelativeLayout.START_OF));
        assertEquals(0, rule.getRule(RelativeLayout.LEFT_OF));
        assertEquals(comments.getRight(), reposts.getLeft());
        assertTrue("pill must wrap its content, stretched=" + reposts.getWidth(),
                reposts.getWidth() < card.getWidth() / 2);
    }

    @Test public void classicRepostKeepsCoffeeStretch() {
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putBoolean("style_b", false).commit();
        View card = laidOutCard();
        StyleBPostCard.apply(card);
        TextView reposts = card.findViewById(R.id.post_reposts);
        TextView views = card.findViewById(R.id.post_views);
        RelativeLayout.LayoutParams rule = (RelativeLayout.LayoutParams) reposts.getLayoutParams();
        assertEquals(R.id.post_views, rule.getRule(RelativeLayout.LEFT_OF));
        assertEquals(views.getLeft(), reposts.getRight());
    }

    private View laidOutCard() {
        RecyclerView parent = new RecyclerView(themed);
        parent.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(themed));
        View card = LayoutInflater.from(themed).inflate(R.layout.item_post, parent, false);
        ((TextView) card.findViewById(R.id.post_likes)).setText("12");
        ((TextView) card.findViewById(R.id.post_comments)).setText("3");
        ((TextView) card.findViewById(R.id.post_reposts)).setText("1");
        ((TextView) card.findViewById(R.id.post_views)).setText("999");
        relayout(card);
        return card;
    }

    private void relayout(View card) {
        int width = Math.round(360 * themed.getResources().getDisplayMetrics().density);
        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        card.layout(0, 0, width, card.getMeasuredHeight());
    }
}
