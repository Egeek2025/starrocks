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

running/: the running progress and profile of audit-b12 10.12.2 (development FE, 2026-11-22 16:08 UTC), copied
unchanged from port41 handbook/.../drafts-p2/b12/profile-samples/running-20261123/ (see FINDINGS.md there). Query A
01a20404-02aa-7f12-9a5b-fa59b8eb3258: count(*) over generate_series(1, 1e10), 30 s; query B
01a20404-b7d3-7cf6-9960-df4627c954ef: count(*), sum(generate_series % 7) over 4e9 rows, 73 s. tNN: seconds after the
client started. *-progress.json: GET /api/query/progress (one line, no newline); *-profile.txt: /query_profile with
the <pre id='profile'> wrapper removed.
running/A-t20-progress.json      fe0115175f4c9b0a2cb92a620687f4ddb09eb998ce22ee44b42539c579589014
running/A-t23-progress.json      7140896459b05b6280a516d39590f6ab78faeacbd3817449a1f98cad24e0fed3
running/A-t27-progress.json      7140896459b05b6280a516d39590f6ab78faeacbd3817449a1f98cad24e0fed3
running/A-final-progress.json    043453600ac60cdf1cb5b13e9724281867edd8130869cef42d152b90d133f433
running/B-t20-progress.json      313389c5b47611d8ebc57a2353333c932af73d1409aee1e8b500786f984de9e5
running/B-t23-progress.json      202a83f7f21ed0aa29a04fa43bfa11e7aaa245edaa76f52e75b6e21843c48ae3
running/B-t69-progress.json      202a83f7f21ed0aa29a04fa43bfa11e7aaa245edaa76f52e75b6e21843c48ae3
running/B-final-progress.json    ee982688c32c7923bfbec87a104b638d7449a9eb071c28fbae10ba7d6325e83c
running/A-t20-profile.txt        7f9873a55fd03968cb24a3b9abffcdd4fd25aee50a4a425e12b83b3822c53626
