use upg_n;
insert into t_dup values (5,'2024-02-15',7.00,'e');
refresh materialized view mvn1 with sync mode;
select 'after-write', k, sv, c from mvn1 order by k;
delete from t_dup where k = 5;
refresh materialized view mvn1 with sync mode;
