package com.vktea.feed;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.ContextThemeWrapper;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.graphics.ColorUtils;
import com.vktea.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.Collections;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CardsRendererThemeTest {
    @Test public void amoledCardsKeepReadableTitlesAndRejectInvisibleLinkColor() {
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        context.getTheme().applyStyle(R.style.TeaPaletteNight, true);
        context.getTheme().applyStyle(R.style.TeaPaletteAMOLED, true);
        LinearLayout container = new LinearLayout(context);
        Post post = new Post(1, "", "", "", 0, Collections.emptyList(), 0, 0, 0, 0, false, 0, 0, 0);
        Post.Card card = new Post.Card();
        card.type = "link"; card.title = "Synthetic link"; card.subtitle = "Synthetic subtitle";
        post.cards.add(card);
        CardsRenderer.render(container, post, Color.BLACK);
        LinearLayout rendered = (LinearLayout) container.getChildAt(0);
        int background = ((ColorDrawable) rendered.getBackground()).getColor();
        assertEquals(Color.BLACK, background);
        assertTrue(ColorUtils.calculateContrast(((TextView) rendered.getChildAt(0)).getCurrentTextColor(), background) >= 4.5);
        assertTrue(ColorUtils.calculateContrast(((TextView) rendered.getChildAt(1)).getCurrentTextColor(), background) >= 4.5);
    }
}
