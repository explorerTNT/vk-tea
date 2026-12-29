package com.vktea.msg.info;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

/** Отступы карточек классического экрана беседы как в Coffee: между карточками зазор, строки внутри склеены. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ChatCardDecorationTest {
    private static final int[] FLAGS = {
            ChatCardDecoration.TOP | ChatCardDecoration.BOTTOM,   // одиночная карточка
            ChatCardDecoration.TOP,                               // начало карточки из трёх строк
            ChatCardDecoration.MIDDLE,
            ChatCardDecoration.BOTTOM,
            ChatCardDecoration.TOP | ChatCardDecoration.BOTTOM,   // последняя карточка
    };

    @Test public void offsetsKeepGapsBetweenCardsAndGlueRowsInside() {
        RecyclerView list = laidOut();
        ChatCardDecoration decoration = new ChatCardDecoration(position -> FLAGS[position], list.getContext());
        int[][] expected = {{8, 3}, {2, 0}, {0, 0}, {0, 3}, {2, 0}};
        float density = list.getResources().getDisplayMetrics().density;
        for (int index = 0; index < expected.length; index++) {
            Rect rect = new Rect();
            decoration.getItemOffsets(rect, list.getChildAt(index), list, new RecyclerView.State());
            assertEquals("row " + index + " top", Math.round(expected[index][0] * density), rect.top);
            assertEquals("row " + index + " bottom", Math.round(expected[index][1] * density), rect.bottom);
        }
    }

    @Test public void drawingTheCardsOnAnEmptyCanvasNeverThrows() {
        RecyclerView list = laidOut();
        ChatCardDecoration decoration = new ChatCardDecoration(position -> FLAGS[position], list.getContext());
        decoration.onDraw(new Canvas(Bitmap.createBitmap(500, 1000, Bitmap.Config.ARGB_8888)), list, new RecyclerView.State());
        assertEquals(5, list.getChildCount());
    }

    @Test public void rowsOutsideTheListAskForNoOffsets() {
        Context context = RuntimeEnvironment.getApplication();
        ChatCardDecoration decoration = new ChatCardDecoration(position -> FLAGS[Math.max(0, Math.min(position, 4))], context);
        RecyclerView list = new RecyclerView(context);
        TextView stranger = new TextView(context);
        Rect rect = new Rect(-1, -1, -1, -1);
        decoration.getItemOffsets(rect, stranger, list, new RecyclerView.State());
        assertEquals(new Rect(0, 0, 0, 0), rect);
    }

    private static RecyclerView laidOut() {
        Context context = RuntimeEnvironment.getApplication();
        RecyclerView list = new RecyclerView(context);
        list.setLayoutManager(new LinearLayoutManager(context));
        list.setAdapter(new Rows());
        list.measure(View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 500, 1000);
        assertEquals(5, list.getChildCount());
        return list;
    }

    private static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            TextView view = new TextView(parent.getContext());
            view.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 100));
            return new RecyclerView.ViewHolder(view) { };
        }
        @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) { }
        @Override public int getItemCount() { return 5; }
    }
}
