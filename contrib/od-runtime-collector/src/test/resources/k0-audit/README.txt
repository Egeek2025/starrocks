AFTER_QUERY audit captures of K0a (hpdev port41, 2026-11-21) and K0b (development FE 4.1.7, 2026-11-21), copied
unchanged from onedata-platform .scratch/engine-run-metrics/k0/samples-k0a/k0-samples/audit.jsonl and
samples-k0b/k0-samples/audit.jsonl. Fields captured: type, queryId, customQueryId, user, authorizedUser, state,
queryTime, profileAtAudit, stmtHead. The K0 drivers did not capture sessionId, errorCode, errorMessage or the
statistics; the tests that need them say where their values come from.

audit-k0a.jsonl  6183f9430da2d2102d1017339445f03b0c038884b338cc8cd46b678a19b7a30f  90 lines
audit-k0b.jsonl  a828f099070a83c77630dbf2c223c2746c887577a909b20f49687975a5379769  48 lines
