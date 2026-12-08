package com.vktea.util;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes account data from diagnostic text before it leaves the device: URL queries,
 * values of every key except a few harmless ones, long digit runs and e-mail addresses.
 */
public final class ReportSanitizer {

    private static final int MAX_LINE = 400;
    private static final int MAX_LINES = 100;
    private static final int MAX_BLOCK = 12000;
    private static final int MAX_TEXT = 100;
    private static final String MASK = "***";

    private static final Pattern URL = Pattern.compile("https?://[^\\s|\"'<>]+");
    private static final Pattern PAIR = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)=(\"[^\"]*\"|'[^']*'|[^\\s&,|\"']+)");
    private static final Pattern JSON = Pattern.compile("\"([A-Za-z_][A-Za-z0-9_]*)\"\\s*:\\s*(\"[^\"]*\"|[^,}\\]\\s]+)");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern IDS = Pattern.compile("\\d{4,}");
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]");
    private static final Pattern SAFE_VALUE = Pattern.compile("[A-Za-z0-9_.-]{1,40}");
    private static final Pattern TEXT_KEYS = Pattern.compile("(desc|description|error_description)");

    private static final Set<String> SAFE_KEYS = new HashSet<>(Arrays.asList(
            "v", "https", "lang", "http", "status", "error", "error_type", "validation_type",
            "grant_type", "client_id", "scope", "expires_in", "type"));

    private ReportSanitizer() {
    }

    public static String block(String dump) {
        if (dump == null || dump.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int kept = 0;
        for (String raw : dump.split("\n")) {
            String line = line(raw);
            if (line.isEmpty()) {
                continue;
            }
            if (kept >= MAX_LINES || sb.length() + line.length() + 1 > MAX_BLOCK) {
                break;
            }
            sb.append(line).append('\n');
            kept++;
        }
        return sb.toString();
    }

    public static String line(String raw) {
        if (raw == null) {
            return "";
        }
        String line = CONTROL.matcher(raw).replaceAll(" ");
        line = stripQueries(line);
        line = replace(line, PAIR, "=");
        line = replace(line, JSON, ":");
        line = EMAIL.matcher(line).replaceAll("<email>");
        line = IDS.matcher(line).replaceAll("#");
        return line.length() > MAX_LINE ? line.substring(0, MAX_LINE) : line;
    }

    private static String stripQueries(String line) {
        Matcher matcher = URL.matcher(line);
        if (!matcher.find()) {
            return line;
        }
        StringBuffer sb = new StringBuffer();
        do {
            String url = matcher.group();
            int query = url.indexOf('?');
            int fragment = url.indexOf('#');
            if (fragment >= 0 && (query < 0 || fragment < query)) {
                query = fragment;
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(query < 0 ? url : url.substring(0, query)));
        } while (matcher.find());
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String replace(String line, Pattern pattern, String separator) {
        Matcher matcher = pattern.matcher(line);
        if (!matcher.find()) {
            return line;
        }
        StringBuffer sb = new StringBuffer();
        do {
            String key = matcher.group(1);
            String value = matcher.group(2);
            String bare = unquote(value);
            String lower = key.toLowerCase(Locale.US);
            String replacement;
            if (TEXT_KEYS.matcher(lower).matches()) {
                replacement = key + separator + cut(bare, MAX_TEXT);
            } else if (SAFE_KEYS.contains(lower) && SAFE_VALUE.matcher(bare).matches()) {
                replacement = key + separator + value;
            } else {
                replacement = key + separator + quote(value) + MASK + quote(value);
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        } while (matcher.find());
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String unquote(String value) {
        boolean quoted = value.length() >= 2 && (value.startsWith("\"") || value.startsWith("'"));
        return quoted ? value.substring(1, value.length() - 1) : value;
    }

    private static String quote(String value) {
        return value.startsWith("\"") ? "\"" : value.startsWith("'") ? "'" : "";
    }

    private static String cut(String value, int limit) {
        return value.length() > limit ? value.substring(0, limit) : value;
    }
}
