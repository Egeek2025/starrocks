select r'a''b''c' v, length(r'a''b''c') l
select 'a'r'b''c' v, length('a'r'b''c') l
select "a"r"b""c" v, length("a"r"b""c") l
select 'a''''b' v, length('a''''b') l
select 'a'/*x*/''/*y*/'b' v, length('a'/*x*/''/*y*/'b') l
select "a"'b'"c" v, length("a"'b'"c") l
select R'a''b' v
select 'a'R'b' v
select "a"R'b' v
select r'a' "b" v
