package com.vktea.msg;

import android.app.Dialog;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ImageButton;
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
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.vktea.R;
import com.vktea.auth.Session;

import java.util.ArrayList;
import java.util.List;

/** Displays only packs returned for this account; a tap explicitly sends one sticker. */
public class StickerPanelFragment extends DialogFragment {
    public interface Listener {
        void onStickerSent();
        default boolean canSendSticker() { return true; }
    }
    static final String TAG = "sticker_panel";
    private static final String PEER = "peer", SELECTED = "pack";
    private static final String TARGET_PACK = "target_pack", TARGET_STICKER = "target_sticker";
    private static final String TARGET_RESOLVED = "target_resolved", TARGET_UNAVAILABLE = "target_unavailable", SAW_LOAD = "saw_load";
    private StickerPanelViewModel model;
    private RecyclerView packs;
    private PackAdapter packAdapter;
    private TextView status;
    private Button retry;
    private ProgressBar progress;
    private StickerAdapter adapter;
    private int selected;
    private long targetPackId, targetStickerId;
    private boolean targetResolved, targetUnavailable, sawLoad, packStripPopulated;
    private long renderedPackSession = -1;

    public static void show(FragmentManager manager, long peerId) {
        show(manager, peerId, 0, 0);
    }

    public static void show(FragmentManager manager, long peerId, long packId, long stickerId) {
        if (peerId == 0 || manager.isStateSaved() || manager.findFragmentByTag(TAG) != null) return;
        StickerPanelFragment panel = create(peerId, packId, stickerId);
        panel.showNow(manager, TAG);
    }

    static StickerPanelFragment create(long peerId, long packId, long stickerId) {
        StickerPanelFragment panel = new StickerPanelFragment();
        Bundle args = new Bundle(); args.putLong(PEER, peerId);
        args.putLong(TARGET_PACK, Math.max(0, packId)); args.putLong(TARGET_STICKER, Math.max(0, stickerId));
        panel.setArguments(args);
        return panel;
    }

