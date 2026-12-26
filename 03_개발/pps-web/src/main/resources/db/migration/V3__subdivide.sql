-- 업종 세분화 요청 유형 추가
alter table change_request drop constraint change_request_req_type_check;
alter table change_request add constraint change_request_req_type_check
  check (req_type in ('NEW','MODIFY','DELETE','RESTORE','REL_ADD','REL_DEL','SUBDIVIDE'));
