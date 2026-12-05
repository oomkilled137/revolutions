-- The shared catalog (#24): channels and their videos, processed once with core for everyone,
-- plus import jobs and quota use. Rows holding YouTube API data carry fetched_at, and are
-- refreshed within 25 days or deleted by 30 (#45).
--
-- Every change a client should see takes a new number from catalog_seq (seq), and deletions
-- leave a row in catalog_deletions, so GET /library?since=<seq> returns exactly what changed.

create sequence catalog_seq;

create table channels (
    id                  text primary key,
    title               text not null,
    thumbnail_url       text,
    uploads_playlist_id text not null,
    handle              text,
    built_in            boolean not null default false,
    -- queued -> importing -> ready (or failed); a ready channel is kept fresh by the sync.
    import_status       text not null default 'queued' check (import_status in ('queued', 'importing', 'ready', 'failed')),
    -- Resume point of the first import (a playlistItems page token); null once done.
    backfill_token      text,
    backfill_done       boolean not null default false,
    video_count         int not null default 0,
    last_synced_at      timestamptz,
    content_hash        text not null default '',
    fetched_at          timestamptz not null,
    seq                 bigint not null default nextval('catalog_seq')
);
create index channels_seq on channels (seq);
create unique index channels_handle on channels (lower(handle)) where handle is not null;

create table videos (
    id                 text primary key,
    channel_id         text not null references channels (id) on delete cascade,
    title              text not null,
    -- Kept so core can run again without calling YouTube (#24); refreshed with the row (#45).
    description        text not null default '',
    published_at       timestamptz,
    thumbnail_url      text,
    duration_sec       int,
    aspect             real,
    was_live           boolean not null default false,
    -- From core: tutorial or other (Classifier), the trick (TrickNamer), and the rules' version.
    kind               text not null,
    trick_style        text,
    trick_name         text,
    trick_key          text,
    processing_version text not null,
    -- A hash of everything clients get, so a refresh that changes nothing doesn't bump seq.
    content_hash       text not null default '',
    fetched_at         timestamptz not null,
    seq                bigint not null default nextval('catalog_seq')
);
create index videos_channel on videos (channel_id, seq);
create index videos_seq on videos (seq);
create index videos_fetched on videos (fetched_at);
create index videos_processing on videos (processing_version);

-- Chapters and element mentions are derived from a video's description: rewritten with it.
create table chapters (
    video_id   text not null references videos (id) on delete cascade,
    position   int not null,
    label      text not null,
    start_sec  real not null,
    end_sec    real,
    fetched_at timestamptz not null,
    primary key (video_id, position)
);

create table video_elements (
    video_id   text not null references videos (id) on delete cascade,
    element    text not null,
    -- Set when the mention comes from a chapter.
    sec        real,
    fetched_at timestamptz not null
);
create index video_elements_video on video_elements (video_id);

-- What clients must delete from their caches.
create table catalog_deletions (
    seq        bigint primary key default nextval('catalog_seq'),
    kind       text not null check (kind in ('channel', 'video')),
    id         text not null,
    channel_id text not null,
    deleted_at timestamptz not null default now()
);
create index catalog_deletions_channel on catalog_deletions (channel_id, seq);

create table import_jobs (
    id           uuid primary key default gen_random_uuid(),
    channel_id   text not null references channels (id) on delete cascade,
    status       text not null default 'queued' check (status in ('queued', 'running', 'done', 'failed')),
    done         int not null default 0,
    -- The uploads playlist's size, once YouTube has said.
    total        int,
    error        text,
    requested_by uuid references users (id) on delete set null,
    created_at   timestamptz not null default now(),
    started_at   timestamptz,
    finished_at  timestamptz
);
create index import_jobs_status on import_jobs (status, created_at);
create unique index import_jobs_one_active on import_jobs (channel_id) where status in ('queued', 'running');

-- The channels each user follows. #25 adds sync fields; the catalog only needs to know which
-- channels to send a user and to keep fresh. No foreign key to channels: when a channel is
-- deleted from the catalog, its followers still need its tombstone.
create table user_channels (
    user_id    uuid not null references users (id) on delete cascade,
    channel_id text not null,
    added_at   timestamptz not null default now(),
    primary key (user_id, channel_id)
);
create index user_channels_channel on user_channels (channel_id);

-- YouTube Data API units spent, per Pacific day (when YouTube's quota resets), purpose and user.
create table quota_usage (
    day     date not null,
    purpose text not null,
    user_id uuid references users (id) on delete set null,
    units   int not null default 0
);
create unique index quota_usage_key on quota_usage (day, purpose, coalesce(user_id, '00000000-0000-0000-0000-000000000000'));
