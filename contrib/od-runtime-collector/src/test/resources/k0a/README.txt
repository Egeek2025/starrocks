K0a samples (hpdev, port41 b493e1bce1a with the EXECUTE AS EXTERNAL USER patches 0001-0004, build p1fix, one FE,
2026-11-21). Copied unchanged from samples-20261121-221430.tgz (k0-samples/<od query id>.packets); one line per
logical packet: index, length, hex; "# packets n" at the end. The full set and the conclusions are in onedata-platform
.scratch/engine-run-metrics/k0/ (K0a.md, samples-k0a/).

select.packets               befae840-7314-42b8-8580-b7176d3aef45  select 1 as a, 'x' as b, 1.5 as c
null.packets                 0922faa0-e6cc-4040-b3c8-8c465c6fb353  select null as n, cast(null as int) as i, '' as e, cast(null as varchar) as s
types-table.packets          21b4e49d-deab-4730-be2a-bee9332ec35e  select * from k0db.k0_types order by id
types-cast.packets           1e7ae6fa-c01c-4b07-9796-88537663b105  select cast(1 as tinyint), ..., named_struct('a', 1, 'b', 'x')
error-unknown-table.packets  15bcd105-daa1-4085-b45b-1031fdb9f06c  select * from k0db.no_such_table
error-syntax.packets         b6a6367d-6c7e-41b2-9496-fdaaffc07579  selec 1
error-null-arith.packets     11105c5a-4e41-4f5f-ba70-6af9a8a1e630  select cast('abc' as int) + 1/0
dml-insert.packets           f6b1d970-efc2-4db9-b071-aa4679709d32  insert into k0db.k0_dml values (1), (2)
show-processlist.packets     4c138172-ca4c-41dd-b6d5-cafebaeec672  show processlist (SR1: type_name fallback, K0b F4)
show-running-queries.packets 50674538-90da-41f1-b4a8-0d56ef715462  show running queries (SR1: type_name fallback)
