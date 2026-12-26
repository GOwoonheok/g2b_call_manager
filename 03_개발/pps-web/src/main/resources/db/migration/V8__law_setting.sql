-- 법제처 연계 설정(관리자 화면). 행은 하나뿐이다. 인증값(OC)은 암호화해 저장하며 화면에 다시 나오지 않는다.
create table law_setting (
  id smallint primary key check (id = 1),
  enabled boolean not null default false,
  base_url varchar(300) not null,
  oc_enc text,
  daily_cap integer not null default 300 check (daily_cap between 1 and 5000),
  timeout_sec integer not null default 20 check (timeout_sec between 3 and 120),
  updated_by varchar(50),
  updated_at timestamptz not null default now()
);
