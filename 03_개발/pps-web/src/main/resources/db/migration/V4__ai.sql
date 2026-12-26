-- AI 참고 의견(결정은 항상 사람). 설계서 11 §6.
create table ai_opinion (
  id bigserial primary key,
  change_request_id bigint not null references change_request(id),
  model varchar(100) not null,
  verdict varchar(20) not null check (verdict in ('OK','CHECK','UNVERIFIED')),
  reasons_json text,
  duplicate_of char(4),
  name_suggestion varchar(300),
  dropped integer not null default 0,
  note text,
  created_by varchar(50) not null,
  created_at timestamptz not null default now()
);
create index ix_ai_cr on ai_opinion(change_request_id);

-- 외부(LLM) 호출 기록: 본문은 저장하지 않고 크기·시간·결과만 남긴다(P8, NFR-S-09).
create table llm_call_log (
  id bigserial primary key,
  ts timestamptz not null default now(),
  actor varchar(50) not null,
  purpose varchar(40) not null,
  model varchar(100),
  base_host varchar(200),
  millis integer,
  status varchar(20) not null,
  prompt_chars integer,
  resp_chars integer,
  error varchar(300)
);
create index ix_llm_ts on llm_call_log(ts);
