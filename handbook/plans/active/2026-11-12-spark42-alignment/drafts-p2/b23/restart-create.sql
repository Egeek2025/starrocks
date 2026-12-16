DROP VIEW IF EXISTS b23r_group;
DROP VIEW IF EXISTS b23r_typeof;
DROP VIEW IF EXISTS b23r_dist;
CREATE VIEW b23r_group AS SELECT c_double x, count(*) n FROM diff_edges WHERE id IN (1, 2, 3) GROUP BY c_double;
CREATE VIEW b23r_typeof AS SELECT typeof(nvl('a', 1)) t, shiftrightunsigned(-8L, 1) s;
CREATE VIEW b23r_dist AS SELECT count(DISTINCT x) c, sum(DISTINCT x) s FROM (SELECT 1 x UNION ALL SELECT 1 UNION ALL SELECT 2) t;
SELECT count(*) FROM b23r_group;
SELECT * FROM b23r_typeof;
SELECT * FROM b23r_dist;
