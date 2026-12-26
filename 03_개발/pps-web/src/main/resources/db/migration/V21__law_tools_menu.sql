-- 법령조회 아래에 법령 도구(MCP) 화면을 넣는다.
insert into portal_menu(parent_id, title, href, descr, mark, sort_no, audience, status, show_home)
select id, '법령 도구', '/laws/tools', '법령·행정규칙·판례·해석례·자치법규를 법령 MCP 서버로 찾습니다.', 'MCP', 15, 'ALL', 'READY', false
  from portal_menu where parent_id is null and title = '법령조회'
   and not exists (select 1 from portal_menu where href = '/laws/tools');
