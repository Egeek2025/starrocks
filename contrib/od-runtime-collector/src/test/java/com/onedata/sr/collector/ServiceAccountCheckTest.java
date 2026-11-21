// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * D1213: the directory check of a directory service account at every OpenSession, with the three states of the
 * patch's {@code lookupInDirectory} stubbed. Revert item K17 (an ABSENT account is accepted) turns
 * {@link #testAnAbsentAccountIsRefused} and {@link #testEveryOpenAsksTheDirectoryAgain} red.
 */
public class ServiceAccountCheckTest {

    private static final String SA = "onedata-sr";
    private static final String SI = "od_ipa_ldap";

    private static ServiceAccountCheck.Outcome found(String... names) {
        return new ServiceAccountCheck.Outcome(ServiceAccountCheck.Status.FOUND, Set.of(names), null);
    }

    private static ServiceAccountCheck.Outcome absent() {
        return new ServiceAccountCheck.Outcome(ServiceAccountCheck.Status.ABSENT, null, null);
    }

    private static ServiceAccountCheck.Outcome unavailable(String failureType) {
        return new ServiceAccountCheck.Outcome(ServiceAccountCheck.Status.UNAVAILABLE, null, failureType);
    }

    @Test
    public void testTheExactSpellingIsAccepted() {
        List<String> asked = new ArrayList<>();
        ServiceAccountCheck.require(SA, SI, u -> {
            asked.add(u);
            return found("onedata-sr");
        });
        Assertions.assertEquals(List.of(SA), asked, "the configured name is what the directory is asked about");
    }

    @Test
    public void testAnAbsentAccountIsRefused() {
        ServiceAccountCheck.Refused e = Assertions.assertThrows(ServiceAccountCheck.Refused.class,
                () -> ServiceAccountCheck.require(SA, SI, u -> absent()));
        Assertions.assertEquals("od service account onedata-sr, security integration od_ipa_ldap (D1213): "
                + "it was not found in the directory", e.getMessage());
    }

    @Test
    public void testAnotherSpellingIsRefused() {
        // the directory matches case-insensitively and reports its own spelling; the configured one must be it
        ServiceAccountCheck.Refused e = Assertions.assertThrows(ServiceAccountCheck.Refused.class,
                () -> ServiceAccountCheck.require(SA, SI, u -> found("OneData-SR")));
        Assertions.assertTrue(e.getMessage().endsWith("the name must match the login name in the directory "
                + "exactly, including case"), e.getMessage());
        Assertions.assertFalse(e.getMessage().contains("OneData-SR"), "the directory's spelling is not echoed");
    }

    @Test
    public void testAnUnavailableDirectoryIsUnavailable() {
        ServiceAccountCheck.Unavailable e = Assertions.assertThrows(ServiceAccountCheck.Unavailable.class,
                () -> ServiceAccountCheck.require(SA, SI, u -> unavailable("CommunicationException")));
        Assertions.assertEquals("od service account onedata-sr, security integration od_ipa_ldap (D1213): "
                + "the directory could not be asked (CommunicationException); retry later", e.getMessage());
    }

    @Test
    public void testNoAnswerOrAThrowingLookupIsUnavailable() {
        Assertions.assertThrows(ServiceAccountCheck.Unavailable.class,
                () -> ServiceAccountCheck.require(SA, SI, u -> null));
        ServiceAccountCheck.Unavailable e = Assertions.assertThrows(ServiceAccountCheck.Unavailable.class,
                () -> ServiceAccountCheck.require(SA, SI, u -> {
                    throw new IllegalStateException("boom");
                }));
        Assertions.assertTrue(e.getMessage().contains("(IllegalStateException)"), e.getMessage());
        Assertions.assertFalse(e.getMessage().contains("boom"), "the exception text is not passed on");
    }

    @Test
    public void testEveryOpenAsksTheDirectoryAgain() {
        // no identity is cached outside the session: removed from the directory = refused at the next open
        AtomicReference<ServiceAccountCheck.Outcome> directory = new AtomicReference<>(found(SA));
        int[] asked = {0};
        ServiceAccountCheck.Directory d = u -> {
            asked[0]++;
            return directory.get();
        };
        ServiceAccountCheck.require(SA, SI, d);
        ServiceAccountCheck.require(SA, SI, d);
        directory.set(absent());
        Assertions.assertThrows(ServiceAccountCheck.Refused.class, () -> ServiceAccountCheck.require(SA, SI, d));
        directory.set(found(SA));
        ServiceAccountCheck.require(SA, SI, d);
        Assertions.assertEquals(4, asked[0]);
    }
}
