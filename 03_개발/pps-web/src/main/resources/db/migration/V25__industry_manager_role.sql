-- 업종DB 관리자(MANAGER) 역할: 업종 DB 를 바꾸는 일은 로그인한 MANAGER·ADMIN 만 한다. 조회는 누구나.
alter table app_user drop constraint if exists app_user_role_check;
alter table app_user add constraint app_user_role_check
  check (role in ('VIEWER','REVIEWER','APPROVER','ADMIN','AUDITOR','AGENT','AGENCY_ADMIN','MANAGER'));
