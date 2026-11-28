package com.vktea.menu;

import static org.junit.Assert.*;

import com.vktea.friends.Friend;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.TimeZone;
import org.junit.Test;

public class BirthdayDatesTest {
    private static Friend friend(long id, String birthday) {
        return new Friend(id, "Friend" + id, "", "", false, false, 0, 0, "", birthday);
    }
    static Calendar date(int year, int month, int day) {
        Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("Europe/Moscow"));
        calendar.clear();
        calendar.set(year, month - 1, day, 12, 0);
        return calendar;
    }

    @Test public void todayTakesPrecedenceOverTomorrowAndDatesWithoutYearWork() {
        BirthdayDates.Result result = BirthdayDates.select(Arrays.asList(friend(2, "2.1.2000"),
                friend(1, "1.1"), friend(3, "1.1.1999")), date(2026, 1, 1));
        assertFalse(result.tomorrow);
        assertEquals(Arrays.asList(1L, 3L), Arrays.asList(result.friends.get(0).id, result.friends.get(1).id));
    }

    @Test public void tomorrowCrossesMonthAndYearAndInvalidDatesAreIgnored() {
        BirthdayDates.Result result = BirthdayDates.select(Arrays.asList(friend(1, "1.1"), friend(2, "31.2"),
                friend(3, ""), friend(4, "1.1.0000"), friend(5, "1.1.2026extra")), date(2025, 12, 31));
        assertTrue(result.tomorrow);
        assertEquals(1, result.friends.size());
        assertEquals(1, result.friends.get(0).id);
    }

    @Test public void leapDayExistsOnlyInLeapYears() {
        Friend leap = friend(1, "29.2");
        assertTrue(BirthdayDates.select(Collections.singletonList(leap), date(2024, 2, 28)).tomorrow);
        assertFalse(BirthdayDates.select(Collections.singletonList(leap), date(2024, 2, 29)).tomorrow);
        assertEquals(1, BirthdayDates.select(Collections.singletonList(leap), date(2024, 2, 29)).friends.size());
        assertTrue(BirthdayDates.select(Collections.singletonList(leap), date(2025, 2, 28)).friends.isEmpty());
        assertTrue(BirthdayDates.select(Collections.singletonList(leap), date(2025, 3, 1)).friends.isEmpty());
        assertTrue(BirthdayDates.select(Collections.singletonList(friend(2, "29.2.2023")), date(2024, 2, 29)).friends.isEmpty());
    }
}
