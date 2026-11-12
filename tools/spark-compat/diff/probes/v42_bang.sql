# V3: "!" as a synonym of NOT in infix position.  3.5 accepts it; 4.2 rejects it with
# [SYNTAX_DISCONTINUED.BANG_EQUALS_NOT].  The prefix operator is unchanged on both.
# Expected values: handbook research/evidence-p1/expected.md "V3".
v42_bang_in ||| select 1 where 2 ! in (1)
v42_bang_between ||| select 1 where 2 ! between 3 and 4
v42_bang_like ||| select 1 where 'a' ! like 'b'
v42_bang_ilike ||| select 1 where 'a' ! ilike 'b'
v42_bang_rlike ||| select 1 where 'a' ! rlike 'b'
v42_bang_is_null ||| select 1 where 1 is ! null
v42_bang_is_true ||| select 1 where false is ! true
v42_bang_is_distinct ||| select 1 where 1 is ! distinct from 2
v42_bang_control_not_in ||| select 1 where 2 not in (1)
v42_bang_prefix ||| select !true, ! (1 = 2), !!true
