-- 민원 Q&A: 문의처·업종·문의·응답·참고 법령을 쌓는 지식베이스. 응답 초안은 AI 가 쓸 수 있으나 사람이 확정한다.
create table qna (
  id bigserial primary key,
  org varchar(100) not null,
  industry_code4 char(4),
  industry_name varchar(300),
  question text not null,
  answer text,
  law_refs text,
  status varchar(10) not null default 'OPEN' check (status in ('OPEN','ANSWERED')),
  ai_draft text,
  ai_model varchar(100),
  ai_confidence varchar(10),
  ai_used boolean not null default false,
  version integer not null default 0,
  deleted boolean not null default false,
  created_by varchar(50) not null,
  created_at timestamptz not null default now(),
  updated_by varchar(50),
  updated_at timestamptz not null default now()
);
create index ix_qna_status on qna(status, deleted, updated_at desc);
create index ix_qna_industry on qna(industry_code4);
