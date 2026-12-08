package com.vktea.util;

import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.RecyclerView;

/** Отключает анимацию изменения элементов: строка обновляется на месте, без мерцания. */
public final class RecyclerSteady {
    private RecyclerSteady() { }

    public static void steady(RecyclerView view) {
        DefaultItemAnimator animator = new DefaultItemAnimator();
        animator.setSupportsChangeAnimations(false);
        view.setItemAnimator(animator);
    }
}
