-- 웹 서버와 작업(배치) 서버 분리
-- 관리 화면 · API의 잡 실행 요청: 웹 서버가 넣고, 작업 서버가 꺼내 실행한다
create table job_request (
    id                   bigserial primary key,
    job_name             varchar(100) not null,   -- 잡 이름 또는 'pipeline' (오늘 파이프라인 다시)
    max_items            bigint,                  -- 잡의 limit 파라미터
    restart_execution_id bigint,                  -- 있으면 그 실행을 이어서
    requested_at         timestamptz not null default now(),
    picked_at            timestamptz,
    finished_at          timestamptz,
    execution_id         bigint,
    status               varchar(20),
    error                text
);
create index job_request_pending on job_request (id) where picked_at is null;

-- 새벽 파이프라인 하루 한 번: 놓친 날은 따라잡고, 중간에 꺼졌으면 끝낸 잡은 건너뛰고 이어서
create table pipeline_run (
    day         date primary key,
    started_at  timestamptz not null default now(),
    finished_at timestamptz,
    done        text[] not null default '{}',
    failed      text[] not null default '{}'
);
