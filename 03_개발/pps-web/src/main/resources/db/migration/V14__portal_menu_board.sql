-- G2B 업무지원 플랫폼: 관리자가 고치는 메뉴(사이드바·메인 카드)와 게시판(공지·이슈).
create table portal_menu (
  id bigserial primary key,
  parent_id bigint references portal_menu(id),
  title varchar(40) not null,
  href varchar(300) not null,
  descr varchar(200),
  mark varchar(6),
  sort_no int not null default 100,
  audience varchar(10) not null default 'ALL' check (audience in ('ALL','LOGIN','STAFF','CONSULT','DOCS','AUDIT','ADMIN')),
  status varchar(6) not null default 'READY' check (status in ('READY','SOON')),
  show_home boolean not null default false,
  enabled boolean not null default true,
  updated_by varchar(60),
  updated_at timestamptz not null default now()
);
create index ix_portal_menu_parent on portal_menu(parent_id, sort_no);

insert into portal_menu(id, title, href, descr, mark, sort_no) values
 (1,'홈','/','플랫폼 전체 현황과 공지','홈',10),
 (2,'업종DB관리','/dashboard','법령 변화에 따른 업종 DB 변경 관리','업종',20),
 (3,'민원상담','/qna','민원 문의·응답과 상담 보조','민원',30),
 (4,'지식관리','/hub/docs','AI 상담이 쓰는 기관 자료 관리','지식',40),
 (5,'법령조회','/laws','법령과 법령 포함구조','법령',50),
 (6,'관리자','/admin/connections','연계 설정·메뉴·사용자 관리','관리',60);
select setval('portal_menu_id_seq', 6);
insert into portal_menu(parent_id, title, href, descr, mark, sort_no, audience, status, show_home) values
 (1,'대시보드','/','플랫폼 전체 현황',null,10,'ALL','READY',false),
 (1,'공지·게시판','/board','공지사항과 최신 이슈','공지',20,'ALL','READY',false),
 (2,'업종 대시보드','/dashboard','확인할 리포트와 처리할 대상',null,10,'ALL','READY',false),
 (2,'법령 업무함','/work','법제처 제·개정이 업종 DB에 주는 영향을 수집부터 승인·반영까지 처리합니다.','업무',20,'ALL','READY',true),
 (2,'변경 요청','/requests','업종 DB를 바꾸는 유일한 경로. 2인 승인 후 반영됩니다.','승인',30,'ALL','READY',true),
 (2,'AI 리포트','/report','날짜별 법령과 영향 업종 분석 결과, 처리 내역을 봅니다.','AI',40,'ALL','READY',true),
 (2,'업종 조회','/industries','업종 목록·근거 법령을 조회하고 엑셀로 내려받습니다.','DB',50,'ALL','READY',true),
 (2,'변경 이력','/history','업종별 변경 이력',null,60,'ALL','READY',false),
 (2,'제한·허용 관계','/relations','업종 사이의 포함(허용) 관계 목록',null,70,'ALL','READY',false),
 (2,'포함관계 그래프','/graph?view=industry','업종 포함(허용) 관계를 그림으로 봅니다.','그래프',80,'ALL','READY',false),
 (2,'데이터 품질','/quality','업종 DB 품질 점검',null,90,'STAFF','READY',false),
 (3,'민원 Q&A','/qna','민원 문의·응답을 쌓고, AI 답변 초안으로 빠르게 응답합니다.','Q&A',10,'ALL','READY',true),
 (3,'기관 상담 질문','/hub/consult','기관 자료에서 근거를 찾아 쪽 단위로 보여 주는 상담 보조.','상담',20,'ALL','SOON',true),
 (3,'매뉴얼 찾기','/hub/manual','등록된 매뉴얼을 찾아 바로 엽니다.',null,30,'ALL','SOON',false),
 (4,'문서 관리 · 자료 등록','/hub/docs','AI 상담이 쓰는 매뉴얼·업무 자료 등록과 처리 현황.','자료',10,'ALL','SOON',true),
 (4,'검색 시험 · 작업 이력','/hub/search','검색 시험과 처리 작업 이력',null,20,'ALL','SOON',false),
 (5,'법령','/laws','저장된 법령과 조문을 봅니다.',null,10,'ALL','READY',false),
 (5,'법령 포함구조','/graph?view=law','법률·시행령·시행규칙의 포함구조를 그림으로 봅니다.','구조',20,'ALL','READY',true),
 (6,'공용 연계 설정','/admin/connections',null,null,10,'ADMIN','READY',false),
 (6,'메뉴 관리','/admin/menu',null,null,20,'ADMIN','READY',false),
 (6,'법제처 연계 설정','/admin/law',null,null,30,'ADMIN','READY',false),
 (6,'LLM 연결 설정','/admin/llm',null,null,40,'ADMIN','READY',false),
 (6,'사용자 관리','/admin/users',null,null,50,'ADMIN','READY',false),
 (6,'탐지 키워드','/admin/keywords',null,null,60,'STAFF','READY',false),
 (6,'AI 지침','/admin/prompts',null,null,70,'STAFF','READY',false),
 (6,'AI 엔진 상태','/ai',null,null,80,'AUDIT','READY',false),
 (6,'감사 로그','/audit',null,null,90,'AUDIT','READY',false);

create table board_post (
  id bigserial primary key,
  kind varchar(10) not null check (kind in ('NOTICE','ISSUE','FREE')),
  title varchar(200) not null,
  body text not null,
  pinned boolean not null default false,
  deleted boolean not null default false,
  created_by varchar(60) not null,
  created_at timestamptz not null default now(),
  updated_by varchar(60),
  updated_at timestamptz
);
create index ix_board_post on board_post(deleted, kind, pinned desc, id desc);
insert into board_post(kind, title, body, pinned, created_by) values
 ('NOTICE','G2B 업무지원 플랫폼을 열었습니다','업종 DB 관리, 민원 상담, 법령 조회를 한 화면에서 쓸 수 있습니다.
조회는 로그인 없이 가능하고, 처리·등록·승인과 관리자 화면은 로그인이 필요합니다.
기관 상담 질문과 지식 자료 관리는 준비 중입니다.', true, 'system');
