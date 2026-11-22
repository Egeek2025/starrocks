Platform runtime event samples (SR2, C2 envelope). Copied unchanged from onedata-platform
platform-server/perf/src/test/resources/runtime-events/ at e7ddd37c (2026-11-22); the files are the etlmeta
contract samples perf reads, etlmeta-m3-samples.jsonl line 25 is the event a real collector wrote in the development
environment (onedata-platform commit 72830751 "Use a captured collector INSERT event"). RuntimeEventsTest checks
the sha256 below, so a changed copy is noticed.

etlmeta-m3-samples.jsonl     e8f89b61e66d4da66f1eb2e3220f3940c0cbc82db87d60bda4af044b1a449a0d
                             line 25 QUERY_TERMINAL lifecycle KYUUBI (captured), line 30 PROGRESS_SNAPSHOT progress
runtime-schema-samples.jsonl cf82a2cc3e1d58f90c8cc431a5ca818ea15dd4b5d91251883d1416acae7c772b
                             line 5 QUERY_TERMINAL lifecycle DIRECT_HIVE (queryId hive:<clusterId>:<id>)
contract-d108-samples.jsonl  8e0bdfa6a2079ae8464d4938a1467f9e97edb030425a465c2c14cdded28d41e7  (ec5609df)
                             line 5 PROGRESS_SNAPSHOT progress KYUUBI: its eventId comes out of RuntimeIds (K49)
eventId (D1216): etlmeta-m3-samples.jsonl line 18 and contract-d108-samples.jsonl line 5 reproduce with RuntimeIds;
etlmeta-m3 lines 24, 25 and 28-30 do not (cause unknown, with the platform; audit-b12 10.8).
