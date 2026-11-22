// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.EngineMetrics;
import com.onedata.runtime.v1.Progress;

import java.util.Objects;

/**
 * One sample of a running od statement (SR2, C1 Progress/EngineMetrics, C2 PROGRESS_SNAPSHOT): the operator counts of
 * its runtime profile and the statistics of QueryStatisticsInfo, read by {@link FeInternals#sample}. A value that the
 * FE did not give is null and is left out of the message (C1: optional fields; percent only with a profile).
 */
final class RuntimeSample {
    /** Finished operators / all operators x 100; null without a runtime profile (profile off, short circuit). */
    final Double percent;
    final long finishedOperators;
    final long totalOperators;
    final Long scanRows;
    final Long scanBytes;
    final Long cpuNanos;
    /** QueryPeakMemoryUsagePerNode of the runtime profile; null without a profile (C2 field sources). */
    final Long peakMemoryBytes;
    final Long spillBytes;

    RuntimeSample(Double percent, long finishedOperators, long totalOperators, Long scanRows, Long scanBytes,
                  Long cpuNanos, Long peakMemoryBytes, Long spillBytes) {
        this.percent = percent;
        this.finishedOperators = finishedOperators;
        this.totalOperators = totalOperators;
        this.scanRows = scanRows;
        this.scanBytes = scanBytes;
        this.cpuNanos = cpuNanos;
        this.peakMemoryBytes = peakMemoryBytes;
        this.spillBytes = spillBytes;
    }

    /** The operator counts of the analyzer: percent only when there are operators (C1: not filled otherwise). */
    static Double percentOf(long finished, long total) {
        return total <= 0 ? null : 100.0 * finished / total;
    }

    EngineMetrics metrics() {
        EngineMetrics.Builder m = EngineMetrics.newBuilder();
        if (scanRows != null) {
            m.setScanRows(scanRows);
        }
        if (scanBytes != null) {
            m.setScanBytes(scanBytes);
        }
        if (cpuNanos != null) {
            m.setCpuNanos(cpuNanos);
        }
        if (peakMemoryBytes != null) {
            m.setPeakMemoryBytes(peakMemoryBytes);
        }
        if (spillBytes != null) {
            m.setSpillBytes(spillBytes);
        }
        return m.build();
    }

    Progress progress(long elapsedMs) {
        Progress.Builder p = Progress.newBuilder().setFinishedOperators(finishedOperators)
                .setTotalOperators(totalOperators).setMetrics(metrics()).setElapsedMs(elapsedMs);
        if (percent != null) {
            p.setPercent(percent);
        }
        return p.build();
    }

    /** C1 "值有变化才发": the same values (elapsed time aside) are not sent again. */
    @Override
    public boolean equals(Object o) {
        if (!(o instanceof RuntimeSample)) {
            return false;
        }
        RuntimeSample s = (RuntimeSample) o;
        return finishedOperators == s.finishedOperators && totalOperators == s.totalOperators
                && Objects.equals(percent, s.percent) && Objects.equals(scanRows, s.scanRows)
                && Objects.equals(scanBytes, s.scanBytes) && Objects.equals(cpuNanos, s.cpuNanos)
                && Objects.equals(peakMemoryBytes, s.peakMemoryBytes) && Objects.equals(spillBytes, s.spillBytes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(percent, finishedOperators, totalOperators, scanRows, scanBytes, cpuNanos,
                peakMemoryBytes, spillBytes);
    }

    @Override
    public String toString() {
        return "RuntimeSample{percent=" + percent + ", operators=" + finishedOperators + "/" + totalOperators
                + ", scanRows=" + scanRows + ", scanBytes=" + scanBytes + ", cpuNanos=" + cpuNanos
                + ", peakMemoryBytes=" + peakMemoryBytes + ", spillBytes=" + spillBytes + "}";
    }
}
