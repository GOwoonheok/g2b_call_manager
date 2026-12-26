-- 업종 상세 화면에 새로 생긴 항목(기준 사이트 2026-12 개편 반영).
-- 법령ID·조문번호·URL 은 근거법령에서 따라오는 값이라 저장하지 않고 화면에서 만든다.
alter table industry add column code11             varchar(11);
alter table industry add column previous_names     text;           -- 과거업종명(쉼표로 구분)
alter table industry add column category_types     varchar(200);   -- 구분: 등록·지정·신고·허가 … (쉼표로 구분)
alter table industry add column permit_documents   text;           -- 인허가서류(줄마다 한 건)
alter table industry add column authority          varchar(200);   -- 소관부처
alter table industry add column related_industries varchar(500);   -- 연관업종 코드(쉼표로 구분)
alter table industry add column notes              text;           -- 비고 기타메모
