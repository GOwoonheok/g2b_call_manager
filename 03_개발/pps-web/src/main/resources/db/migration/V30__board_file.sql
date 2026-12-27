-- 게시판 첨부 파일. 파일은 DB 에 넣어 둔다(따로 폴더를 두지 않아 백업·이관이 한 번에 된다).
create table board_file (
    id           bigserial primary key,
    post_id      bigint       not null references board_post on delete cascade,
    name         varchar(200) not null,
    size         bigint       not null,
    data         bytea        not null,
    created_by   varchar(60)  not null,
    created_at   timestamptz  not null default now()
);
create index ix_board_file_post on board_file(post_id);
