-- 업종 DB 관리 스키마 (설계서 11 §5·§9). 원본 ID 는 legacy_* 열에 보존한다.
create table classification (
  code varchar(4) primary key,
  name varchar(100) not null
);

create table industry (
  id bigserial primary key,
  code4 char(4) not null unique,
  name varchar(300) not null,
  classification_code varchar(4) not null references classification(code),
  basis_law text,
  related_rule text,
  validity varchar(200),
  last_changed date,
  status varchar(10) not null default 'ACTIVE' check (status in ('ACTIVE','DELETED')),
  version integer not null default 0,
  legacy_no integer,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index ix_industry_class on industry(classification_code);
create index ix_industry_name on industry(name);

-- 변경 이력. 원본 히스토리 2,297건 + 이후 반영분.
create table industry_history (
  id bigserial primary key,
  legacy_no integer,
  code4 varchar(40),   -- 원문 보존(빈 값 22건, "3521, 1422" 같은 복수 코드 1건)
  industry_name varchar(300),
  classification_name varchar(100),
  change_date date,
  change_type varchar(50) not null,
  change_detail text,
  related_text text,
  change_request_id bigint,
  created_at timestamptz not null default now()
);
create index ix_hist_code on industry_history(code4);
create index ix_hist_date on industry_history(change_date);

-- 제한 → 허용 관계 이벤트 로그. 삭제는 행 삭제가 아니라 '삭제' 이벤트(원본 740행 = 추가 465 + 삭제 275).
create table relation_event (
  id bigserial primary key,
  legacy_no integer,
  restrict_code char(4) not null,
  restrict_name varchar(300),
  allow_code char(4) not null,
  allow_name varchar(300),
  reason text,
  event_type varchar(10) not null check (event_type in ('추가','삭제')),
  event_date date,
  change_request_id bigint,
  created_at timestamptz not null default now()
);
create index ix_rel_pair on relation_event(restrict_code, allow_code);

create table app_user (
  username varchar(50) primary key,
  display_name varchar(100) not null,
  password_hash varchar(100) not null,
  role varchar(20) not null check (role in ('VIEWER','REVIEWER','APPROVER','ADMIN','AUDITOR')),
  enabled boolean not null default true
);

-- 변경 요청서 (모든 변경의 단일 경로, 설계서 11 §5.2)
create table change_request (
  id bigserial primary key,
  source varchar(1) not null default 'M' check (source in ('R','D','M','B')),
  req_type varchar(20) not null check (req_type in ('NEW','MODIFY','DELETE','RESTORE','REL_ADD','REL_DEL')),
  status varchar(12) not null default 'DRAFT'
    check (status in ('DRAFT','SUBMITTED','REVIEWING','NEEDS_FIX','APPROVED','REJECTED','APPLIED','SCHEDULED')),
  target_code4 char(4),
  target_code4_b char(4),
  before_json text,
  after_json text,
  reason text not null,
  legal_basis text,
  effective_date date,
  created_by varchar(50) not null,
  reviewed_by varchar(50),
  decided_by varchar(50),
  decision_note text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  applied_at timestamptz
);
create index ix_cr_status on change_request(status);

create table audit_log (
  id bigserial primary key,
  ts timestamptz not null default now(),
  actor varchar(50) not null,
  action varchar(50) not null,
  target varchar(100),
  detail text
);
create index ix_audit_ts on audit_log(ts);
