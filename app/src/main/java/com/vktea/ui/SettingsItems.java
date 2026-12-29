package com.vktea.ui;

import com.vktea.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Из чего состоят настройки. Пункты одни для обоих оформлений, различается только
 * раскладка: в классике это список разделов и вложенные экраны, как в Coffee,
 * в современной теме всё собрано на одну страницу с группами.
 */
public final class SettingsItems {
    public enum Kind { PROFILE, TITLE, NAV, SWITCH, ACTION, STATUS, BUTTON, PAD, GROUP }

    public static final String SECTION_APPEARANCE = "appearance";
    public static final String SECTION_MESSAGES = "messages";
    public static final String SECTION_NOTIFICATIONS = "notifications";
    public static final String SECTION_SECURITY = "security";
    public static final String SECTION_GENERAL = "general";
    public static final String SECTION_ABOUT = "about";

    public static final String PROFILE = "profile";
    public static final String DARK_THEME = "dark_theme";
    public static final String MODERN_THEME = "modern_theme";
    public static final String COVER_THEME = "cover_theme";
    public static final String THEME_CATALOG = "theme_catalog";
    public static final String APP_ICON = "app_icon";
    public static final String MENU_ORDER = "menu_order";
    public static final String HIDE_READ = "hide_read_receipts";
    public static final String HIDE_TYPING = "hide_typing";
    public static final String CHAT_HINT = "chat_hint";
    public static final String MESSAGE_NOTIFICATIONS = "message_notifications";
    public static final String NOTIFICATION_STATUS = "notification_status";
    public static final String PIN = "pin";
    public static final String CLEAR_CACHE = "clear_cache";
    public static final String FEEDBACK = "feedback";
    public static final String CHECK_UPDATES = "check_updates";
    public static final String VERSION = "version";
    public static final String PROJECT_SITE = "project_site";
    public static final String PROJECT_CODE = "project_code";
    public static final String LOGOUT = "logout";

    /** Одна строка любого списка настроек. */
    public static final class Row {
        public final Kind kind;
        public final String key;
        public final int title;
        public final int summary;
        public final int icon;
        public final String section;

        Row(Kind kind, String key, int title, int summary, int icon, String section) {
            this.kind = kind;
            this.key = key;
            this.title = title;
            this.summary = summary;
            this.icon = icon;
            this.section = section;
        }
    }

    private SettingsItems() { }

    /** Пункты, которые нужно показать в MainActivity: вложенный экран открывается только из классики. */
    public static boolean needsHost(String key) {
        return MENU_ORDER.equals(key) || CHECK_UPDATES.equals(key);
    }

    public static int sectionTitle(String section) {
        switch (section) {
            case SECTION_APPEARANCE: return R.string.settings_section_appearance;
            case SECTION_MESSAGES: return R.string.settings_chat_privacy;
            case SECTION_NOTIFICATIONS: return R.string.settings_section_notifications;
            case SECTION_SECURITY: return R.string.settings_section_security;
            case SECTION_GENERAL: return R.string.settings_section_general;
            default: return R.string.settings_about;
        }
    }

