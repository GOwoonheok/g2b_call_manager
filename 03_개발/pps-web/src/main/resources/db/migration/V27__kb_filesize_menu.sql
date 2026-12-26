insert into portal_menu(parent_id, title, href, descr, mark, sort_no, audience, status, show_home)
select id, '파일 크기 설정', '/kb/filesize', '바로 임베딩할 파일 크기 기준을 정합니다(로그인한 자료 담당).', null, 35, 'DOCS', 'READY', false
from portal_menu p where p.parent_id is null and p.href='/kb';
