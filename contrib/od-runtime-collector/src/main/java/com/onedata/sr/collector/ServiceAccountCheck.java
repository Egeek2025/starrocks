// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import java.util.Set;

/**
 * D1213: before every OpenSession of a directory service account, the directory must still know it. The answer is the
 * three-state lookup of the EXECUTE AS EXTERNAL USER patches ({@code LDAPAuthProvider.lookupInDirectory}, FOUND /
 * ABSENT / UNAVAILABLE); FeInternals adapts it to {@link Outcome} so that this decision is tested without an FE.
 *
 * <ul>
 *   <li>FOUND with the exact spelling of the configured name (case-sensitive, as the patch's guard): accepted;</li>
 *   <li>FOUND with another spelling only, or ABSENT: refused, {@link Refused} (the entry answers PERMISSION_DENIED);</li>
 *   <li>UNAVAILABLE (or no answer): {@link Unavailable} (the entry answers UNAVAILABLE).</li>
 * </ul>
 * Nothing is remembered between calls: the identity is not cached outside the session. A native service account
 * (hpdev) is not looked up at all; this check is only for the directory branch of FeInternals.openAsServiceUser.
 */
public final class ServiceAccountCheck {

    private ServiceAccountCheck() {
    }

    /** What the directory said, independent of the FE classes. */
    public enum Status { FOUND, ABSENT, UNAVAILABLE }

    public static final class Outcome {
        final Status status;
        final Set<String> loginNames;
        final String failureType;

        public Outcome(Status status, Set<String> loginNames, String failureType) {
            this.status = status;
            this.loginNames = loginNames == null ? Set.of() : loginNames;
            this.failureType = failureType;
        }
    }

    /** The directory of one security integration. */
    public interface Directory {
        Outcome lookup(String user);
    }

    /** The service account is not (or no longer) in the directory: PERMISSION_DENIED. */
    public static final class Refused extends RuntimeException {
        Refused(String message) {
            super(message);
        }
    }

    /** The directory could not be asked: UNAVAILABLE, retry later. */
    public static final class Unavailable extends RuntimeException {
        Unavailable(String message) {
            super(message);
        }
    }

    /**
     * Asks {@code directory} once about {@code serviceUser}; returns normally only when it is found with that exact
     * spelling. {@code integration} names the security integration in the messages.
     */
    public static void require(String serviceUser, String integration, Directory directory) {
        Outcome o;
        try {
            o = directory.lookup(serviceUser);
        } catch (RuntimeException e) {
            throw new Unavailable(prefix(serviceUser, integration) + "the directory could not be asked ("
                    + e.getClass().getSimpleName() + "); retry later");     // the lookup should not throw: be safe
        }
        if (o == null || o.status == null || o.status == Status.UNAVAILABLE) {
            throw new Unavailable(prefix(serviceUser, integration) + "the directory could not be asked ("
                    + (o == null || o.failureType == null ? "no answer" : o.failureType) + "); retry later");
        }
        if (o.status == Status.FOUND) {
            if (o.loginNames.contains(serviceUser)) {
                return;
            }
            throw new Refused(prefix(serviceUser, integration) + "the name must match the login name in the "
                    + "directory exactly, including case");
        }
        throw new Refused(prefix(serviceUser, integration) + "it was not found in the directory");
    }

    private static String prefix(String serviceUser, String integration) {
        return "od service account " + serviceUser + ", security integration " + integration + " (D1213): ";
    }
}
