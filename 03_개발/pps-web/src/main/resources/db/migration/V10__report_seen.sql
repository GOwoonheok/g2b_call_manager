-- 담당자별 '확인한 리포트 날짜'. 영향 업종 리스트·상세를 열어 본 날짜를 기록해 대시보드의 '확인하지 않은 리포트'를 정확히 보여 준다.
create table report_seen (
  username varchar(50) not null,
  rdate date not null,
  seen_at timestamptz not null default now(),
  primary key (username, rdate)
);
