package com.example.cil.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class IdentityMatcherTest {

    @Test
    void noCandidates() {
        assertThat(IdentityMatcher.match(List.of())).isInstanceOf(IdentityMatcher.None.class);
    }

    @Test
    void exactlyOneLinks() {
        assertThat(IdentityMatcher.match(List.of("101", "101"))).isEqualTo(new IdentityMatcher.One("101"));
    }

    @Test
    void moreThanOneIsAmbiguousNeverMerged() {
        assertThat(IdentityMatcher.match(List.of("202", "201")))
                .isEqualTo(new IdentityMatcher.Ambiguous(List.of("201", "202")));
    }
}