    @Override public void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        Bundle target = saved == null ? requireArguments() : saved;
        targetPackId = target.getLong(TARGET_PACK, 0);
        targetStickerId = target.getLong(TARGET_STICKER, 0);
        if (saved != null) {
            selected = saved.getInt(SELECTED, 0);
            targetResolved = saved.getBoolean(TARGET_RESOLVED);
            targetUnavailable = saved.getBoolean(TARGET_UNAVAILABLE);
            sawLoad = saved.getBoolean(SAW_LOAD);
        }
        model = new ViewModelProvider(this, stickerModelFactory()).get(StickerPanelViewModel.class);
    }

    @NonNull @Override public Dialog onCreateDialog(@Nullable Bundle saved) {
        View root = createContent(false);
        AlertDialog dialog = new AlertDialog.Builder(requireContext()).setTitle(R.string.stickers_title)
                .setView(root).setNegativeButton(android.R.string.cancel, (d, w) -> dismiss()).create();
        model.state().observe(this, this::render);
        model.bind(requireArguments().getLong(PEER));
        sawLoad = true;
        return dialog;
    }

    @Nullable @Override public View onCreateView(@NonNull LayoutInflater inflater,
                                                 @Nullable ViewGroup container, @Nullable Bundle saved) {
        return getShowsDialog() ? null : createContent(true);
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle saved) {
        super.onViewCreated(view, saved);
        if (!getShowsDialog()) {
            model.state().observe(getViewLifecycleOwner(), this::render);
            model.bind(requireArguments().getLong(PEER));
            sawLoad = true;
        }
    }

    private View createContent(boolean inline) {
        LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(inline ? 8 : 12); root.setPadding(padding, padding, padding, 0);
        if (inline) root.setBackgroundColor(0xFF1D1822);
        status = new TextView(requireContext());
        status.setTextSize(14); status.setPadding(dp(4), dp(6), dp(4), dp(6));
        if (com.vktea.ui.AppearanceSettings.isStyleB(requireContext())) status.setTextColor(0xFFE0D6E6);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));
        progress = new ProgressBar(requireContext());
        LinearLayout.LayoutParams spinner = new LinearLayout.LayoutParams(dp(32), dp(32));
        spinner.gravity = Gravity.CENTER_HORIZONTAL; root.addView(progress, spinner);
        retry = new Button(requireContext()); retry.setText(R.string.stickers_retry);
        retry.setOnClickListener(v -> model.load()); root.addView(retry);
        packs = new RecyclerView(requireContext());
        packs.setLayoutManager(new LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false));
        packs.setHorizontalScrollBarEnabled(false);
        packAdapter = new PackAdapter(); packs.setAdapter(packAdapter);
        root.addView(packs, new LinearLayout.LayoutParams(-1, -2));
        RecyclerView grid = new RecyclerView(requireContext());
        grid.setLayoutManager(new GridLayoutManager(requireContext(), 4));
        adapter = new StickerAdapter(); grid.setAdapter(adapter);
        int gridHeight = com.vktea.ui.AppearanceSettings.isStyleB(requireContext())
                ? Math.min(dp(300), Math.round(getResources().getDisplayMetrics().heightPixels * .36f)) : dp(300);
        root.addView(grid, inline ? new LinearLayout.LayoutParams(-1, 0, 1)
                : new LinearLayout.LayoutParams(-1, gridHeight));
        return root;
    }
    /** Override only in synthetic UI tests; production uses Android's default factory. */
    @NonNull ViewModelProvider.Factory stickerModelFactory() { return getDefaultViewModelProviderFactory(); }
    @Override public void onStart() {
        super.onStart();
        Dialog panel = getDialog();
        if (panel != null && panel.getWindow() != null
                && com.vktea.ui.AppearanceSettings.isStyleB(requireContext())) {
            android.view.Window window = panel.getWindow();
            window.setBackgroundDrawableResource(R.drawable.style_b_sticker_panel);
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        if (model != null) {
            model.checkSession();
            StickerPanelViewModel.State value = model.state().getValue();
            if (value != null) render(value);
        }
    }
    @Override public void onSaveInstanceState(@NonNull Bundle out) {
        out.putInt(SELECTED, selected);
        out.putBoolean(TARGET_RESOLVED, targetResolved);
        out.putBoolean(TARGET_UNAVAILABLE, targetUnavailable);
        out.putBoolean(SAW_LOAD, sawLoad);
        out.putLong(TARGET_PACK, targetPackId);
        out.putLong(TARGET_STICKER, targetStickerId);
        super.onSaveInstanceState(out);
    }
    private void render(StickerPanelViewModel.State state) {
        if (status == null) return;
        if (renderedPackSession != Session.generation()) {
            clearVisiblePackIcons();
            renderedPackSession = Session.generation();
        }
        boolean scrollToTarget = false;
        if (state.loading) sawLoad = true;
        long packTarget = targetPackId;
        long stickerTarget = targetStickerId;
        if (!targetResolved && sawLoad && !state.loading && state.error == null
                && (packTarget > 0 || stickerTarget > 0)) {
            selected = matchingPack(state.packs, packTarget, stickerTarget);
            targetUnavailable = selected < 0;
            targetResolved = true;
            scrollToTarget = selected >= 0;
        }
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
        else if (targetUnavailable) status.setText(R.string.stickers_pack_unavailable);
        else if (state.packs.isEmpty()) status.setText(R.string.stickers_empty);
        else status.setText(R.string.stickers_choose);
        status.setVisibility(!getShowsDialog() && !state.loading && !state.sending && !state.sent
                && state.error == null && !state.packs.isEmpty() && !targetUnavailable ? View.GONE : View.VISIBLE);
        retry.setVisibility(!state.loading && !state.sending && state.error != null && state.packs.isEmpty()
                && state.error != StickerError.AUTH ? View.VISIBLE : View.GONE);
        if (selected >= state.packs.size()) selected = state.packs.isEmpty() ? -1 : 0;
        if (selected < 0 && !targetUnavailable && !state.packs.isEmpty()) selected = 0;
        packAdapter.set(state.packs, selected, !state.sending);
        if (!state.packs.isEmpty() && selected >= 0 && (!packStripPopulated || scrollToTarget))
            packs.scrollToPosition(selected);
        packStripPopulated = !state.packs.isEmpty();
        adapter.set(selected < 0 || state.packs.isEmpty() ? null : state.packs.get(selected).stickers, !state.sending && !state.loading);
        if (getActivity() instanceof Listener && model.consumeSent()) ((Listener) getActivity()).onStickerSent();
    }

    void focusTarget(long packId, long stickerId) {
        targetPackId = Math.max(0, packId);
        targetStickerId = Math.max(0, stickerId);
        targetResolved = false;
        targetUnavailable = false;
        StickerPanelViewModel.State state = model == null ? null : model.state().getValue();
        if (state != null && !state.loading) sawLoad = true;
        if (state != null && status != null) render(state);
    }

    @Override public void onDestroyView() {
        clearVisiblePackIcons();
        if (packs != null) packs.setAdapter(null);
        super.onDestroyView();
        status = null; retry = null; progress = null; packs = null; packAdapter = null; adapter = null;
        packStripPopulated = false;
        renderedPackSession = -1;
    }

    private void clearVisiblePackIcons() {
        if (packs == null) return;
        for (int i = 0; i < packs.getChildCount(); i++) {
            View child = packs.getChildAt(i);
            if (child instanceof ImageButton) {
                child.setTag(R.id.sticker_pack_icon_binding, null);
                Glide.with(this).clear(child);
                ((ImageButton) child).setImageDrawable(null);
            }
        }
    }
    static int matchingPack(List<StickerPack> packs, long packId, long stickerId) {
        for (int i = 0; i < packs.size(); i++) {
            StickerPack pack = packs.get(i);
            if (packId > 0 && pack.id == packId) return i;
            if (packId <= 0 && stickerId > 0)
                for (StickerItem sticker : pack.stickers) if (sticker.id == stickerId) return i;
        }
        return -1;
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

    /** A catalogue may contain hundreds of packs; create buttons only for visible items. */
    private final class PackAdapter extends RecyclerView.Adapter<PackAdapter.Holder> {
        private final List<StickerPack> items = new ArrayList<>();
        private int current = -1;
        private boolean enabled;

        void set(List<StickerPack> values, int selection, boolean available) {
            items.clear(); items.addAll(values); current = selection; enabled = available;
            notifyDataSetChanged();
        }
        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            ImageButton button = new ImageButton(parent.getContext());
            RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(dp(48), dp(48));
            params.setMarginEnd(dp(6)); button.setLayoutParams(params);
            button.setPadding(dp(6), dp(6), dp(6), dp(6));
            button.setScaleType(ImageView.ScaleType.FIT_CENTER);
            button.setBackgroundResource(R.drawable.style_b_sticker_pack);
            return new Holder(button);
        }
        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            StickerPack pack = items.get(position);
            String label = pack.title.trim().isEmpty() ? getString(R.string.stickers_pack_fallback, position + 1) : pack.title;
            holder.button.setContentDescription(label);
            holder.button.setEnabled(enabled);
            boolean styleB = com.vktea.ui.AppearanceSettings.isStyleB(holder.button.getContext());
            holder.button.setSelected(position == current);
            holder.button.setAlpha(!enabled ? .5f : styleB || position == current ? 1f : .65f);
            bindPackIcon(holder.button, pack);
            holder.button.setOnClickListener(v -> {
                int index = holder.getBindingAdapterPosition();
                if (!enabled || index == RecyclerView.NO_POSITION) return;
                StickerPanelViewModel.State state = model.state().getValue();
                if (state == null || state.sending || index >= state.packs.size()) return;
                selected = index; targetUnavailable = false; render(state);
            });
        }
        @Override public void onViewRecycled(@NonNull Holder holder) {
            holder.button.setTag(R.id.sticker_pack_icon_binding, null);
            Glide.with(StickerPanelFragment.this).clear(holder.button);
            holder.button.setImageDrawable(null);
            holder.button.setOnClickListener(null);
            super.onViewRecycled(holder);
        }
        @Override public int getItemCount() { return items.size(); }
        final class Holder extends RecyclerView.ViewHolder {
            final ImageButton button;
            Holder(ImageButton button) { super(button); this.button = button; }
        }
    }

    private static final class PackIconBinding {
        final long session = Session.generation();
    }

    private void bindPackIcon(ImageButton view, StickerPack pack) {
        Glide.with(this).clear(view);
        PackIconBinding binding = new PackIconBinding();
        view.setTag(R.id.sticker_pack_icon_binding, binding);
        android.graphics.drawable.Drawable placeholder = androidx.core.content.ContextCompat.getDrawable(
                view.getContext(), R.drawable.ic_chat_sticker);
        if (placeholder != null) {
            placeholder = androidx.core.graphics.drawable.DrawableCompat.wrap(placeholder.mutate());
            androidx.core.graphics.drawable.DrawableCompat.setTint(placeholder,
                    com.vktea.ui.TeaColors.get(view.getContext(), R.color.vk_blue));
        }
        view.setImageDrawable(placeholder);
        String icon = pack.iconUrl;
        if (icon.isEmpty() && !pack.stickers.isEmpty()) icon = pack.stickers.get(0).imageUrl;
        if (icon == null || icon.isEmpty()) return;
        Glide.with(this).load(icon).fitCenter().override(96, 96).dontAnimate()
                .diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true)
                .placeholder(placeholder).error(placeholder)
                .listener(new RequestListener<android.graphics.drawable.Drawable>() {
                    @Override public boolean onLoadFailed(@Nullable GlideException e, Object model,
                            Target<android.graphics.drawable.Drawable> target, boolean first) {
                        return view.getTag(R.id.sticker_pack_icon_binding) != binding || binding.session != Session.generation();
                    }
                    @Override public boolean onResourceReady(android.graphics.drawable.Drawable resource, Object model,
                            Target<android.graphics.drawable.Drawable> target, DataSource source, boolean first) {
                        applyPackIconIfCurrent(view, binding, resource);
                        return true;
                    }
                }).into(view);
    }

    static boolean applyPackIconIfCurrent(ImageView view, Object tag, android.graphics.drawable.Drawable image) {
        synchronized (Session.class) {
            if (!(tag instanceof PackIconBinding) || view.getTag(R.id.sticker_pack_icon_binding) != tag
                    || ((PackIconBinding) tag).session != Session.generation()) return false;
            view.setImageDrawable(image);
            return true;
        }
    }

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
            holder.image.setOnClickListener(v -> {
                if (getActivity() instanceof Listener && !((Listener) getActivity()).canSendSticker()) {
                    android.widget.Toast.makeText(requireContext(), R.string.stickers_clear_context,
                            android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                model.send(item);
            });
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
