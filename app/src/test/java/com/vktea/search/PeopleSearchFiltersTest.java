package com.vktea.search;

import static org.junit.Assert.*;

import org.junit.Test;

public class PeopleSearchFiltersTest {
    @Test public void defaultsDoNotAddFilters() {
        assertEquals("q=anna", PeopleSearchFilters.defaults().appendTo("q=anna"));
        assertEquals("q=anna", PeopleSearchFilters.validate(0, "", "").appendTo("q=anna"));
    }

    @Test public void validSexAndBoundaryAgesAreEncodedAsVkParameters() {
        String params = PeopleSearchFilters.validate(1, "14", "80").appendTo("q=anna");
        assertTrue(params.startsWith("q=anna"));
        assertTrue(params.contains("&sex=1"));
        assertTrue(params.contains("&age_from=14"));
        assertTrue(params.contains("&age_to=80"));
        String male = PeopleSearchFilters.validate(2, "", "").appendTo("q=anna");
        assertTrue(male.contains("&sex=2"));
        assertFalse(male.contains("age_"));
    }

    @Test public void eitherAgeBoundCanBeUsedAloneAndEqualBoundsAreValid() {
        String from = PeopleSearchFilters.validate(0, "25", "").appendTo("q=x");
        assertTrue(from.contains("&age_from=25"));
        assertFalse(from.contains("age_to"));
        String to = PeopleSearchFilters.validate(0, "", "25").appendTo("q=x");
        assertFalse(to.contains("age_from"));
        assertTrue(to.contains("&age_to=25"));
        String exact = PeopleSearchFilters.validate(0, "25", "25").appendTo("q=x");
        assertTrue(exact.contains("&age_from=25"));
        assertTrue(exact.contains("&age_to=25"));
    }

    @Test public void rejectsInvalidAgeBoundsAndSex() {
        assertInvalid(-1, "", "");
        assertInvalid(3, "", "");
        assertInvalid(0, "13", "");
        assertInvalid(0, "", "81");
        assertInvalid(0, "30", "29");
        assertInvalid(0, "abc", "");
        assertInvalid(0, "", "10.5");
        assertInvalid(0, "999999999999999999999", "");
    }

    @Test public void locationIsValidatedAndOnlyNumericIdsAreSent() {
        PeopleSearchFilters f = PeopleSearchFilters.validate(1, "18", "30").withLocation(1, "Россия", 2, "Москва");
        assertEquals("q=x&sex=1&age_from=18&age_to=30&country=1&city=2", f.appendTo("q=x"));
        assertEquals("q=x&country=1", PeopleSearchFilters.defaults().withLocation(1, "Россия", 0, "").appendTo("q=x"));
        try { PeopleSearchFilters.defaults().withLocation(0, "", 2, "Москва"); fail(); }
        catch (IllegalArgumentException expected) { }
        try { PeopleSearchFilters.defaults().withLocation(1, "Россия", 2, ""); fail(); }
        catch (IllegalArgumentException expected) { }
    }

    private static void assertInvalid(int sex, String from, String to) {
        try {
            PeopleSearchFilters.validate(sex, from, to);
            fail("Expected invalid filters: " + sex + ", " + from + ", " + to);
        } catch (IllegalArgumentException expected) {
            // Invalid filters must not be sent to VK.
        }
    }
}
