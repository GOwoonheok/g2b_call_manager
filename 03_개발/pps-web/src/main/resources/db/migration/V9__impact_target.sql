-- 관리 대상(영향 업종): 법령 개정·폐지로 기존 업종의 근거가 바뀐 경우. 신규 후보(detect_candidate)와 함께 AI 리포트의 '처리 대상'이 된다.
create table impact_target (
  id bigserial primary key,
  mst varchar(20) not null references law_version(mst) on delete cascade,
  code4 varchar(4) not null,
  industry_name varchar(300),
  law_name varchar(300) not null,
  kind varchar(12) not null check (kind in ('법령폐지','근거조문변경','법령개정')),
  cited varchar(300),
  hit_labels varchar(300),
  status varchar(12) not null default 'NEW' check (status in ('NEW','HOLD','REGISTERED','DISMISSED')),
  decided_by varchar(50),
  decision_note varchar(500),
  change_request_id bigint references change_request(id),
  created_at timestamptz not null default now(),
  decided_at timestamptz,
  unique (mst, code4)
);
create index ix_impact_status on impact_target(status, kind);

alter table impact_target add column ai_status varchar(10) not null default 'PENDING' check (ai_status in ('PENDING','RUNNING','DONE','FAILED','SKIPPED'));
alter table impact_target add column ai_json text;
alter table impact_target add column ai_note varchar(300);
alter table impact_target add column prompt_version integer;
alter table impact_target add column ai_model varchar(100);

-- 처리 방식과 항목별 선택을 남긴다(전체 수용·일부 수용·반려·보류·확인 완료).
alter table impact_target add column decision_kind varchar(12) check (decision_kind in ('전체수용','일부수용','반려','보류','확인완료'));
alter table impact_target add column choices_json text;
alter table detect_candidate add column decision_kind varchar(12) check (decision_kind in ('전체수용','일부수용','반려','보류','확인완료'));
alter table detect_candidate add column choices_json text;
