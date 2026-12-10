package com.vktea.share;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import androidx.core.content.ContextCompat;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.vktea.R;

/** Visual treatment only; destination selection and sending stay in their view models. */
final class ShareStyleB {
    private ShareStyleB() { }

    static void sheet(BottomSheetDialog dialog) {
        View container = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (container == null) return;
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff241f2a);
        float radius = 24 * container.getResources().getDisplayMetrics().density;
        background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        container.setBackground(background);
        container.setClipToOutline(true);
    }

    static void field(EditText input) {
        input.setBackgroundResource(R.drawable.style_b_audio_field);
        input.setTextColor(0xfff5f1f8);
        input.setHintTextColor(0xffbfb6c8);
        float density = input.getResources().getDisplayMetrics().density;
        int horizontal = Math.round(14 * density), vertical = Math.round(10 * density);
        input.setPaddingRelative(horizontal, vertical, horizontal, vertical);
        input.setMinHeight(Math.round(48 * density));
    }

    static void confirm(Button button) {
        button.setAllCaps(false);
        button.setBackgroundResource(R.drawable.style_b_auth_button);
        button.setTextColor(ContextCompat.getColorStateList(button.getContext(), R.color.style_b_auth_button_text));
        button.setMinHeight(Math.round(48 * button.getResources().getDisplayMetrics().density));
    }

    static void choice(Button button) {
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setBackgroundResource(R.drawable.style_b_audio_card);
        button.setMinHeight(Math.round(48 * button.getResources().getDisplayMetrics().density));
    }
}
