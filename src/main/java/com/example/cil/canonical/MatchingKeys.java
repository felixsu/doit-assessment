package com.example.cil.canonical;

import java.util.Locale;
import java.util.Set;

/**
 * Normalisation of the matching keys (DESIGN.md section 6, identity matching). Adapters use
 * these so both vendors produce the same key for the same organization or person.
 */
public final class MatchingKeys {

    /** Shared mail providers never identify an organization. */
    private static final Set<String> FREE_MAIL_DOMAINS = Set.of(
            "gmail.com", "googlemail.com", "yahoo.com", "hotmail.com", "outlook.com",
            "live.com", "icloud.com", "aol.com", "proton.me", "protonmail.com");

    private MatchingKeys() {
    }

    /**
     * Normalises a website or domain to a bare lower-case host without {@code www.}, scheme,
     * port or path. Returns null for blank input or a free-mail domain.
     */
    public static String domain(String websiteOrDomain) {
        if (websiteOrDomain == null || websiteOrDomain.isBlank()) {
            return null;
        }
        String d = websiteOrDomain.trim().toLowerCase(Locale.ROOT);
        int scheme = d.indexOf("://");
        if (scheme >= 0) {
            d = d.substring(scheme + 3);
        }
        int cut = indexOfAny(d, '/', '?', '#', ':');
        if (cut >= 0) {
            d = d.substring(0, cut);
        }
        if (d.startsWith("www.")) {
            d = d.substring(4);
        }
        if (d.endsWith(".")) {
            d = d.substring(0, d.length() - 1);
        }
        if (d.isEmpty() || FREE_MAIL_DOMAINS.contains(d)) {
            return null;
        }
        return d;
    }

    /** Normalises an email address: trimmed and lower-cased. Returns null for blank input. */
    public static String email(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static int indexOfAny(String s, char... chars) {
        int best = -1;
        for (char c : chars) {
            int i = s.indexOf(c);
            if (i >= 0 && (best < 0 || i < best)) {
                best = i;
            }
        }
        return best;
    }
}
