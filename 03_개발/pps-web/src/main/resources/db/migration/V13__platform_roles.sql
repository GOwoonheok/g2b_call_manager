-- G2B 업무지원 플랫폼 2단계: 상담사(AGENT)·자료 담당(AGENCY_ADMIN) 역할 추가.
alter table app_user drop constraint if exists app_user_role_check;
alter table app_user add constraint app_user_role_check
  check (role in ('VIEWER','REVIEWER','APPROVER','ADMIN','AUDITOR','AGENT','AGENCY_ADMIN'));
