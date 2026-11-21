// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import java.util.List;

/**
 * What the od execution entry needs from the FE, as an interface: {@link FeInternals#BACKEND} is the real FE (D1179,
 * the only class that touches FE internals), the unit tests drive {@link OdExecService} with a fake that replays the
 * packets captured in K0a/K0b. Nothing here is part of C1.
 */
interface FeBackend {

    /** One FE session (a ConnectContext logged in as the service account). */
    interface Session {
        long connectionId();

        /** D1213 directory lookup at open in ms; -1 for a native service account (no lookup). */
        double directoryLookupMs();

        /** Called when the FE closes the channel (KILL CONNECTION, wait_timeout). */
        void setOnChannelClose(Runnable r);
    }

    /**
     * A session of the service account. Throws {@link ServiceAccountCheck.Refused} when the directory no longer knows
     * the account (D1213), any other RuntimeException when the session cannot be opened (directory unavailable
     * included).
     */
    Session open(String serviceUser, String remoteHost);

    /** Runs one statement on the calling thread; the packets go to {@code sink} as the FE writes them. */
    FeInternals.StatementState run(Session session, String sql, String customQueryId, int queryTimeoutS,
                                   FeInternals.PacketSink sink) throws Exception;

    String currentQueryId(Session session);

    String authorizedUser(Session session);

    /** Cancels the running statement and keeps the session (kill(false)). */
    void cancel(Session session, String message);

    void close(Session session);

    /** The output column types of the running statement; empty when it is not an analyzed query (SHOW, DDL). */
    List<FeInternals.ColumnType> outputTypes(Session session);

    String feHost();

    String serverVersionText();
}
