FE profile texts of the development environment (StarRocks 4.1.7 + patches, 2026-11-22), taken read-only by the
implementer (audit-b12 10.11) and copied unchanged from port41 handbook/.../drafts-p2/b12/profile-samples/.
ProfileDigestRealSamplesTest checks the sha256 below and parses the indented text into the Node tree of ProfileDigest.

01a201c2-74c3-7c00-bf91-7c5b7bd5e867-t0.txt  4baf39e82919005123143951650d10ea201e87f5238c9416a2905540248e34b3
    count(*), sum(generate_series % 7) over 2e9 rows, right after the end (t5 and t15 are byte-identical); 8 operator
    lines, 6 plan nodes
01a201aa-9686-74bd-a276-9b77df2c7966.txt     0c5cc23d6bfc0a878f2431bee808aa5fc5def34f6b97f579bc37aa1d7d2db346
    a V1 long query (count(*) over 2e9 rows); 7 operator lines, 5 plan nodes
01a201c3-1162-72d8-9dd0-db005c0146f9-short.txt  01ba4719c80b6fe911b091a7c05124b64eeece964e09c058ef8f9805daca546b
    select 1: the FE had no profile content (one newline)

Not a captured file, and not in this directory: the Running profile of the Q-V1-2 tests (audit-b12 10.11.7) is made
in the test from the captured t0 above by changing one field, line 8 "- Query State: Finished" to "Running";
everything else is as captured (ProfileDigestRealSamplesTest.running). No Running profile has been captured yet.
