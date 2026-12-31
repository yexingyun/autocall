package com.autocall.app;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PhoneMatcher {
    static final String DEFAULT_KEYWORDS = "玉林 容县 南宁";
    private static final Pattern PHONE_PATTERN =
            Pattern.compile("(?<!\\d)(?:\\+?86[\\s-]*)?(1[3-9](?:[\\s-]*\\d){9})(?!\\d)");

    private PhoneMatcher() { }

    static String normalize(String text) {
        return text == null ? "" : Normalizer.normalize(text, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT);
    }

    static List<String> parseKeywords(String rawKeywords) {
        List<String> keywords = parseOptionalKeywords(rawKeywords);
        return keywords.isEmpty() ? parseOptionalKeywords(DEFAULT_KEYWORDS) : keywords;
    }

    static List<String> parseOptionalKeywords(String rawKeywords) {
        List<String> keywords = new ArrayList<>();
        for (String keyword : normalize(rawKeywords).split("[,;、\\s]+")) {
            if (!keyword.isEmpty()) keywords.add(keyword);
        }
        return keywords;
    }

    static final class Result {
        final String phone;
        final String keyword;
        final String exclusion;
        final boolean multiplePhones;
        Result(String phone, String keyword, String exclusion, boolean multiplePhones) {
            this.phone = phone;
            this.keyword = keyword;
            this.exclusion = exclusion;
            this.multiplePhones = multiplePhones;
        }
        boolean matches() { return phone != null && keyword != null && exclusion == null && !multiplePhones; }
    }

    static Result evaluate(String text, List<String> keywords, List<String> exclusions) {
        String normalized = normalize(text);
        String keyword = firstKeyword(normalized, keywords);
        String exclusion = firstKeyword(normalized, exclusions);
        Matcher matcher = PHONE_PATTERN.matcher(normalized);
        String phone = null;
        boolean multiple = false;
        while (matcher.find()) {
            String found = matcher.group(1).replaceAll("[\\s-]", "");
            if (phone == null) phone = found;
            else if (!phone.equals(found)) multiple = true;
        }
        return new Result(phone, keyword, exclusion, multiple);
    }

    private static String firstKeyword(String text, List<String> keywords) {
        for (String keyword : keywords) if (!keyword.isEmpty() && text.contains(keyword)) return keyword;
        return null;
    }

    static String findPhone(String text, List<String> keywords) {
        Result result = evaluate(text, keywords, new ArrayList<>());
        return result.matches() ? result.phone : null;
    }

    static String findPhoneInText(String text) {
        Matcher matcher = PHONE_PATTERN.matcher(normalize(text));
        return matcher.find() ? matcher.group(1).replaceAll("[\\s-]", "") : null;
    }

    static String findPhoneNearMarker(String text, String marker) {
        if (text == null || marker == null) return null;
        int markerIndex = text.indexOf(marker);
        if (markerIndex < 0) return null;
        return findPhoneInText(text.substring(Math.max(0, markerIndex - 32),
                Math.min(text.length(), markerIndex + marker.length() + 32)));
    }
}
