package com.vktea.search;

/** Values used only for users.search. Empty bounds mean no age restriction. */
final class PeopleSearchFilters {
    final int sex;
    final Integer ageFrom, ageTo;

    PeopleSearchFilters(int sex, Integer ageFrom, Integer ageTo) {
        if (sex < 0 || sex > 2 || !validAge(ageFrom) || !validAge(ageTo)
                || ageFrom != null && ageTo != null && ageFrom > ageTo) {
            throw new IllegalArgumentException("Invalid people filters");
        }
        this.sex = sex;
        this.ageFrom = ageFrom;
        this.ageTo = ageTo;
    }

    static PeopleSearchFilters defaults() { return new PeopleSearchFilters(0, null, null); }

    static PeopleSearchFilters validate(int sex, String from, String to) {
        try { return new PeopleSearchFilters(sex, parseAge(from), parseAge(to)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Invalid age"); }
    }

    private static Integer parseAge(String value) {
        String s = value == null ? "" : value.trim();
        if (s.isEmpty()) return null;
        if (!s.matches("[0-9]{1,2}")) throw new NumberFormatException();
        return Integer.valueOf(s);
    }
    private static boolean validAge(Integer age) { return age == null || age >= 14 && age <= 80; }
    String appendTo(String params) {
        return params + (sex == 0 ? "" : "&sex=" + sex)
                + (ageFrom == null ? "" : "&age_from=" + ageFrom)
                + (ageTo == null ? "" : "&age_to=" + ageTo);
    }
}
