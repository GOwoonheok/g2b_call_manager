-- LLM 연결 프로필(설계 04 §7.9, 05 AL-04). 활성은 하나만. 키는 암호화해 저장한다.
create table llm_profile (
  id bigserial primary key,
  name varchar(60) not null unique,
  kind varchar(10) not null check (kind in ('LOCAL','VLLM','GOV')),
  base_url varchar(300) not null,
  model varchar(100) not null,
  api_key_enc text,
  json_mode varchar(3) not null default 'on' check (json_mode in ('on','off')),
  extra_json text,
  timeout_sec integer not null default 120 check (timeout_sec between 5 and 600),
  max_tokens integer not null default 700 check (max_tokens between 100 and 8000),
  active boolean not null default false,
  approved boolean not null default false,
  approval_note varchar(300),
  updated_by varchar(50),
  updated_at timestamptz not null default now()
);
create unique index ux_llm_profile_active on llm_profile(active) where active;
