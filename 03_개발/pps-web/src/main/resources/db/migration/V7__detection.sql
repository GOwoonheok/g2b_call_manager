-- 법령 → 업종 탐지 엔진(설계 11 §3·§6, §14). 키워드와 프롬프트는 화면에서 관리하고 모든 변경에 버전·작성자를 남긴다.
alter table law_version add column scanned_at timestamptz;

create table detect_keyword (
  id bigserial primary key,
  term varchar(60) not null unique,
  category varchar(20) not null check (category in ('기관유형','사업유형','행위','기타')),
  weight integer not null default 1 check (weight between 1 and 5),
  note varchar(200),
  active boolean not null default true,
  updated_by varchar(50),
  updated_at timestamptz not null default now()
);

create table prompt_template (
  id bigserial primary key,
  name varchar(40) not null,
  version integer not null,
  body text not null,
  note varchar(300),
  active boolean not null default false,
  created_by varchar(50) not null,
  created_at timestamptz not null default now(),
  unique (name, version)
);
create unique index ux_prompt_active on prompt_template(name) where active;

create table detect_candidate (
  id bigserial primary key,
  mst varchar(20) not null references law_version(mst) on delete cascade,
  unit_key varchar(60) not null,
  law_name varchar(300) not null,
  unit_label varchar(100),
  unit_title varchar(300),
  change_type varchar(10) not null default '제정' check (change_type in ('제정','신설','개정')),
  matched_json text not null,
  phrases_json text not null,
  score integer not null,
  ai_status varchar(10) not null default 'PENDING' check (ai_status in ('PENDING','RUNNING','DONE','FAILED','SKIPPED')),
  ai_json text,
  ai_note varchar(300),
  prompt_version integer,
  ai_model varchar(100),
  status varchar(12) not null default 'NEW' check (status in ('NEW','HOLD','REGISTERED','DISMISSED')),
  decided_by varchar(50),
  decision_note varchar(500),
  change_request_id bigint references change_request(id),
  created_at timestamptz not null default now(),
  decided_at timestamptz,
  unique (mst, unit_key)
);
create index ix_cand_status on detect_candidate(status, score desc);
