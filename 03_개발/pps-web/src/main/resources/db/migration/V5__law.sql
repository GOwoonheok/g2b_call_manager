-- 법령 저장소(설계 04 §4, 11 §13). 식별자는 원본과 같다: law_id(법령ID) + mst(법령일련번호) + unit_key.
create table law_version (
  id bigserial primary key,
  law_id varchar(20) not null,
  mst varchar(20) not null unique,
  name varchar(300) not null,
  kind varchar(60),
  authority varchar(200),
  effective_date date,
  promulgation_date date,
  promulgation_no varchar(20),
  amendment_type varchar(40),
  source varchar(10) not null default 'law_api' check (source in ('law_api','local','import')),
  units_loaded boolean not null default false,
  fetched_at timestamptz not null default now()
);
create index ix_law_id on law_version(law_id);
create index ix_law_name on law_version(name);

create table law_unit (
  mst varchar(20) not null references law_version(mst) on delete cascade,
  unit_key varchar(60) not null,
  section varchar(10) not null default '본문',
  label varchar(100),
  title varchar(300),
  text text,
  text_hash char(64),
  primary key (mst, unit_key)
);

create table law_call_log (
  id bigserial primary key,
  ts timestamptz not null default now(),
  actor varchar(50) not null,
  purpose varchar(30) not null,
  status varchar(20) not null,
  millis integer,
  resp_bytes integer,
  error varchar(300)
);
create index ix_lawcall_ts on law_call_log(ts);
