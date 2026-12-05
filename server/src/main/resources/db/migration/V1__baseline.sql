-- The first migration (#21). Later issues add their tables in V2, V3, and so on: sign-in (#22),
-- the catalog (#24) and the user database (#25). Never edit a migration that has been deployed;
-- add a new one.

-- When this database was created, and by which build: useful when restoring a backup.
create table server_info (
    id         int primary key default 1 check (id = 1),
    created_at timestamptz not null default now()
);
insert into server_info default values;
