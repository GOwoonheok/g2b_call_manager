-- 매일 자동 실행(수집·식별·AI 분석) 결과 기록. 홈의 '자동 실행 현황'에 보인다.
create table job_run (
  id bigserial primary key,
  job varchar(40) not null,
  started_at timestamptz not null default now(),
  finished_at timestamptz,
  status varchar(10) not null default 'RUNNING' check (status in ('RUNNING','OK','SKIPPED','FAILED')),
  result varchar(500)
);
create index ix_job_run_started on job_run(started_at desc);
