# Environment-dependent functions. Values that differ by engine (the login
# identity, the catalog database name) are not value-compared; only the
# deterministic properties are: the identity functions resolve to a non-NULL
# value, the current date is the session timestamp's date, rand() is in [0,1),
# and the result types are Spark's.
env_user_not_null ||| SELECT user() IS NOT NULL a, current_user() IS NOT NULL b
env_user_value ||| SELECT user() v, current_user() w
env_current_database ||| SELECT current_database() IS NOT NULL v
env_current_date ||| SELECT current_date() = cast(current_timestamp() as date) v
env_rand_range ||| SELECT rand() >= 0 AND rand() < 1 v
schema_rand ||| SELECT rand()*0 v FROM diff_t WHERE 1=0
