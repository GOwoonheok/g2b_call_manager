-- 현재 유효한 제한→허용 관계: 쌍마다 마지막 이벤트가 '추가' 인 것
create view v_relation_current as
select r.*
from (
  select distinct on (restrict_code, allow_code) *
  from relation_event
  order by restrict_code, allow_code, id desc
) r
where r.event_type = '추가';
