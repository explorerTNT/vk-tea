package com.vktea.msg;

import android.app.Dialog;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.vktea.R;

import java.util.ArrayList;
import java.util.List;

/** Displays only packs returned for this account; a tap explicitly sends one sticker. */
public class StickerPanelFragment extends DialogFragment {
    public interface Listener { void onStickerSent(); }
    private static final String TAG = "sticker_panel", PEER = "peer", SELECTED = "pack";
    private StickerPanelViewModel model;
    private LinearLayout packs;
    private TextView status;
    private Button retry;
    private ProgressBar progress;
    private StickerAdapter adapter;
    private int selected;

    public static void show(FragmentManager manager, long peerId) {
        if (peerId == 0 || manager.isStateSaved() || manager.findFragmentByTag(TAG) != null) return;
        StickerPanelFragment panel = new StickerPanelFragment();
        Bundle args = new Bundle(); args.putLong(PEER, peerId); panel.setArguments(args);
        panel.showNow(manager, TAG);
    }

    @NonNull @Override public Dialog onCreateDialog(@Nullable Bundle saved) {
        if (saved != null) selected = saved.getInt(SELECTED, 0);
        model = new ViewModelProvider(this, stickerModelFactory()).get(StickerPanelViewModel.class);
        LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(12); root.setPadding(padding, padding, padding, 0);
        status = new TextView(requireContext());
        status.setTextSize(14); status.setPadding(dp(4), dp(6), dp(4), dp(6));
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));
        progress = new ProgressBar(requireContext());
        LinearLayout.LayoutParams spinner = new LinearLayout.LayoutParams(dp(32), dp(32));
        spinner.gravity = Gravity.CENTER_HORIZONTAL; root.addView(progress, spinner);
        retry = new Button(requireContext()); retry.setText(R.string.stickers_retry);
        retry.setOnClickListener(v -> model.load()); root.addView(retry);
        HorizontalScrollView scroll = new HorizontalScrollView(requireContext());
        scroll.setHorizontalScrollBarEnabled(false);
        packs = new LinearLayout(requireContext()); packs.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(packs); root.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        RecyclerView grid = new RecyclerView(requireContext());
        grid.setLayoutManager(new GridLayoutManager(requireContext(), 4));
        adapter = new StickerAdapter(); grid.setAdapter(adapter);
        root.addView(grid, new LinearLayout.LayoutParams(-1, dp(300)));
        AlertDialog dialog = new AlertDialog.Builder(requireContext()).setTitle(R.string.stickers_title)
                .setView(root).setNegativeButton(android.R.string.cancel, (d, w) -> dismiss()).create();
        model.state().observe(this, this::render);
        model.bind(requireArguments().getLong(PEER));
        return dialog;
    }
    /** Override only in synthetic UI tests; production uses Android's default factory. */
    @NonNull ViewModelProvider.Factory stickerModelFactory() { return getDefaultViewModelProviderFactory(); }
    @Override public void onStart() {
        super.onStart();
        if (model != null) {
            model.checkSession();
            StickerPanelViewModel.State value = model.state().getValue();
            if (value != null) render(value);
        }
    }
    @Override public void onSaveInstanceState(@NonNull Bundle out) {
        out.putInt(SELECTED, selected);
        super.onSaveInstanceState(out);
    }
    private void render(StickerPanelViewModel.State state) {
        if (status == null) return;
        setCancelable(!state.sending);
        Dialog dialog = getDialog();
        if (dialog instanceof AlertDialog) {
            Button close = ((AlertDialog) dialog).getButton(AlertDialog.BUTTON_NEGATIVE);
            if (close != null) close.setEnabled(!state.sending);
        }
        progress.setVisibility(state.loading || state.sending ? View.VISIBLE : View.GONE);
        if (state.loading) status.setText(R.string.stickers_loading);
        else if (state.sending) status.setText(R.string.stickers_sending);
        else if (state.error == StickerError.AUTH && state.sessionUncertain) status.setText(R.string.stickers_error_auth_uncertain);
        else if (state.error != null) {
            String message = getString(errorText(state.error));
            StickerDiagnostic details = state.diagnostic;
            if (details != null) {
                String code = details.code == 0 ? "" : " " + details.code;
                message += "\n" + getString(R.string.stickers_diagnostic, details.endpoint.name(), details.stage.name(), code);
            }
            status.setText(message);
        }
        else if (state.sent) status.setText(R.string.stickers_sent);
        else if (state.packs.isEmpty()) status.setText(R.string.stickers_empty);
        else status.setText(R.string.stickers_choose);
        retry.setVisibility(!state.loading && !state.sending && state.error != null && state.packs.isEmpty()
                && state.error != StickerError.AUTH ? View.VISIBLE : View.GONE);
        packs.removeAllViews();
        if (selected < 0 || selected >= state.packs.size()) selected = 0;
        for (int i = 0; i < state.packs.size(); i++) {
            final int index = i;
            Button button = new Button(requireContext());
            StickerPack pack = state.packs.get(i);
            button.setText(pack.title.isEmpty() ? getString(R.string.stickers_pack_fallback, i + 1) : pack.title);
            button.setAllCaps(false); button.setEnabled(!state.sending);
            button.setAlpha(i == selected ? 1f : .65f);
            button.setOnClickListener(v -> { selected = index; render(state); });
            packs.addView(button, new LinearLayout.LayoutParams(-2, -2));
        }
        adapter.set(state.packs.isEmpty() ? null : state.packs.get(selected).stickers, !state.sending && !state.loading);
        if (getActivity() instanceof Listener && model.consumeSent()) ((Listener) getActivity()).onStickerSent();
    }
    private int errorText(StickerError error) {
        switch (error) {
            case AUTH: return R.string.stickers_error_auth;
            case ACCESS: return R.string.stickers_error_access;
            case RATE_LIMITED: return R.string.stickers_error_rate;
            case UNCONFIRMED: return R.string.stickers_error_unconfirmed;
            case NETWORK: return R.string.stickers_error_network;
            default: return R.string.stickers_error_unavailable;
        }
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class StickerAdapter extends RecyclerView.Adapter<StickerAdapter.Holder> {
        private final List<StickerItem> stickers = new ArrayList<>();
        private boolean enabled;
        void set(List<StickerItem> values, boolean enabled) {
            stickers.clear(); if (values != null) stickers.addAll(values); this.enabled = enabled; notifyDataSetChanged();
        }
        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            ImageView image = new ImageView(parent.getContext());
            image.setLayoutParams(new RecyclerView.LayoutParams(-1, dp(80)));
            image.setPadding(dp(5), dp(5), dp(5), dp(5)); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setBackgroundColor(Color.TRANSPARENT);
            return new Holder(image);
        }
        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            StickerItem item = stickers.get(position);
            holder.image.setContentDescription(getString(R.string.stickers_item_description, position + 1));
            holder.image.setEnabled(enabled);
            holder.image.setAlpha(enabled ? 1f : .5f);
            holder.image.setOnClickListener(v -> model.send(item));
            Glide.with(StickerPanelFragment.this).load(item.imageUrl).dontAnimate().into(holder.image);
        }
        @Override public void onViewRecycled(@NonNull Holder holder) {
            Glide.with(StickerPanelFragment.this).clear(holder.image); holder.image.setImageDrawable(null);
        }
        @Override public int getItemCount() { return stickers.size(); }
        final class Holder extends RecyclerView.ViewHolder {
            final ImageView image;
            Holder(ImageView image) { super(image); this.image = image; }
        }
    }
}
