package com.vktea.search;

/** Values used only for users.search. Empty bounds mean no age restriction. */
final class PeopleSearchFilters {
    final int sex;
    final Integer ageFrom, ageTo;
    final long countryId, cityId;
    final String countryName, cityName;

    PeopleSearchFilters(int sex, Integer ageFrom, Integer ageTo) {
        this(sex, ageFrom, ageTo, 0, "", 0, "");
    }

    PeopleSearchFilters(int sex, Integer ageFrom, Integer ageTo, long countryId, String countryName,
                        long cityId, String cityName) {
        if (sex < 0 || sex > 2 || !validAge(ageFrom) || !validAge(ageTo)
                || ageFrom != null && ageTo != null && ageFrom > ageTo
                || countryId < 0 || countryId > Integer.MAX_VALUE || cityId < 0 || cityId > Integer.MAX_VALUE
                || cityId != 0 && countryId == 0
                || countryId != 0 && (countryName == null || countryName.trim().isEmpty())
                || cityId != 0 && (cityName == null || cityName.trim().isEmpty())) {
            throw new IllegalArgumentException("Invalid people filters");
        }
        this.sex = sex;
        this.ageFrom = ageFrom;
        this.ageTo = ageTo;
        this.countryId = countryId;
        this.cityId = cityId;
        this.countryName = countryId == 0 ? "" : countryName.trim();
        this.cityName = cityId == 0 ? "" : cityName.trim();
    }

    static PeopleSearchFilters defaults() { return new PeopleSearchFilters(0, null, null); }

    static PeopleSearchFilters validate(int sex, String from, String to) {
        try { return new PeopleSearchFilters(sex, parseAge(from), parseAge(to)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Invalid age"); }
    }

    PeopleSearchFilters withLocation(long countryId, String countryName, long cityId, String cityName) {
        return new PeopleSearchFilters(sex, ageFrom, ageTo, countryId, countryName, cityId, cityName);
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
                + (ageTo == null ? "" : "&age_to=" + ageTo)
                + (countryId == 0 ? "" : "&country=" + countryId)
                + (cityId == 0 ? "" : "&city=" + cityId);
    }
}
