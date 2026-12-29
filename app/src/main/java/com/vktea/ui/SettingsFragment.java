package com.vktea.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.vktea.BuildConfig;
import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.AuthActivity;
import com.vktea.auth.Session;
import com.vktea.msg.ChatPrivacyPreferences;
import com.vktea.msg.MessageAvatars;
import com.vktea.msg.MessageNotificationScheduler;
import com.vktea.ui.SettingsItems.Kind;
import com.vktea.ui.SettingsItems.Row;

import org.json.JSONObject;

import java.util.Collections;
import java.util.List;

/**
 * Настройки. Без аргумента «section» это верхний уровень: список разделов в стиле Coffee
 * для классической темы или одна страница с группами для современной. С аргументом
 * показываются строки одного раздела, их открывает {@link SettingsSectionActivity}.
 */
public class SettingsFragment extends Fragment implements CardListDecoration.Blocks {
    private static final String ARG_SECTION = "section";
    private static final String PENDING_NOTIFICATION_GENERATION = "notification_permission_generation";
    private static final String PENDING_NOTIFICATION_ACCOUNT = "notification_permission_account";

    @Nullable private String section;
    private boolean modern;
    private List<Row> rows = Collections.emptyList();
    @Nullable private RecyclerView list;
    private String profileName;
    private String profileStatus;
    private String profilePhoto;
    private boolean profileRequested;

