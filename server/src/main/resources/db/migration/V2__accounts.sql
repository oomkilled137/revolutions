-- Accounts (#22): users, the invite allowlist, and signed-in devices with their refresh tokens.

-- Emails are stored lower case; every lookup lower-cases first.
create table users (
    id          uuid primary key default gen_random_uuid(),
    email       text not null unique check (email = lower(email)),
    name        text not null default '',
    picture     text,
    role        text not null default 'user' check (role in ('admin', 'user')),
    created_at  timestamptz not null default now(),
    -- Set when an admin disables the account: its sessions stop working at once.
    disabled_at timestamptz
);

-- The allowlist: only these emails (and ADMIN_EMAIL) can sign in. Removing an invite signs the
-- user out everywhere and keeps them out.
create table invites (
    email      text primary key check (email = lower(email)),
    invited_by uuid references users (id) on delete set null,
    created_at timestamptz not null default now(),
    -- First sign-in with this invite.
    used_at    timestamptz
);

-- One row per signed-in device (an app install or a browser). Signing out revokes it.
create table sessions (
    id           uuid primary key default gen_random_uuid(),
    user_id      uuid not null references users (id) on delete cascade,
    device_type  text not null check (device_type in ('android', 'web')),
    device_name  text not null default '',
    -- Web only: "Keep me signed in" was ticked (a persistent cookie).
    persistent   boolean not null default true,
    created_at   timestamptz not null default now(),
    last_used_at timestamptz not null default now(),
    revoked_at   timestamptz
);
create index sessions_user on sessions (user_id);

-- Refresh tokens, only as SHA-256 hashes. Each refresh retires the token it used
-- (rotated_at) and issues a new one; presenting a retired token again revokes the session.
create table refresh_tokens (
    token_hash bytea primary key,
    session_id uuid not null references sessions (id) on delete cascade,
    created_at timestamptz not null default now(),
    expires_at timestamptz not null,
    rotated_at timestamptz
);
create index refresh_tokens_session on refresh_tokens (session_id);
