package com.vktea.ui;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.vktea.BuildConfig;
import com.vktea.R;
import com.vktea.auth.AuthActivity;
import com.vktea.auth.Session;
import com.vktea.api.VKApi;
import com.vktea.msg.MessageNotificationScheduler;

public class SettingsFragment extends Fragment {
    private androidx.appcompat.widget.SwitchCompat darkSwitch;
    private boolean syncingDarkSwitch;

    @Override public void onResume() {
        super.onResume();
        syncDarkSwitch();
        refreshMessageNotificationState();
    }

    private void syncDarkSwitch() {
        if (darkSwitch == null || !isAdded()) return;
        syncingDarkSwitch = true;
        String mode = AppearanceSettings.getMode(requireContext());
        boolean dark = AppearanceSettings.DARK.equals(mode) || (AppearanceSettings.SYSTEM.equals(mode)
                && (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES);
        darkSwitch.setChecked(dark);
        syncingDarkSwitch = false;
    }

    @Override public void onDestroyView() {
        if (darkSwitch != null) darkSwitch.setOnCheckedChangeListener(null);
        darkSwitch = null;
        super.onDestroyView();
    }

    private static final String PENDING_NOTIFICATION_GENERATION = "notification_permission_generation";
    private static final String PENDING_NOTIFICATION_ACCOUNT = "notification_permission_account";
    private long pendingNotificationGeneration = -1;
    private String pendingNotificationAccount;
    private boolean updatingNotificationSwitch;
    private boolean notificationPermissionDenied;
    private final ActivityResultLauncher<String> notificationPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), this::onNotificationPermissionResult);

    @Override public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        if (state != null) {
            pendingNotificationGeneration = state.getLong(PENDING_NOTIFICATION_GENERATION, -1);
            pendingNotificationAccount = state.getString(PENDING_NOTIFICATION_ACCOUNT);
        }
    }

    @Override public void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putLong(PENDING_NOTIFICATION_GENERATION, pendingNotificationGeneration);
        outState.putString(PENDING_NOTIFICATION_ACCOUNT, pendingNotificationAccount);
        super.onSaveInstanceState(outState);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (AppearanceSettings.isStyleB(requireContext())) {
            view.setBackgroundColor(TeaColors.get(requireContext(), R.color.page_background));
            StyleBCards.card((View) view.findViewById(R.id.settings_style_b_switch).getParent(), false, 12, 4);
            for (int id : new int[]{R.id.settings_header, R.id.settings_logout,
                    R.id.settings_hide_read_receipts, R.id.settings_hide_typing,
                    R.id.settings_message_notifications, R.id.settings_cover_theme_row, R.id.settings_dark_theme_row,
                    R.id.settings_app_icon, R.id.settings_theme_catalog, R.id.settings_menu_order,
                    R.id.settings_pin_entry, R.id.settings_clear_cache, R.id.settings_report,
                    R.id.settings_check_updates}) {
                View row = view.findViewById(id);
                if (row != null) StyleBCards.card(row, true, 12, 4);
            }
        }


        ImageView avatar = view.findViewById(R.id.settings_avatar);
        TextView name = view.findViewById(R.id.settings_name);
        TextView status = view.findViewById(R.id.settings_status);

        VKApi.get(requireContext(), "users.get", "fields=photo_100,status", new VKApi.Callback() {
            @Override
            public void success(org.json.JSONObject response) {
                try {
                    org.json.JSONObject u = response.getJSONArray("response").getJSONObject(0);
                    requireActivity().runOnUiThread(() -> {
                        name.setText(getString(R.string.settings_profile_full_name,
                                u.optString("first_name"), u.optString("last_name")));
                        status.setText(u.optString("status", "в сети"));
                        String url = u.optString("photo_100", "");
                        if (!url.isEmpty()) {
                            Glide.with(avatar).load(url)
                                    .apply(RequestOptions.circleCropTransform())
                                    .into(avatar);
                        }
                    });
                } catch (Exception ignored) {
                }
            }

            @Override
            public void error(Exception e) {
            }
        });

        view.findViewById(R.id.settings_logout).setOnClickListener(v ->
                new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle(R.string.settings_logout_confirm)
                        .setPositiveButton(R.string.ok, (d, w) -> {
                            try { Session.clear(requireContext()); }
                            catch (IllegalStateException failure) {
                                android.widget.Toast.makeText(requireContext(), R.string.session_storage_failed,
                                        android.widget.Toast.LENGTH_LONG).show();
                                return;
                            }
                            android.content.Intent intent = new android.content.Intent(requireContext(), AuthActivity.class);
                            intent.setFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                            startActivity(intent);
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show());

        boolean styleB = AppearanceSettings.isStyleB(requireContext());
        SwitchCompat styleBSwitch = view.findViewById(R.id.settings_style_b_switch);
        styleBSwitch.setChecked(styleB);
        styleBSwitch.setOnCheckedChangeListener((button, checked) ->
                AppearanceSettings.setStyleB(requireActivity(), checked));
        SwitchCompat coverSwitch = view.findViewById(R.id.settings_cover_theme_switch);
        boolean coverAvailable = AppearanceSettings.canUseCoverTheme(requireActivity());
        coverSwitch.setChecked(AppearanceSettings.isCoverThemeEnabled(requireContext()));
        coverSwitch.setEnabled(coverAvailable);
        if (!coverAvailable) ((TextView) view.findViewById(R.id.settings_cover_theme_summary))
                .setText(R.string.settings_cover_theme_unavailable);
        coverSwitch.setOnCheckedChangeListener((button, checked) -> {
            try { AppearanceSettings.setCoverThemeEnabled(requireActivity(), checked); }
            catch (UnsupportedOperationException unavailable) {
                button.setChecked(false);
                Toast.makeText(requireContext(), R.string.settings_cover_theme_unavailable, Toast.LENGTH_LONG).show();
            }
        });
        // Style B owns its dark palette; retain the user's previous choice for switching back.
        view.findViewById(R.id.settings_dark_theme_row).setAlpha(styleB ? 0.5f : 1f);
        view.findViewById(R.id.settings_theme_catalog).setEnabled(!styleB);
        view.findViewById(R.id.settings_theme_catalog).setAlpha(styleB ? 0.5f : 1f);

        darkSwitch = view.findViewById(R.id.settings_dark_theme_switch);
        darkSwitch.setEnabled(!styleB);
        androidx.appcompat.widget.SwitchCompat hideRead = view.findViewById(R.id.settings_hide_read_receipts);
        hideRead.setChecked(com.vktea.msg.ChatPrivacyPreferences.hideReadReceipts(requireContext()));
        hideRead.setOnCheckedChangeListener((button, checked) ->
                com.vktea.msg.ChatPrivacyPreferences.setHideReadReceipts(button.getContext(), checked));
        androidx.appcompat.widget.SwitchCompat hideTyping = view.findViewById(R.id.settings_hide_typing);
        hideTyping.setChecked(com.vktea.msg.ChatPrivacyPreferences.hideTyping(requireContext()));
        hideTyping.setOnCheckedChangeListener((button, checked) ->
                com.vktea.msg.ChatPrivacyPreferences.setHideTyping(button.getContext(), checked));
        SwitchCompat messageNotifications = view.findViewById(R.id.settings_message_notifications);
        messageNotifications.setChecked(messageNotificationsEnabled());
        messageNotifications.setOnCheckedChangeListener((button, checked) -> {
            if (updatingNotificationSwitch) return;
            if (!checked) {
                pendingNotificationGeneration = -1;
                pendingNotificationAccount = null;
                notificationPermissionDenied = false;
                setMessageNotificationsEnabled(false);
                refreshMessageNotificationState();
                return;
            }
            if (!hasNotificationSession()) {
                setNotificationSwitch(false);
                Toast.makeText(requireContext(), R.string.settings_message_notifications_sign_in, Toast.LENGTH_LONG).show();
                return;
            }
            if (!hasNotificationRuntimePermission()) {
                pendingNotificationGeneration = notificationSessionGeneration();
                pendingNotificationAccount = notificationAccountId();
                setNotificationSwitch(false);
                requestNotificationRuntimePermission();
                return;
            }
            enableMessageNotifications();
        });
        syncDarkSwitch();
        darkSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!syncingDarkSwitch) AppearanceSettings.setMode(requireActivity(),
                    isChecked ? AppearanceSettings.DARK : AppearanceSettings.LIGHT);
        });
        view.findViewById(R.id.settings_theme_catalog).setOnClickListener(v ->
                startActivity(new android.content.Intent(requireContext(), ThemeCatalogActivity.class)));

        view.findViewById(R.id.settings_clear_cache).setOnClickListener(v -> {
            Context context = requireContext().getApplicationContext();
            new Thread(() -> {
                Glide.get(context).clearDiskCache();
                com.vktea.msg.MessageAvatars.clearCache(context);
                requireActivity().runOnUiThread(() ->
                        Toast.makeText(requireContext(), R.string.cache_cleared, Toast.LENGTH_SHORT).show());
            }).start();
        });

        view.findViewById(R.id.settings_report).setOnClickListener(v -> BugReporter.report(requireContext()));

        view.findViewById(R.id.settings_check_updates).setOnClickListener(v -> {
            if (getActivity() instanceof com.vktea.MainActivity) {
                ((com.vktea.MainActivity) getActivity()).checkForUpdatesPublic();
            }
        });

        view.findViewById(R.id.settings_menu_order).setOnClickListener(v -> {
            if (getActivity() instanceof com.vktea.MainActivity) {
                ((com.vktea.MainActivity) getActivity()).showMenuOrderSettings();
            }
        });

        com.vktea.ui.icon.IconSettingsBinder.bind(view.findViewById(R.id.settings_app_icon));
        view.findViewById(R.id.settings_pin_entry).setOnClickListener(v ->
                startActivity(new android.content.Intent(requireContext(), com.vktea.pin.PinSettingsActivity.class)));

        TextView version = view.findViewById(R.id.settings_version);
        version.setText(getString(R.string.settings_version_details, getString(R.string.settings_version),
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
    }

    protected void onNotificationPermissionResult(boolean granted) {
        long requestedGeneration = pendingNotificationGeneration;
        String requestedAccount = pendingNotificationAccount;
        pendingNotificationGeneration = -1;
        pendingNotificationAccount = null;
        if (requestedGeneration < 0 || !isAdded()) return;
        if (!granted) {
            notificationPermissionDenied = true;
            setNotificationSwitch(false);
            refreshMessageNotificationState();
            return;
        }
        if (!hasNotificationSession() || requestedGeneration != notificationSessionGeneration()
                || requestedAccount == null || !requestedAccount.equals(notificationAccountId())) {
            setNotificationSwitch(false);
            Toast.makeText(requireContext(), R.string.settings_message_notifications_sign_in, Toast.LENGTH_LONG).show();
            return;
        }
        enableMessageNotifications();
    }

    private void enableMessageNotifications() {
        if (!canPostNotifications()) {
            notificationPermissionDenied = true;
            setNotificationSwitch(false);
            refreshMessageNotificationState();
            return;
        }
        notificationPermissionDenied = false;
        try { setMessageNotificationsEnabled(true); }
        catch (RuntimeException ignored) {
            setNotificationSwitch(false);
            Toast.makeText(requireContext(), R.string.settings_message_notifications_error, Toast.LENGTH_LONG).show();
            return;
        }
        boolean enabled = messageNotificationsEnabled();
        setNotificationSwitch(enabled);
        if (!enabled) Toast.makeText(requireContext(), R.string.settings_message_notifications_error, Toast.LENGTH_LONG).show();
        refreshMessageNotificationState();
    }

    private void setNotificationSwitch(boolean checked) {
        View view = getView();
        if (view == null) return;
        updatingNotificationSwitch = true;
        ((SwitchCompat) view.findViewById(R.id.settings_message_notifications)).setChecked(checked);
        updatingNotificationSwitch = false;
    }

    private void refreshMessageNotificationState() {
        View view = getView();
        if (view == null || !isAdded()) return;
        boolean enabled = messageNotificationsEnabled();
        setNotificationSwitch(enabled);
        TextView status = view.findViewById(R.id.settings_message_notifications_blocked);
        boolean needsSession = enabled && !hasNotificationSession();
        boolean blocked = (enabled || notificationPermissionDenied) && !canPostNotifications();
        status.setVisibility(needsSession || blocked ? View.VISIBLE : View.GONE);
        status.setText(needsSession ? R.string.settings_message_notifications_waiting_sign_in
                : R.string.settings_message_notifications_blocked);
    }

    /** Seams support offline tests without scheduling jobs or opening a real account. */
    protected boolean hasNotificationSession() {
        String token = Session.getToken(requireContext());
        String userId = Session.getUserId(requireContext());
        return Session.isAuthorized(requireContext()) && token != null && !token.isEmpty()
                && userId != null && !userId.isEmpty();
    }
    protected long notificationSessionGeneration() { return Session.generation(); }
    protected String notificationAccountId() { return Session.getUserId(requireContext()); }
    protected boolean hasNotificationRuntimePermission() {
        return android.os.Build.VERSION.SDK_INT < 33 || androidx.core.content.ContextCompat.checkSelfPermission(
                requireContext(), android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    protected boolean canPostNotifications() { return MessageNotificationScheduler.canPostNotifications(requireContext()); }
    protected void requestNotificationRuntimePermission() { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS); }
    protected boolean messageNotificationsEnabled() { return MessageNotificationScheduler.isEnabled(requireContext()); }
    protected void setMessageNotificationsEnabled(boolean enabled) {
        if (enabled) MessageNotificationScheduler.enable(requireContext());
        else MessageNotificationScheduler.disable(requireContext());
    }
}
