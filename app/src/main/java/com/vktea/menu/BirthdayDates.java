package com.vktea.menu;

import com.vktea.friends.Friend;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.GregorianCalendar;
import java.util.List;

/** Selects today, or tomorrow when nobody has a birthday today, using local calendar dates. */
public final class BirthdayDates {
    private BirthdayDates() { }

    public static final class Result {
        public final boolean tomorrow;
        public final List<Friend> friends;
        Result(boolean tomorrow, List<Friend> friends) {
            this.tomorrow = tomorrow;
            this.friends = Collections.unmodifiableList(friends);
        }
    }

    public static Result select(List<Friend> friends, Calendar today) {
        Calendar tomorrow = (Calendar) today.clone();
        tomorrow.add(Calendar.DAY_OF_MONTH, 1);
        List<Friend> current = new ArrayList<>(), next = new ArrayList<>();
        for (Friend friend : friends) {
            if (friend == null || friend.id <= 0) continue;
            int[] date = parse(friend.birthDate);
            if (date == null) continue;
            if (matches(date, today)) current.add(friend);
            else if (matches(date, tomorrow)) next.add(friend);
        }
        List<Friend> result = current.isEmpty() ? next : current;
        result.sort(Comparator.comparing((Friend friend) -> friend.name, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(friend -> friend.id));
        return new Result(current.isEmpty() && !next.isEmpty(), result);
    }

    private static boolean matches(int[] date, Calendar day) {
        return date[0] == day.get(Calendar.DAY_OF_MONTH) && date[1] == day.get(Calendar.MONTH) + 1;
    }

    private static int[] parse(String input) {
        if (input == null || !input.matches("[0-9]{1,2}\\.[0-9]{1,2}(\\.[0-9]{4})?")) return null;
        String[] parts = input.split("\\.");
        try {
            int day = Integer.parseInt(parts[0]), month = Integer.parseInt(parts[1]);
            int year = parts.length == 3 ? Integer.parseInt(parts[2]) : 2000;
            if (year < 1) return null;
            GregorianCalendar check = new GregorianCalendar(year, month - 1, day);
            check.setLenient(false);
            check.getTimeInMillis();
            return new int[]{day, month};
        } catch (IllegalArgumentException ignored) { return null; }
    }
}
