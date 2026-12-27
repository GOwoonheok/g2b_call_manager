-- 지식그래프: 기관 자료(지식관리에 등록한 문서)의 문단에서 뽑은 대상(노드)과 관계.
-- 그래프 전용 DB 를 두지 않고 이 두 표로 관리한다. 모든 관계는 출처 문단과 원문 구절을 가진다.
create table kg_node (
    id         bigserial primary key,
    type       varchar(10)  not null,              -- 제도 | 조문 | 기준값 | 요건 | 절차 | 서류 | 기관
    name       varchar(200) not null,
    norm       varchar(200) not null,              -- 띄어쓰기·기호를 뺀 이름(같은 대상 합치기, 질문에서 찾기)
    created_at timestamptz  not null default now(),
    unique (type, norm)
);
create index kg_node_norm on kg_node (norm);

create table kg_edge (
    id          bigserial primary key,
    src         bigint      not null references kg_node on delete cascade,
    rel         varchar(10) not null,              -- 정의 | 근거 | 기준값 | 요건 | 예외 | 절차 | 서류 | 담당 | 언급(조문이 문단에 나옴)
    dst         bigint      references kg_node on delete cascade,
    doc_id      bigint      not null,
    version     int         not null,
    chunk_no    int         not null,
    page        int,
    quote       text        not null,              -- 문단에 실제로 있는 구절(대조용)
    origin      varchar(4)  not null,              -- RULE(조문 표기를 규칙으로 읽음) | AI
    status      varchar(10) not null,              -- APPROVED | PENDING | REJECTED
    reviewed_by varchar(100),
    reviewed_at timestamptz,
    created_at  timestamptz not null default now()
);
create unique index kg_edge_uq on kg_edge (src, rel, coalesce(dst, 0), doc_id, version, chunk_no);
create index kg_edge_src on kg_edge (src) where status = 'APPROVED';
create index kg_edge_dst on kg_edge (dst) where status = 'APPROVED';
create index kg_edge_doc on kg_edge (doc_id);
create index kg_edge_pending on kg_edge (id) where status = 'PENDING';

-- 문서별 그래프 만들기 상태. 검색 서비스의 문서 목록과 맞춰 둔다.
create table kg_doc (
    doc_id       bigint primary key,
    version      int          not null,
    title        varchar(300) not null,
    kind         varchar(4),
    internal     boolean      not null default true,
    active       boolean      not null default true,
    state        varchar(10)  not null,            -- QUEUED | RUNNING | DONE | FAILED | STOPPED
    chunks_total int          not null default 0,
    chunks_done  int          not null default 0,
    message      varchar(300),
    queued_at    timestamptz  not null default now(),
    started_at   timestamptz,
    finished_at  timestamptz
);

create table kg_setting (
    id         int primary key check (id = 1),
    auto       boolean not null default true,      -- 등록·교체된 자료를 자동으로 그래프로 만든다
    night_only boolean not null default false,     -- AI 추출을 밤(22~06시)에만 돌린다
    use_in_qa  boolean not null default true       -- 상담 답변의 근거로 쓴다
);
insert into kg_setting(id) values (1);

insert into portal_menu(parent_id, title, href, sort_no, audience, status, show_home)
select p.id, '지식그래프', '/kb/graph', 45, 'ALL', 'READY', false
from portal_menu p where p.parent_id is null and p.href = '/kb'
  and not exists (select 1 from portal_menu where href = '/kb/graph');