    private long pendingNotificationGeneration = -1;
    private String pendingNotificationAccount;
    /** Что показывает переключатель уведомлений, пока сохранённое значение не поспело за ним. */
    @Nullable private Boolean notificationOverride;
    private boolean notificationPermissionDenied;
    private final ActivityResultLauncher<String> notificationPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), this::onNotificationPermissionResult);
    private final ActivityResultLauncher<Intent> sectionScreen = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) return;
                String action = result.getData().getStringExtra(SettingsSectionActivity.EXTRA_ACTION);
                if (action != null) runHostAction(action);
            });

    /** Верхний уровень настроек. */
    public SettingsFragment() { }

    /** Экран одного раздела. */
    public static SettingsFragment section(String key) {
        SettingsFragment fragment = new SettingsFragment();
        fragment.setArguments(arguments(key));
        return fragment;
    }

    /** Помечает уже созданный фрагмент, в том числе подкласс, как экран раздела. */
    public static void selectSection(Fragment fragment, String key) {
        fragment.setArguments(arguments(key));
    }

    private static Bundle arguments(String key) {
        Bundle args = new Bundle();
        args.putString(ARG_SECTION, key);
        return args;
    }

    @Override public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        Bundle args = getArguments();
        section = args == null ? null : args.getString(ARG_SECTION);
        modern = section == null && AppearanceSettings.isStyleB(requireContext());
        rows = section != null ? SettingsItems.section(section)
                : modern ? SettingsItems.page() : SettingsItems.hub();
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

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_list, container, false);
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context context = requireContext();
        list = view.findViewById(R.id.settings_list);
        list.setLayoutManager(new LinearLayoutManager(context));
        if (modern) {
            list.setBackgroundColor(TeaColors.get(context, R.color.page_background));
        } else {
            list.setBackgroundColor(ContextCompat.getColor(context, R.color.card_substrate));
            list.addItemDecoration(new CardListDecoration(this, context).dividers(section != null));
        }
        list.setAdapter(new RowAdapter());
    }

    @Override public void onResume() {
        super.onResume();
        // Пункты могли измениться в другом экране: перечитываем состояния при возврате.
        RecyclerView view = list;
        if (view != null && view.getAdapter() != null) view.getAdapter().notifyDataSetChanged();
    }

    @Override public void onDestroyView() {
        list = null;
        super.onDestroyView();
    }

    /** Границы карточек классической темы: строки раздела склеены в одну карточку, пункты списка идут блоками. */
    @Override public int blockFlags(int position) {
        if (modern || position < 0 || position >= rows.size()) return 0;
        Row row = rows.get(position);
        Row before = position > 0 ? rows.get(position - 1) : null;
        Row after = position < rows.size() - 1 ? rows.get(position + 1) : null;
        switch (row.kind) {
            case PROFILE:
            case BUTTON:
                return CardListDecoration.TOP | CardListDecoration.BOTTOM;
            case NAV: {
                boolean first = before == null || before.kind != Kind.NAV;
                boolean last = after == null || after.kind != Kind.NAV;
                return (first ? CardListDecoration.TOP : 0) | (last ? CardListDecoration.BOTTOM : 0);
            }
            case SWITCH:
            case ACTION:
            case STATUS: {
                if (section == null) return 0;
                boolean first = before == null || !cardRow(before);
                boolean last = after == null || !cardRow(after);
                return (first ? CardListDecoration.TOP : 0) | (last ? CardListDecoration.BOTTOM : 0);
            }
            default:
                return 0;
        }
    }

    private static boolean cardRow(Row row) {
        return row.kind == Kind.SWITCH || row.kind == Kind.ACTION || row.kind == Kind.STATUS;
    }

    private int indexOf(String key) {
        for (int index = 0; index < rows.size(); index++) {
            if (key.equals(rows.get(index).key)) return index;
        }
        return RecyclerView.NO_POSITION;
    }

    /** Перерисовывает одну строку, например когда ответ сети или разрешение системы изменил состояние. */
    private void rebind(String key) {
        RecyclerView view = list;
        if (view == null) return;
        int position = indexOf(key);
        // Ищем среди прикреплённых строк: поиск по позиции отклоняется, пока список не перерисован.
        for (int index = 0; index < view.getChildCount(); index++) {
            RecyclerView.ViewHolder holder = view.getChildViewHolder(view.getChildAt(index));
            if (holder.getBindingAdapterPosition() == position) {
                if (holder instanceof Views && view.getAdapter() instanceof RowAdapter) {
                    ((RowAdapter) view.getAdapter()).bind((Views) holder, position);
                }
                return;
            }
        }
    }

    private final class RowAdapter extends RecyclerView.Adapter<Views> {
        private static final int MODERN_PROFILE = 100, MODERN_GROUP = 101, MODERN_ROW = 102,
                MODERN_STATUS = 103, MODERN_LOGOUT = 104;
        private static final int TYPE_SWITCH = Kind.SWITCH.ordinal(), TYPE_ACTION = Kind.ACTION.ordinal();

        @Override public int getItemViewType(int position) {
            Row row = rows.get(position);
            if (!modern) return row.kind.ordinal();
            switch (row.kind) {
                case PROFILE: return MODERN_PROFILE;
                case GROUP: return MODERN_GROUP;
                case SWITCH:
                case ACTION: return MODERN_ROW;
                case BUTTON: return MODERN_LOGOUT;
                default: return MODERN_STATUS;
            }
        }

        @NonNull @Override public Views onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            View item;
            if (modern) {
                switch (viewType) {
                    case MODERN_PROFILE: item = inflater.inflate(R.layout.item_settings_b_profile, parent, false); break;
                    case MODERN_GROUP: item = inflater.inflate(R.layout.item_settings_b_group, parent, false); break;
                    case MODERN_ROW: item = inflater.inflate(R.layout.item_settings_b_row, parent, false); break;
                    case MODERN_LOGOUT: item = inflater.inflate(R.layout.item_settings_b_logout, parent, false); break;
                    default: item = inflater.inflate(R.layout.item_settings_status, parent, false); break;
                }
            } else {
                switch (Kind.values()[viewType]) {
                    case PROFILE: item = inflater.inflate(R.layout.item_settings_profile, parent, false); break;
                    case TITLE: item = inflater.inflate(R.layout.item_settings_title, parent, false); break;
                    case NAV: item = inflater.inflate(R.layout.item_settings_nav, parent, false); break;
                    case SWITCH: item = inflater.inflate(R.layout.item_settings_switch, parent, false); break;
                    case ACTION: item = inflater.inflate(R.layout.item_settings_action, parent, false); break;
                    case STATUS: item = inflater.inflate(R.layout.item_settings_status, parent, false); break;
                    case BUTTON: item = inflater.inflate(R.layout.item_settings_button, parent, false); break;
                    default: item = inflater.inflate(R.layout.item_settings_pad, parent, false); break;
                }
            }
            return new Views(item);
        }

        @Override public int getItemCount() { return rows.size(); }

        @Override public void onBindViewHolder(@NonNull Views holder, int position) {
            bind(holder, position);
        }

        void bind(@NonNull Views views, int position) {
            Row row = rows.get(position);
            views.reset();
            switch (row.kind) {
                case PAD:
                    break;
                case TITLE:
                case GROUP:
                    if (views.icon != null) views.icon.setImageResource(row.icon);
                    views.title.setText(row.title);
                    break;
                case PROFILE:
                    bindProfile(views);
                    break;
                case NAV:
                    views.icon.setImageResource(row.icon);
                    views.title.setText(row.title);
                    views.itemView.setOnClickListener(v -> {
                        if (row.section != null) openSection(row.section);
                        else performAction(row.key);
                    });
                    break;
                case SWITCH:
                    bindSwitch(views, row);
                    break;
                case ACTION:
                    bindAction(views, row);
                    break;
                case STATUS:
                    bindStatus(views, row);
                    break;
                case BUTTON:
                    views.title.setText(row.title);
                    views.itemView.setId(R.id.settings_logout);
                    views.itemView.setOnClickListener(v -> confirmLogout());
                    break;
                default:
                    break;
            }
            if (modern) styleModern(views, position);
        }
    }

    private void bindProfile(Views views) {
        if (profileName != null) {
            views.name.setText(profileName);
            views.status.setText(profileStatus);
        }
        Context context = requireContext();
        String userId = Session.getUserId(context);
        long id = 0;
        try { id = Long.parseLong(userId == null ? "" : userId); }
        catch (NumberFormatException ignored) { }
        MessageAvatars.bind(views.avatar, id, profilePhoto == null ? "" : profilePhoto, false);
        if (!profileRequested) {
            profileRequested = true;
            VKApi.get(context, "users.get", "fields=photo_100,status", new VKApi.Callback() {
                @Override public void success(JSONObject response) {
                    try {
                        JSONObject user = response.getJSONArray("response").getJSONObject(0);
                        profileName = getString(R.string.settings_profile_full_name,
                                user.optString("first_name"), user.optString("last_name"));
                        profileStatus = user.optString("status", "в сети");
                        profilePhoto = user.optString("photo_100", "");
                        Activity host = getActivity();
                        if (host != null) host.runOnUiThread(() -> rebind(SettingsItems.PROFILE));
                    } catch (Exception ignored) {
                        // Без сети остаётся прежняя шапка.
                    }
                }

                @Override public void error(Exception e) { }
            });
        }
    }

    private void bindSwitch(Views views, Row row) {
        SwitchCompat toggle = views.toggle;
        toggle.setVisibility(View.VISIBLE);
        toggle.setId(switchId(row.key));
        toggle.setContentDescription(row.title != 0 ? getString(row.title) : null);
        boolean enabled = switchEnabled(row.key);
        toggle.setEnabled(enabled);
        toggle.setChecked(isChecked(row.key));
        views.itemView.setAlpha(enabled ? 1f : 0.5f);
        views.title.setText(row.title);
        if (row.summary != 0) {
            views.summary.setText(summaryFor(row));
            views.summary.setVisibility(View.VISIBLE);
        }
        toggle.setOnCheckedChangeListener((button, value) -> onSwitched(row.key, value));
    }

    private void bindAction(Views views, Row row) {
        if (SettingsItems.VERSION.equals(row.key)) {
            views.title.setText(getString(R.string.settings_version_details, getString(R.string.settings_version),
                    BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
        } else if (row.title != 0) views.title.setText(row.title);
        if (row.summary != 0) {
            views.summary.setText(getString(row.summary));
            views.summary.setVisibility(View.VISIBLE);
        }
        boolean clickable = !SettingsItems.VERSION.equals(row.key);
        if (SettingsItems.THEME_CATALOG.equals(row.key) && !rowEnabled(row.key)) clickable = false;
        views.itemView.setEnabled(clickable);
        views.itemView.setClickable(clickable);
        views.itemView.setFocusable(clickable);
        views.itemView.setAlpha(rowEnabled(row.key) ? 1f : 0.5f);
        if (clickable) views.itemView.setOnClickListener(v -> performAction(row.key));
        if (views.chevron != null && clickable) views.chevron.setVisibility(View.VISIBLE);
        switch (row.key) {
            case SettingsItems.APP_ICON:
                views.title.setId(R.id.settings_app_icon);
                com.vktea.ui.icon.IconSettingsBinder.bind(views.title);
                break;
            case SettingsItems.THEME_CATALOG: views.itemView.setId(R.id.settings_theme_catalog); break;
            case SettingsItems.MENU_ORDER: views.itemView.setId(R.id.settings_menu_order); break;
            case SettingsItems.PIN: views.itemView.setId(R.id.settings_pin_entry); break;
            case SettingsItems.CLEAR_CACHE: views.itemView.setId(R.id.settings_clear_cache); break;
            case SettingsItems.FEEDBACK: views.itemView.setId(R.id.settings_report); break;
            case SettingsItems.CHECK_UPDATES: views.itemView.setId(R.id.settings_check_updates); break;
            case SettingsItems.VERSION: views.title.setId(R.id.settings_version); break;
            default: break;
        }
    }

    private void bindStatus(Views views, Row row) {
        if (!SettingsItems.NOTIFICATION_STATUS.equals(row.key)) {
            views.title.setText(row.title);
            return;
        }
        views.title.setId(R.id.settings_message_notifications_blocked);
        boolean enabled = messageNotificationsEnabled();
        boolean needsSession = enabled && !hasNotificationSession();
        boolean blocked = (enabled || notificationPermissionDenied) && !canPostNotifications();
        views.title.setVisibility(needsSession || blocked ? View.VISIBLE : View.GONE);
        views.title.setText(needsSession ? R.string.settings_message_notifications_waiting_sign_in
                : R.string.settings_message_notifications_blocked);
    }

    /** Карточки современной темы: группы склеены, у краёв группы скруглены внешние углы. */
    private void styleModern(Views views, int position) {
        Row row = rows.get(position);
        Row before = position > 0 ? rows.get(position - 1) : null;
        Row after = position < rows.size() - 1 ? rows.get(position + 1) : null;
        switch (row.kind) {
            case PROFILE:
            case BUTTON:
                card(views.itemView, true, true);
                break;
            case SWITCH:
            case ACTION:
            case STATUS: {
                boolean first = before == null || before.kind == Kind.GROUP;
                boolean last = after == null || after.kind == Kind.GROUP || after.kind == Kind.BUTTON;
                card(views.itemView, first, last);
                break;
            }
            default:
                break;
        }
    }

    private void card(View item, boolean first, boolean last) {
        Context context = item.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        float radius = 18 * density;
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(ContextCompat.getColor(context, R.color.bg_card));
        shape.setCornerRadii(new float[]{
                first ? radius : 0, first ? radius : 0, first ? radius : 0, first ? radius : 0,
                last ? radius : 0, last ? radius : 0, last ? radius : 0, last ? radius : 0});
        item.setBackground(shape);
        item.setClipToOutline(true);
        // Состояние нажатия уходит на передний план, иначе прямоугольная подсветка вылезет за скругление.
        TypedValue ripple = new TypedValue();
        if (item.isClickable() && context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
                && ripple.resourceId != 0) {
            item.setForeground(ContextCompat.getDrawable(context, ripple.resourceId));
        }
        if (item.getLayoutParams() instanceof RecyclerView.LayoutParams) {
            ((RecyclerView.LayoutParams) item.getLayoutParams()).setMargins(Math.round(12 * density),
                    first ? Math.round(4 * density) : 0, Math.round(12 * density), last ? Math.round(8 * density) : 0);
        }
    }

    private static int switchId(String key) {
        switch (key) {
            case SettingsItems.HIDE_READ: return R.id.settings_hide_read_receipts;
            case SettingsItems.HIDE_TYPING: return R.id.settings_hide_typing;
            case SettingsItems.MESSAGE_NOTIFICATIONS: return R.id.settings_message_notifications;
            case SettingsItems.MODERN_THEME: return R.id.settings_style_b_switch;
            case SettingsItems.DARK_THEME: return R.id.settings_dark_theme_switch;
            case SettingsItems.COVER_THEME: return R.id.settings_cover_theme_switch;
            default: return View.NO_ID;
        }
    }

    private boolean isChecked(String key) {
        Context context = requireContext();
        switch (key) {
            case SettingsItems.DARK_THEME: return darkModeOn(context);
            case SettingsItems.MODERN_THEME: return AppearanceSettings.isStyleB(context);
            case SettingsItems.COVER_THEME: return AppearanceSettings.isCoverThemeEnabled(context);
            case SettingsItems.HIDE_READ: return ChatPrivacyPreferences.hideReadReceipts(context);
            case SettingsItems.HIDE_TYPING: return ChatPrivacyPreferences.hideTyping(context);
            case SettingsItems.MESSAGE_NOTIFICATIONS:
                return notificationOverride != null ? notificationOverride : messageNotificationsEnabled();
            default: return false;
        }
    }

    private static boolean darkModeOn(Context context) {
        String mode = AppearanceSettings.getMode(context);
        return AppearanceSettings.DARK.equals(mode) || (AppearanceSettings.SYSTEM.equals(mode)
                && (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES);
    }

    private boolean switchEnabled(String key) {
        switch (key) {
            case SettingsItems.DARK_THEME: return !AppearanceSettings.isStyleB(requireContext());
            case SettingsItems.COVER_THEME: return AppearanceSettings.canUseCoverTheme(requireActivity());
            default: return true;
        }
    }

    /** Каталог тем закрыт в современной теме: у неё своя палитра. */
    private boolean rowEnabled(String key) {
        return !SettingsItems.THEME_CATALOG.equals(key) || !AppearanceSettings.isStyleB(requireContext());
    }

    private String summaryFor(Row row) {
        if (SettingsItems.COVER_THEME.equals(row.key) && !AppearanceSettings.canUseCoverTheme(requireActivity())) {
            return getString(R.string.settings_cover_theme_unavailable);
        }
        return getString(row.summary);
    }

    private void onSwitched(String key, boolean value) {
        Context context = requireContext();
        switch (key) {
            case SettingsItems.DARK_THEME:
                AppearanceSettings.setMode(requireActivity(), value ? AppearanceSettings.DARK : AppearanceSettings.LIGHT);
                break;
            case SettingsItems.MODERN_THEME:
                // Вложенный экран закрываем заранее: после смены оформления главный экран показывает другую раскладку.
                if (section != null && requireActivity() instanceof SettingsSectionActivity) requireActivity().finish();
                AppearanceSettings.setStyleB(requireActivity(), value);
                break;
            case SettingsItems.COVER_THEME:
                try { AppearanceSettings.setCoverThemeEnabled(requireActivity(), value); }
                catch (UnsupportedOperationException unavailable) {
                    rebind(key);
                    Toast.makeText(context, R.string.settings_cover_theme_unavailable, Toast.LENGTH_LONG).show();
                }
                break;
            case SettingsItems.HIDE_READ:
                ChatPrivacyPreferences.setHideReadReceipts(context, value);
                break;
            case SettingsItems.HIDE_TYPING:
                ChatPrivacyPreferences.setHideTyping(context, value);
                break;
            case SettingsItems.MESSAGE_NOTIFICATIONS:
                onNotificationSwitch(value);
                break;
            default:
                break;
        }
    }

    /** Открывает вложенный экран раздела; результатом возвращается действие для MainActivity. */
    protected void openSection(String key) {
        Activity host = getActivity();
        if (host == null) return;
        sectionScreen.launch(new Intent(host, SettingsSectionActivity.class)
                .putExtra(SettingsSectionActivity.EXTRA_SECTION, key));
    }

    private void performAction(String key) {
        Context context = requireContext();
        switch (key) {
            case SettingsItems.THEME_CATALOG:
                startActivity(new Intent(context, ThemeCatalogActivity.class));
                break;
            case SettingsItems.PIN:
                startActivity(new Intent(context, com.vktea.pin.PinSettingsActivity.class));
                break;
            case SettingsItems.CLEAR_CACHE:
                clearCache();
                break;
            case SettingsItems.FEEDBACK:
                BugReporter.report(context);
                break;
            case SettingsItems.PROJECT_SITE:
                com.vktea.util.Links.open(context, "https://explorertnt.github.io/vk-tea/");
                break;
            case SettingsItems.PROJECT_CODE:
                com.vktea.util.Links.open(context, "https://github.com/explorerTNT/vk-tea");
                break;
            case SettingsItems.MENU_ORDER:
            case SettingsItems.CHECK_UPDATES:
                if (section != null) requestHostAction(key);
                else runHostAction(key);
                break;
            default:
                break;
        }
    }

    /** Действие, которому нужен сам экран приложения: порядок меню и проверка обновлений. */
    protected void runHostAction(String key) {
        Activity host = getActivity();
        if (!(host instanceof MainActivity)) return;
        if (SettingsItems.MENU_ORDER.equals(key)) ((MainActivity) host).showMenuOrderSettings();
        else if (SettingsItems.CHECK_UPDATES.equals(key)) ((MainActivity) host).checkForUpdatesPublic();
    }

    /** Из вложенного экрана действие возвращается в главный экран результатом. */
    protected void requestHostAction(String key) {
        Activity host = getActivity();
        if (host == null) return;
        host.setResult(Activity.RESULT_OK, new Intent().putExtra(SettingsSectionActivity.EXTRA_ACTION, key));
        host.finish();
    }

    private void clearCache() {
        Context app = requireContext().getApplicationContext();
        new Thread(() -> {
            Glide.get(app).clearDiskCache();
            MessageAvatars.clearCache(app);
            com.vktea.api.VKApi.clearCache(app);
            Activity host = getActivity();
            if (host == null) return;
            host.runOnUiThread(() -> {
                if (!isAdded()) return;
                Toast.makeText(app, R.string.cache_cleared, Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    private void confirmLogout() {
        Context context = requireContext();
        new androidx.appcompat.app.AlertDialog.Builder(context)
                .setTitle(R.string.settings_logout_confirm)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    try { Session.clear(context); }
                    catch (IllegalStateException failure) {
                        Toast.makeText(context, R.string.session_storage_failed, Toast.LENGTH_LONG).show();
                        return;
                    }
                    Intent intent = new Intent(context, AuthActivity.class);
                    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(intent);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void onNotificationSwitch(boolean checked) {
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
        catch (RuntimeException failure) {
            setNotificationSwitch(false);
            Toast.makeText(requireContext(), R.string.settings_message_notifications_error, Toast.LENGTH_LONG).show();
            return;
        }
        boolean enabled = messageNotificationsEnabled();
        setNotificationSwitch(enabled);
        if (!enabled) Toast.makeText(requireContext(), R.string.settings_message_notifications_error, Toast.LENGTH_LONG).show();
        refreshMessageNotificationState();
    }

    /** Переключатель показывает состояние настройки, даже если его пришлось вернуть вручную. */
    private void setNotificationSwitch(boolean checked) {
        notificationOverride = checked == messageNotificationsEnabled() ? null : checked;
        rebind(SettingsItems.MESSAGE_NOTIFICATIONS);
    }

    private void refreshMessageNotificationState() {
        rebind(SettingsItems.MESSAGE_NOTIFICATIONS);
        rebind(SettingsItems.NOTIFICATION_STATUS);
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
        return android.os.Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
                requireContext(), android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    protected boolean canPostNotifications() { return MessageNotificationScheduler.canPostNotifications(requireContext()); }
    protected void requestNotificationRuntimePermission() { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS); }
    protected boolean messageNotificationsEnabled() { return MessageNotificationScheduler.isEnabled(requireContext()); }
    protected void setMessageNotificationsEnabled(boolean enabled) {
        if (enabled) MessageNotificationScheduler.enable(requireContext());
        else MessageNotificationScheduler.disable(requireContext());
    }

    /** Ссылки на представления строки; лишние для данной раскладки остаются пустыми. */
    private static final class Views extends RecyclerView.ViewHolder {
        @Nullable final ImageView avatar;
        @Nullable final ImageView icon;
        @Nullable final ImageView chevron;
        @Nullable final TextView name;
        @Nullable final TextView status;
        @Nullable final TextView title;
        @Nullable final TextView summary;
        @Nullable final SwitchCompat toggle;

        Views(@NonNull View item) {
            super(item);
            avatar = item.findViewById(R.id.settings_avatar);
            icon = item.findViewById(R.id.settings_row_icon);
            chevron = item.findViewById(R.id.settings_row_chevron);
            name = item.findViewById(R.id.settings_name);
            status = item.findViewById(R.id.settings_status);
            title = item.findViewById(R.id.settings_row_title);
            summary = item.findViewById(R.id.settings_row_summary);
            toggle = item.findViewById(R.id.settings_row_switch);
        }

        void reset() {
            itemView.setOnClickListener(null);
            itemView.setId(View.NO_ID);
            itemView.setAlpha(1f);
            itemView.setEnabled(true);
            itemView.setClickable(false);
            itemView.setFocusable(false);
            if (title != null) {
                // Идентификаторы вроде settings_app_icon присваиваются строке при заполнении.
                title.setId(R.id.settings_row_title);
                title.setVisibility(View.VISIBLE);
            }
            if (summary != null) summary.setVisibility(View.GONE);
            if (toggle != null) {
                toggle.setOnCheckedChangeListener(null);
                toggle.setId(R.id.settings_row_switch);
                toggle.setContentDescription(null);
                // Переключатель есть только у строк-переключателей; у прочих строк место занимает стрелка.
                toggle.setVisibility(View.GONE);
            }
            if (chevron != null) chevron.setVisibility(View.GONE);
        }
    }
}