    /** Список разделов классической темы, порядок строк как в Coffee. */
    public static List<Row> hub() {
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(Kind.PROFILE, PROFILE, 0, 0, 0, null));
        rows.add(new Row(Kind.TITLE, "important", R.string.settings_hub_important, 0, 0, null));
        rows.add(new Row(Kind.NAV, SECTION_ABOUT, R.string.settings_hub_project, 0, R.drawable.ic_settings_coffee, SECTION_ABOUT));
        rows.add(new Row(Kind.PAD, "pad1", 0, 0, 0, null));
        rows.add(new Row(Kind.TITLE, "app", R.string.settings_hub_app, 0, 0, null));
        rows.add(new Row(Kind.NAV, SECTION_APPEARANCE, R.string.settings_section_appearance, 0, R.drawable.ic_settings_ui, SECTION_APPEARANCE));
        rows.add(new Row(Kind.NAV, SECTION_MESSAGES, R.string.settings_chat_privacy, 0, R.drawable.ic_settings_messages, SECTION_MESSAGES));
        rows.add(new Row(Kind.NAV, SECTION_SECURITY, R.string.settings_section_security, 0, R.drawable.ic_settings_security, SECTION_SECURITY));
        rows.add(new Row(Kind.PAD, "pad2", 0, 0, 0, null));
        rows.add(new Row(Kind.TITLE, "settings", R.string.section_settings, 0, 0, null));
        rows.add(new Row(Kind.NAV, SECTION_NOTIFICATIONS, R.string.settings_section_notifications, 0, R.drawable.ic_settings_notifications, SECTION_NOTIFICATIONS));
        rows.add(new Row(Kind.NAV, SECTION_GENERAL, R.string.settings_section_general, 0, R.drawable.ic_settings_general, SECTION_GENERAL));
        rows.add(new Row(Kind.TITLE, "help", R.string.settings_hub_help, 0, 0, null));
        rows.add(new Row(Kind.NAV, FEEDBACK, R.string.settings_feedback, 0, R.drawable.ic_settings_help, null));
        rows.add(new Row(Kind.PAD, "pad3", 0, 0, 0, null));
        rows.add(new Row(Kind.BUTTON, LOGOUT, R.string.settings_logout_button, 0, 0, null));
        return rows;
    }

    /** Строки одного раздела классической темы. */
    public static List<Row> section(String section) {
        List<Row> rows = new ArrayList<>();
        switch (section) {
            case SECTION_APPEARANCE:
                rows.add(switchRow(DARK_THEME, R.string.settings_dark_theme, 0));
                rows.add(switchRow(MODERN_THEME, R.string.settings_style_b, R.string.settings_style_b_summary));
                rows.add(switchRow(COVER_THEME, R.string.settings_cover_theme, R.string.settings_cover_theme_summary));
                rows.add(action(THEME_CATALOG, R.string.theme_catalog_settings, 0));
                rows.add(action(APP_ICON, 0, 0));
                rows.add(action(MENU_ORDER, R.string.settings_menu_order, 0));
                break;
            case SECTION_MESSAGES:
                rows.add(switchRow(HIDE_READ, R.string.settings_hide_read_receipts, R.string.settings_hide_read_receipts_details));
                rows.add(switchRow(HIDE_TYPING, R.string.settings_hide_typing, R.string.settings_hide_typing_details));
                rows.add(new Row(Kind.STATUS, CHAT_HINT, R.string.settings_chat_individual_hint, 0, 0, null));
                break;
            case SECTION_NOTIFICATIONS:
                rows.add(switchRow(MESSAGE_NOTIFICATIONS, R.string.settings_message_notifications_title,
                        R.string.settings_message_notifications_details));
                rows.add(new Row(Kind.STATUS, NOTIFICATION_STATUS, 0, 0, 0, null));
                break;
            case SECTION_SECURITY:
                rows.add(action(PIN, R.string.settings_pin_entry, 0));
                break;
            case SECTION_GENERAL:
                rows.add(action(CLEAR_CACHE, R.string.settings_clear_cache, 0));
                break;
            default:
                rows.add(action(VERSION, R.string.settings_version, 0));
                rows.add(action(CHECK_UPDATES, R.string.update_check, 0));
                rows.add(action(PROJECT_SITE, R.string.settings_project_site, R.string.settings_project_site_url));
                rows.add(action(PROJECT_CODE, R.string.settings_project_code, R.string.settings_project_code_url));
                break;
        }
        return rows;
    }

    /** Строки современной темы: профиль, затем группы с карточками. */
    public static List<Row> page() {
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(Kind.PROFILE, PROFILE, 0, 0, 0, null));
        rows.add(new Row(Kind.GROUP, SECTION_APPEARANCE, R.string.settings_appearance, 0, R.drawable.ic_settings_ui, null));
        rows.addAll(section(SECTION_APPEARANCE));
        rows.add(new Row(Kind.GROUP, SECTION_MESSAGES, R.string.settings_chat_privacy, 0, R.drawable.ic_settings_messages, null));
        rows.addAll(section(SECTION_MESSAGES));
        rows.add(new Row(Kind.GROUP, SECTION_NOTIFICATIONS, R.string.settings_section_notifications, 0,
                R.drawable.ic_settings_notifications, null));
        rows.addAll(section(SECTION_NOTIFICATIONS));
        rows.add(new Row(Kind.GROUP, SECTION_SECURITY, R.string.settings_section_security, 0, R.drawable.ic_settings_security, null));
        rows.addAll(section(SECTION_SECURITY));
        rows.add(new Row(Kind.GROUP, SECTION_ABOUT, R.string.settings_about, 0, R.drawable.ic_settings_coffee, null));
        rows.add(action(VERSION, R.string.settings_version, 0));
        rows.add(action(CHECK_UPDATES, R.string.update_check, 0));
        rows.add(action(PROJECT_SITE, R.string.settings_project_site, R.string.settings_project_site_url));
        rows.add(action(PROJECT_CODE, R.string.settings_project_code, R.string.settings_project_code_url));
        rows.add(action(CLEAR_CACHE, R.string.settings_clear_cache, 0));
        rows.add(action(FEEDBACK, R.string.settings_feedback, R.string.settings_report_details));
        rows.add(new Row(Kind.BUTTON, LOGOUT, R.string.settings_logout_button, 0, 0, null));
        return rows;
    }

    private static Row switchRow(String key, int title, int summary) {
        return new Row(Kind.SWITCH, key, title, summary, 0, null);
    }

    private static Row action(String key, int title, int summary) {
        return new Row(Kind.ACTION, key, title, summary, 0, null);
    }
}
