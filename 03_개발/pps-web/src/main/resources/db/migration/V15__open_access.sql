-- 로그인 없이 쓰는 구조: 관리자 묶음의 탐지 키워드·AI 지침은 로그인한 사용자에게만 메뉴로 보인다.
update portal_menu set audience='LOGIN' where href in ('/admin/keywords','/admin/prompts');
update board_post set body = replace(body, '조회는 로그인 없이 가능하고, 처리·등록·승인과 관리자 화면은 로그인이 필요합니다.', '로그인 없이 쓸 수 있고, 관리자 화면만 로그인이 필요합니다. 처리·등록할 때는 기록을 위해 처리자 이름을 한 번 적습니다.') where created_by='system';
