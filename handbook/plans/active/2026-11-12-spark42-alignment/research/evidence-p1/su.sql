select session_user from (select 'col' as session_user) t
select t.session_user, session_user from (select 'col' as session_user) t
select `session_user` from (select 'col' as session_user) t
select current_user from (select 'col' as current_user) t
