package com.vktea.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;

/**
 * Белые карточки на сером фоне для классической темы (так выглядят списки в Coffee).
 * Строки помечают себя флагами TOP и BOTTOM: между карточками остаётся зазор,
 * внутри карточки строки склеены.
 */
public class CardListDecoration extends RecyclerView.ItemDecoration {
    /** Список отвечает, какие строки начинают и заканчивают карточку. */
    public interface Blocks { int blockFlags(int position); }

    public static final int MIDDLE = 1, TOP = 2, BOTTOM = 4;

    private final Blocks blocks;
    private final Paint card = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hairline = new Paint();
    private final RectF rect = new RectF();
    private final int gapTop, gapBottom, firstTop, inset;
    private final float radius, hairlineHeight;
    private boolean dividers;

    public CardListDecoration(Blocks blocks, Context context) {
        this.blocks = blocks;
        float density = context.getResources().getDisplayMetrics().density;
        gapTop = Math.round(2 * density);
        gapBottom = Math.round(3 * density);
        firstTop = Math.round(8 * density);
        inset = Math.round(16 * density);
        radius = 2 * density;
        hairlineHeight = Math.max(1f, 0.5f * density);
        card.setColor(attrColor(context, R.attr.teaSurface));
        hairline.setColor(0x26000000);
    }

    /** Тонкие разделители между строками одной карточки, как в списках настроек Coffee. */
    public CardListDecoration dividers(boolean enabled) {
        dividers = enabled;
        return this;
    }

    public static int attrColor(Context context, int attribute) {
        TypedValue value = new TypedValue();
        return context.getTheme().resolveAttribute(attribute, value, true) ? value.data : 0;
    }

    @Override public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent,
                                         @NonNull RecyclerView.State state) {
        outRect.set(0, 0, 0, 0);
        // RecyclerView ищет позицию через LayoutParams ребёнка; у чужого представления их может не быть.
        if (!(view.getLayoutParams() instanceof RecyclerView.LayoutParams)) return;
        int position = parent.getChildAdapterPosition(view);
        RecyclerView.Adapter<?> adapter = parent.getAdapter();
        int count = adapter == null ? 0 : adapter.getItemCount();
        if (position < 0 || position >= count) return;
        int flags = blocks.blockFlags(position);
        if ((flags & TOP) != 0) outRect.top = position == 0 ? firstTop : gapTop;
        if ((flags & BOTTOM) != 0) outRect.bottom = position == count - 1 ? 0 : gapBottom;
    }

    @Override public void onDraw(@NonNull Canvas canvas, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
        int left = parent.getPaddingLeft();
        int right = parent.getWidth() - parent.getPaddingRight();
        float top = Float.NaN;
        for (int index = 0; index < parent.getChildCount(); index++) {
            View child = parent.getChildAt(index);
            if (child.getVisibility() != View.VISIBLE) continue;
            int flags = blocks.blockFlags(parent.getChildAdapterPosition(child));
            boolean startsCard = (flags & TOP) != 0 || Float.isNaN(top);
            if (startsCard) top = child.getTop();
            // Нижнюю строку карточки и последний видимый элемент заканчиваем общей границей.
            if ((flags & BOTTOM) != 0 || index == parent.getChildCount() - 1) {
                boolean endsCard = (flags & BOTTOM) != 0;
                rect.set(left, top, right, child.getBottom());
                // Скругляются только настоящие края карточки, срез прокрутки остаётся ровным.
                if (startsCard && endsCard) canvas.drawRoundRect(rect, radius, radius, card);
                else if (startsCard) {
                    canvas.drawRoundRect(rect, radius, radius, card);
                    rect.top += radius;
                    canvas.drawRect(rect, card);
                } else if (endsCard) {
                    canvas.drawRoundRect(rect, radius, radius, card);
                    rect.bottom -= radius;
                    canvas.drawRect(rect, card);
                } else canvas.drawRect(rect, card);
                top = Float.NaN;
            }
        }
        if (!dividers) return;
        // Разделители рисуются поверх карточек, поэтому вторым проходом.
        top = Float.NaN;
        for (int index = 0; index < parent.getChildCount(); index++) {
            View child = parent.getChildAt(index);
            if (child.getVisibility() != View.VISIBLE) continue;
            int flags = blocks.blockFlags(parent.getChildAdapterPosition(child));
            boolean startsCard = (flags & TOP) != 0 || Float.isNaN(top);
            if (!startsCard) {
                // Строка внутри карточки: сверху тонкая линия с отступами по краям.
                float y = child.getTop() - hairlineHeight / 2f;
                canvas.drawRect(left + inset, y, right - inset, y + hairlineHeight, hairline);
            }
            if ((flags & BOTTOM) != 0 || index == parent.getChildCount() - 1) top = Float.NaN;
            else if (startsCard) top = child.getTop();
        }
    }
}
