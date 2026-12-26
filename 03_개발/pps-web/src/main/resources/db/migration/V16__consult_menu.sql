-- 3단계: 기관 상담 질문·매뉴얼 찾기를 실제 화면으로 연결.
update portal_menu set href='/consult', status='READY' where href='/hub/consult';
update portal_menu set href='/consult/manuals', status='READY', show_home=true, mark='자료',
       descr='등록된 매뉴얼·업무 자료를 찾아 바로 엽니다.' where href='/hub/manual';
