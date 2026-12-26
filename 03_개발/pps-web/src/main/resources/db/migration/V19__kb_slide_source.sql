-- 발표 자료(ppt·pptx) 원본. 검색 서비스에는 글만 뽑은 .md 가 올라가므로, 슬라이드를 그림으로 보여 주려고 플랫폼이 원본을 보관한다.
create table kb_slide_source (
  doc_id      bigint      not null,
  version     int         not null,
  file_name   text        not null,
  slides      int         not null,
  size_bytes  bigint      not null,
  content     bytea       not null,
  created_by  text        not null,
  created_at  timestamptz not null default now(),
  primary key (doc_id, version)
);
