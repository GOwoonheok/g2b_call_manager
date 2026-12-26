insert into portal_menu(parent_id, title, href, sort_no, audience, status, show_home)
select id, v.title, v.href, v.sort_no, 'ADMIN', 'READY', false
from portal_menu p, (values ('자료 처리 설정','/admin/kb/settings',22), ('기관 설정','/admin/kb/orgs',24)) as v(title, href, sort_no)
where p.parent_id is null and p.href='/admin/connections';
