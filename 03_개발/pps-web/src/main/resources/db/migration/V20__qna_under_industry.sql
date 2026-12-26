-- 민원 Q&A 는 업종 문의 기록이므로 업종DB관리 아래로 옮긴다. 민원상담은 기관 상담 질문으로 시작한다.
update portal_menu set parent_id = (select id from portal_menu where parent_id is null and title = '업종DB관리'), sort_no = 85
 where href = '/qna' and parent_id = (select id from portal_menu where parent_id is null and title = '민원상담');
update portal_menu set href = '/consult' where parent_id is null and title = '민원상담' and href = '/qna';
