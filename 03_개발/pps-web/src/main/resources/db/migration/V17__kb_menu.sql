-- 지식관리 메뉴를 실제 화면으로 바꾼다.
delete from portal_menu where href in ('/hub/docs','/hub/search') and parent_id is not null;
update portal_menu set href='/kb' where parent_id is null and href='/hub/docs';
insert into portal_menu(parent_id, title, href, descr, mark, sort_no, audience, status, show_home)
select id, v.title, v.href, v.descr, v.mark, v.sort_no, v.audience, 'READY', v.show_home
from portal_menu p, (values
  ('자료 현황','/kb','등록된 자료와 처리 상태를 한눈에 봅니다.','지식',10,'ALL',true),
  ('문서 관리','/kb/docs','AI 상담이 쓰는 매뉴얼·업무 자료의 목록과 공개 구분.',null,20,'ALL',false),
  ('자료 등록','/kb/new','새 자료를 올립니다(로그인한 자료 담당).',null,30,'DOCS',false),
  ('작업 이력','/kb/jobs','자료 처리 작업의 단계와 결과.',null,40,'ALL',false),
  ('검색 시험','/kb/search-test','민원인에게 보이는 검색 결과를 확인합니다.',null,50,'ALL',false)
) as v(title, href, descr, mark, sort_no, audience, show_home)
where p.parent_id is null and p.href='/kb';
