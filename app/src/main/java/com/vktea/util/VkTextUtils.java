package com.vktea.util;

import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.view.View;

import com.vktea.R;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class VkTextUtils {

    public interface ClickListener {
        void onClick(String url);
    }

    private static final Pattern VK_LINK = Pattern.compile("\\[([^|\\]]+)\\|([^\\]]+)\\]");
    /** Адрес со схемой, адрес без схемы (www или домен), хэштег, упоминание. В адрес не входят решётка-разделитель «заголовок|адрес» и кавычки. */
    private static final Pattern AUTO_LINK = Pattern.compile(
            "(?<url>https?://[^\\s|<>\"]+)"
                    + "|(?<![\\w@#/.&=%-])(?:(?:www\\.)?(?:(?:[a-z0-9][a-z0-9-]*\\.)+)"
                    + "(?:ru|com|net|org|ua|by|kz|uz|md|az|ge|am|kg|lt|lv|ee|pl|de|fr|uk|co|io|ai|dev|app|me|info|biz|online|site|xyz|top|tv|gg|to|so|club|blog|news|cloud|pro|su|рф)(?:/[^\\s|<>\"]*)?(?![a-z0-9-])"
                    + "|(?<tag>#[\\w\\u0400-\\u04FF]+)"
                    + "|(?<user>@[a-zA-Z][\\w\\-.]*))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** Знаки, которые относятся к предложению, а не к адресу в его конце. */
    private static final String TRAILING = ".,!?;:\\]}'\"»”’…";

    public static CharSequence parse(String raw, int linkColor, ClickListener listener) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        SpannableStringBuilder builder = new SpannableStringBuilder();
        Matcher vkLink = VK_LINK.matcher(raw);
        int last = 0;
        while (vkLink.find()) {
            builder.append(raw, last, vkLink.start());
            String url = vkLink.group(1);
            String title = vkLink.group(2);
            // VK прячет настоящий адрес в конце заголовка: «[#alias|подпись|адрес]». Показываем подпись,
            // а открываем адрес. Ссылка вида «[#тег|подпись]» ведёт на поиск записей по хэштегу.
            int pipe = title.lastIndexOf('|');
            if (pipe >= 0 && isAddress(title.substring(pipe + 1).trim())) {
                url = title.substring(pipe + 1).trim();
                title = title.substring(0, pipe).trim();
            }
            if (url.startsWith("#")) {
                url = "https://vk.com/search?c[q]=" + android.net.Uri.encode(url) + "&c[section]=statuses";
            }
            int start = builder.length();
            builder.append(title);
            applySpan(builder, start, builder.length(), url, linkColor, listener);
            last = vkLink.end();
        }
        builder.append(raw, last, raw.length());

        // Замены укорачивают текст, поэтому совпадения собираем заранее и применяем с конца.
        Matcher auto = AUTO_LINK.matcher(builder.toString());
        List<int[]> found = new ArrayList<>();
        List<String> kinds = new ArrayList<>();
        while (auto.find()) {
            // В паре «заголовок|адрес» заголовок остаётся текстом, ссылкой становится только адрес.
            String kind = auto.group("url") != null ? "url" : auto.group("tag") != null ? "tag"
                    : auto.group("user") != null ? "user" : "site";
            if (kind.equals("site") && builder.subSequence(auto.end(), Math.min(builder.length(), auto.end() + 5))
                    .toString().startsWith("|http")) continue;
            found.add(new int[]{auto.start(), auto.end()});
            kinds.add(kind);
        }
        for (int index = found.size() - 1; index >= 0; index--) {
            int start = found.get(index)[0];
            int end = found.get(index)[1];
            String kind = kinds.get(index);
            if (builder.getSpans(start, end, ClickableSpan.class).length > 0) continue;
            String shown = trimTail(builder.subSequence(start, end).toString());
            if (shown.isEmpty()) continue;
            String url;
            if (kind.equals("url")) url = shown;
            else if (kind.equals("tag")) url = "https://vk.com/search?c[q]=" + android.net.Uri.encode(shown) + "&c[section]=statuses";
            else if (kind.equals("user")) url = "https://vk.com/" + shown.substring(1);
            else url = "https://" + shown;
            // Ссылки-обёртки away.php показывают адрес, куда они ведут; остальной текст не меняется,
            // знаки препинания в конце остаются в предложении, просто ссылка их не накрывает.
            String piece = builder.subSequence(start, end).toString();
            String display = kind.equals("url") ? displayOf(shown) : shown;
            // Меняется только сама ссылка: хвост из знаков препинания остаётся в предложении.
            if (!display.equals(shown)) builder.replace(start, start + shown.length(), display);
            applySpan(builder, start, start + display.length(), url, linkColor, listener);
        }
        return builder;
    }

    private static final Pattern AWAY = Pattern.compile(
            "(?i)^(?:https?://)?(?:[a-z0-9-]+\\.)?vk(?:ontakte)?\\.[a-z]+/away\\.php\\?(?:.*&)?(?:amp;)?to=([^&#]+)");

    /** @return адрес из обёртки vk.com/away.php?to=... либо исходная строка. */
    static String displayOf(String url) {
        Matcher away = AWAY.matcher(url);
        if (!away.find()) return url;
        String target = android.net.Uri.decode(away.group(1)).trim();
        return target.startsWith("http://") || target.startsWith("https://") ? target : url;
    }

    /** Похоже ли на адрес: со схемой или домен из нескольких частей. */
    private static boolean isAddress(String value) {
        if (value.startsWith("http://") || value.startsWith("https://") || value.startsWith("//")) return true;
        return value.matches("(?i)(?:[a-z0-9][a-z0-9-]*\\.)+[a-z\\u0400-\\u04FF]{2,24}(?:[/?#]\\S*)?");
    }

    /** Цвет ссылок в тексте записи: как у имени автора в классике, фирменный синий в современной теме. */
    public static int linkColor(Context context) {
        return com.vktea.ui.TeaColors.get(context, com.vktea.ui.AppearanceSettings.isStyleB(context)
                ? R.color.vk_blue : R.color.post_name);
    }

    /** Отрезает от адреса замыкающие знаки препинания; закрывающая скобка остаётся, если была открывающая. */
    static String trimTail(String url) {
        String result = url;
        while (result.length() > 4) {
            char last = result.charAt(result.length() - 1);
            if (TRAILING.indexOf(last) < 0) break;
            if (last == ')' && count(result, '(') >= count(result, ')')) break;
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static int count(String text, char letter) {
        int total = 0;
        for (int index = 0; index < text.length(); index++) if (text.charAt(index) == letter) total++;
        return total;
    }

    private static void applySpan(SpannableStringBuilder builder, int start, int end,
                                  String url, int color, ClickListener listener) {
        ClickableSpan span = new ClickableSpan() {
            @Override
            public void onClick(View widget) {
                if (listener != null) {
                    listener.onClick(url);
                }
            }

            @Override
            public void updateDrawState(TextPaint ds) {
                ds.setColor(color);
                ds.setUnderlineText(false);
            }
        };
        builder.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        builder.setSpan(new ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
}
