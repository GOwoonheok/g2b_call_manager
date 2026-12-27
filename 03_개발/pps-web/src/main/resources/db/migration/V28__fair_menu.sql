-- 평가공정성 점검(별도 서비스)을 대메뉴로 추가한다. /fair 는 프록시가 그 서비스의 첫 화면으로 보낸다.
insert into portal_menu(title, href, descr, mark, sort_no, audience, status, show_home)
select '평가공정성 점검', '/fair', '평가위원회 녹취를 바탕으로 한 평가 공정성 점검(별도 로그인)', '공정', 55, 'ALL', 'READY', false
where not exists (select 1 from portal_menu where href = '/fair');
