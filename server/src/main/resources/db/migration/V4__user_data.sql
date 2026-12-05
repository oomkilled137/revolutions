-- Each user's own data (#25), synced across their devices: the channels they follow, their
-- state for each video, saved loops, play history, trick fixes, hidden elements and settings.
--
-- Sync: every row carries
--   updated_at  when the user made the change, as the device says (clamped to the server's
--               clock). On upload the newest updated_at wins.
--   seq         a number from user_seq, set by a trigger on every write. GET /me/sync?since=<seq>
--               returns the caller's rows with a larger one. Writes to one user's rows take that
--               user's advisory lock, so they commit in seq order and a cursor can't skip a row.
--   deleted     a soft delete, so other devices learn about it. Deleted loops and history entries
--               stay deleted: an older edit from an offline device can't bring them back.
--
-- No foreign keys to channels or videos: the catalog can delete those (#45) while the user's
-- loops and history stay, shown as "video unavailable".

create sequence user_seq;

create function set_user_seq() returns trigger language plpgsql as $$
begin
    new.seq := nextval('user_seq');
    return new;
end $$;

-- user_channels exists since V3; add the sync columns. Existing rows count as added when added.
alter table user_channels
    add column updated_at timestamptz,
    add column deleted    boolean not null default false,
    add column seq        bigint not null default nextval('user_seq');
update user_channels set updated_at = added_at;
alter table user_channels alter column updated_at set not null;
create index user_channels_seq on user_channels (user_id, seq);

create table user_video_state (
    user_id        uuid not null references users (id) on delete cascade,
    video_id       text not null,
    favorite       boolean not null default false,
    -- The user's override of the catalog's kind (tutorial or other); null follows the catalog.
    user_kind      text check (user_kind in ('tutorial', 'other')),
    -- The user's trick: null = from the title, '' = not one trick, else the trick's name.
    user_trick     text,
    -- Where to pick up next time; null starts from the beginning.
    resume_sec     real,
    -- In the history while set; clearing the history clears it and keeps resume_sec.
    last_played_at timestamptz,
    updated_at     timestamptz not null,
    seq            bigint not null,
    primary key (user_id, video_id)
);
create index user_video_state_seq on user_video_state (user_id, seq);

create table loops (
    -- Made by the client, so a loop saved offline keeps its id.
    id           uuid primary key,
    user_id      uuid not null references users (id) on delete cascade,
    video_id     text not null,
    label        text not null default '',
    start_sec    real not null,
    -- Null: until the end of the video.
    end_sec      real,
    -- The speed it last played at: a YouTube rate name, or FRAMES.
    last_rate    text,
    created_at   timestamptz not null,
    last_used_at timestamptz,
    updated_at   timestamptz not null,
    deleted      boolean not null default false,
    seq          bigint not null
);
create index loops_seq on loops (user_id, seq);
create index loops_video on loops (user_id, video_id);

-- One row per viewing (#19). Kept only while the user's keep_history setting isn't 'false'.
create table play_history (
    id              uuid primary key,
    user_id         uuid not null references users (id) on delete cascade,
    video_id        text not null,
    loop_id         uuid,
    started_at      timestamptz not null,
    seconds_watched real not null default 0,
    speed           text,
    updated_at      timestamptz not null,
    deleted         boolean not null default false,
    seq             bigint not null
);
create index play_history_seq on play_history (user_id, seq);
create index play_history_video on play_history (user_id, video_id);

-- A trick renamed or merged: videos whose trick key is `key` show under `name`.
create table user_trick_aliases (
    user_id    uuid not null references users (id) on delete cascade,
    key        text not null,
    name       text not null,
    updated_at timestamptz not null,
    deleted    boolean not null default false,
    seq        bigint not null,
    primary key (user_id, key)
);
create index user_trick_aliases_seq on user_trick_aliases (user_id, seq);

-- Elements (#13) the lists leave out. Unhiding sets deleted.
create table user_hidden_elements (
    user_id    uuid not null references users (id) on delete cascade,
    element    text not null,
    updated_at timestamptz not null,
    deleted    boolean not null default false,
    seq        bigint not null,
    primary key (user_id, element)
);
create index user_hidden_elements_seq on user_hidden_elements (user_id, seq);

-- One row per setting: theme, default_speed, frame_step, keep_history. Null value: the default.
create table user_settings (
    user_id    uuid not null references users (id) on delete cascade,
    key        text not null check (key in ('theme', 'default_speed', 'frame_step', 'keep_history')),
    value      text,
    updated_at timestamptz not null,
    seq        bigint not null,
    primary key (user_id, key)
);
create index user_settings_seq on user_settings (user_id, seq);

create trigger user_channels_seq before insert or update on user_channels for each row execute function set_user_seq();
create trigger user_video_state_seq before insert or update on user_video_state for each row execute function set_user_seq();
create trigger loops_seq before insert or update on loops for each row execute function set_user_seq();
create trigger play_history_seq before insert or update on play_history for each row execute function set_user_seq();
create trigger user_trick_aliases_seq before insert or update on user_trick_aliases for each row execute function set_user_seq();
create trigger user_hidden_elements_seq before insert or update on user_hidden_elements for each row execute function set_user_seq();
create trigger user_settings_seq before insert or update on user_settings for each row execute function set_user_seq();
