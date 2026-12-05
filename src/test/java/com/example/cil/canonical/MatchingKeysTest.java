package com.example.cil.canonical;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MatchingKeysTest {

    @Test
    void normalisesWebsiteToDomain() {
        assertThat(MatchingKeys.domain("https://WWW.Acme.com:443/about?x=1")).isEqualTo("acme.com");
        assertThat(MatchingKeys.domain("acme.com.")).isEqualTo("acme.com");
        assertThat(MatchingKeys.domain("sub.acme.co.uk/")).isEqualTo("sub.acme.co.uk");
    }

    @Test
    void freeMailAndBlankAreNotKeys() {
        assertThat(MatchingKeys.domain("gmail.com")).isNull();
        assertThat(MatchingKeys.domain("  ")).isNull();
        assertThat(MatchingKeys.domain(null)).isNull();
    }

    @Test
    void normalisesEmail() {
        assertThat(MatchingKeys.email("  Jane.Doe@Acme.COM ")).isEqualTo("jane.doe@acme.com");
    }
}
