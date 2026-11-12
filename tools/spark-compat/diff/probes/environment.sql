# Environment-dependent functions. Values that differ by engine (the login
# identity, the catalog database name) are not value-compared; only the
# deterministic properties are: the identity functions resolve to a non-NULL
# value, the current date is the session timestamp's date, rand() is in [0,1),
# and the result types are Spark's.
env_user_not_null ||| SELECT user() IS NOT NULL a, current_user() IS NOT NULL b
# N-I2: the bare user name (the two engines run as different users, so only the form is compared)
env_user_bare ||| SELECT case when instr(user(), '@') = 0 then 'ok' else 'bad' end a, case when instr(current_user(), '@') = 0 then 'ok' else 'bad' end b, case when instr(current_user(), '''') = 0 then 'ok' else 'bad' end c, case when user() = current_user() then 'ok' else 'bad' end d
env_current_database ||| SELECT current_database() IS NOT NULL v
env_current_date ||| SELECT current_date() = cast(current_timestamp() as date) v
env_rand_range ||| SELECT rand() >= 0 AND rand() < 1 v
schema_rand ||| SELECT rand()*0 v FROM diff_t WHERE 1=0
