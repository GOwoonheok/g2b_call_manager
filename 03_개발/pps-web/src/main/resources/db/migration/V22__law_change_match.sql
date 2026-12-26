-- 법령 업무함 개선: ① 업종이 적어 둔 법령·조문 색인 ② 바뀐 조문(묶음) ③ 업종 연결 근거(정확·관련규정·유사)

-- 업종의 근거법령·관련규정 칸을 (법령, 조문) 단위로 풀어 둔 색인. 업종이 바뀌면 다시 만든다.
create table industry_law_ref (
  id bigserial primary key,
  code4 varchar(4) not null,
  field varchar(8) not null check (field in ('basis','related')),
  law_key varchar(300) not null,
  law_name varchar(300) not null,
  label varchar(20)
);
create index ix_ilr_law on industry_law_ref(law_key, label);
create index ix_ilr_code on industry_law_ref(code4);

-- 조문이 일부만 저장된 판(개발용 중계로 인용 조문만 받은 것)은 신설·삭제 판정에 쓰지 않는다.
alter table law_version add column units_full boolean not null default true;
update law_version v set units_full = false
 where v.source = 'law_api' and v.units_loaded and (select count(*) from law_unit u where u.mst = v.mst) <= 4;

-- 바뀐 조문 한 개 = 업무 한 묶음. 관련 업종은 impact_target.change_id 로 달린다.
create table law_change (
  id bigserial primary key,
  mst varchar(20) not null references law_version(mst) on delete cascade,
  label varchar(60) not null,
  title varchar(300),
  change_type varchar(10) not null check (change_type in ('신설','개정','삭제','폐지','전체','미확인')),
  old_text text,
  new_text text,
  basis varchar(10) not null default 'compare' check (basis in ('compare','oldnew','none')),
  ai_status varchar(10) not null default 'PENDING' check (ai_status in ('PENDING','RUNNING','DONE','FAILED','SKIPPED')),
  ai_json text,
  ai_note varchar(300),
  ai_model varchar(100),
  created_at timestamptz not null default now(),
  unique (mst, label)
);

alter table impact_target add column change_id bigint references law_change(id) on delete cascade;
alter table impact_target add column link varchar(8) not null default 'EXACT' check (link in ('EXACT','LAW','RULE','SIMILAR'));
alter table impact_target add column score numeric(4,2);
alter table impact_target add column link_note varchar(300);
alter table impact_target drop constraint impact_target_kind_check;
alter table impact_target add constraint impact_target_kind_check
  check (kind in ('법령폐지','근거조문변경','법령개정','관련규정변경','유사검토','개정확인'));
alter table impact_target drop constraint impact_target_mst_code4_key;
create index ix_impact_change on impact_target(change_id);

-- 이미 있던 대상은 첫 번째 바뀐 조문으로 묶는다(본문은 화면에서 열 때 채운다).
insert into law_change(mst, label, change_type)
select distinct mst, case when kind = '법령폐지' then '(법령 폐지)' when coalesce(hit_labels,'') = '' then '(법령 전체)' else split_part(hit_labels, ',', 1) end,
       case when kind = '법령폐지' then '폐지' when coalesce(hit_labels,'') = '' then '전체' else '개정' end
  from impact_target on conflict do nothing;
update impact_target t set change_id = c.id, link = case when t.kind = '법령개정' then 'LAW' else 'EXACT' end
  from law_change c
 where c.mst = t.mst and c.label = case when t.kind = '법령폐지' then '(법령 폐지)' when coalesce(t.hit_labels,'') = '' then '(법령 전체)' else split_part(t.hit_labels, ',', 1) end;
create unique index ux_impact_change_code on impact_target(change_id, code4);
