<script lang="ts">
  import Dialog from '../components/Dialog.svelte';
  import Icon from '../components/Icon.svelte';
  import Menu from '../components/Menu.svelte';
  import TopBar from '../components/TopBar.svelte';
  import { api, ApiError, type Schemas } from '../lib/api';
  import { app } from '../lib/app.svelte';
  import { ago, count, dateTime } from '../lib/format';

  type Tab = 'users' | 'imports' | 'quota';
  let tab = $state<Tab>('users');
  let users = $state<Schemas['AdminUser'][]>([]);
  let invites = $state<Schemas['Invite'][]>([]);
  let imports = $state<Schemas['AdminImport'][]>([]);
  let quota = $state<Schemas['Quota'] | null>(null);
  let catalog = $state<Schemas['CatalogHealth'] | null>(null);
  let email = $state('');
  let error = $state<string | null>(null);
  let removing = $state<Schemas['AdminUser'] | null>(null);

  const fail = (e: unknown) => { error = e instanceof ApiError ? e.message : "Can't reach the server."; };

  async function load() {
    error = null;
    try {
      [users, invites, imports, quota, catalog] = await Promise.all([
        api.get<Schemas['AdminUser'][]>('/admin/users'),
        api.get<Schemas['Invite'][]>('/admin/invites'),
        api.get<Schemas['AdminImport'][]>('/admin/imports'),
        api.get<Schemas['Quota']>('/admin/quota'),
        api.get<Schemas['CatalogHealth']>('/admin/catalog'),
      ]);
    } catch (e) { fail(e); }
  }
  $effect(() => { load(); });
  // Imports move: refresh while that tab is open.
  $effect(() => {
    if (tab !== 'imports') return;
    const i = setInterval(() => api.get<Schemas['AdminImport'][]>('/admin/imports').then((r) => (imports = r)).catch(() => {}), 5000);
    return () => clearInterval(i);
  });

  async function invite(e: SubmitEvent) {
    e.preventDefault();
    try {
      await api.post('/admin/invites', { email: email.trim() });
      email = '';
      await load();
    } catch (err) { fail(err); }
  }

  async function act(fn: () => Promise<unknown>) {
    try { await fn(); await load(); } catch (e) { fail(e); }
  }

  const oldDays = $derived(catalog?.oldestFetchedAt ? (Date.now() - Date.parse(catalog.oldestFetchedAt)) / 86_400_000 : 0);
</script>

<TopBar title="Admin" back fallback="/settings">
  {#snippet actions()}<button class="icon-btn" onclick={load} aria-label="Refresh"><Icon name="sync" /></button>{/snippet}
</TopBar>

<div class="tabs" role="tablist">
  {#each [['users', 'Users'], ['imports', 'Imports'], ['quota', 'Quota and catalog']] as [id, label] (id)}
    <button role="tab" class="tab" aria-selected={tab === id} onclick={() => (tab = id as Tab)}>{label}</button>
  {/each}
</div>
{#if error}<p class="error body-medium" role="alert">{error}</p>{/if}

{#if tab === 'users'}
  <form class="invite" onsubmit={invite}>
    <label class="field grow"><input type="email" bind:value={email} required /><span class="label">Invite an email</span></label>
    <button class="btn" disabled={!email.trim()}>Invite</button>
  </form>

  <div class="section-header">Users</div>
  {#each users as u (u.id)}
    <div class="list-item">
      <div class="text">
        <div class="body-large ellipsis">{u.name || u.email}{u.role === 'admin' ? ' · admin' : ''}{u.disabled ? ' · disabled' : ''}</div>
        <div class="body-medium variant ellipsis">{u.email} · {count(u.devices)} {u.devices === 1 ? "device" : "devices"}{u.lastSeenAt ? ` · seen ${ago(u.lastSeenAt)}` : ''}</div>
      </div>
      {#if u.id !== app.user?.id}
        <Menu>
          <button class="menu-item" onclick={() => act(() => api.patch(`/admin/users/${u.id}`, { disabled: !u.disabled }))}>{u.disabled ? 'Enable' : 'Disable (signs out everywhere)'}</button>
          <button class="menu-item" onclick={() => act(() => api.patch(`/admin/users/${u.id}`, { role: u.role === 'admin' ? 'user' : 'admin' }))}>{u.role === 'admin' ? 'Make a user' : 'Make an admin'}</button>
          <button class="menu-item danger" onclick={() => (removing = u)}>Remove user…</button>
        </Menu>
      {/if}
    </div>
  {/each}

  <div class="section-header">Invites</div>
  {#each invites as i (i.email)}
    <div class="list-item">
      <div class="text">
        <div class="body-large ellipsis">{i.email}</div>
        <div class="body-medium variant">{i.usedAt ? `Signed in ${ago(i.usedAt)}` : `Invited ${ago(i.createdAt)}, not used yet`}</div>
      </div>
      <button class="btn text danger" onclick={() => act(() => api.delete(`/admin/invites/${encodeURIComponent(i.email)}`))}>Remove</button>
    </div>
  {/each}
  {#if invites.length === 0}<p class="pad body-medium variant">No invites yet.</p>{/if}
{:else if tab === 'imports'}
  {#each imports as j (j.id)}
    <div class="list-item">
      <div class="text">
        <div class="body-large ellipsis">{j.channelTitle}</div>
        <div class="body-medium variant">
          {j.status} · {count(j.done)}{j.total ? ` of ${count(j.total)}` : ''} videos · {dateTime(j.createdAt)}{j.error ? ` · ${j.error}` : ''}
        </div>
        {#if j.status === 'running' || j.status === 'queued'}
          <div class="linear-progress" class:indeterminate={!j.total}><div style:width={j.total ? `${(j.done / j.total) * 100}%` : undefined}></div></div>
        {/if}
      </div>
    </div>
  {/each}
  {#if imports.length === 0}<p class="pad body-medium variant">No imports yet.</p>{/if}
{:else}
  {#if quota}
    <div class="section-header">YouTube quota today ({quota.day}, Pacific)</div>
    <div class="pad">
      <div class="body-large">{count(quota.used)} of {count(quota.limit)} units</div>
      <div class="linear-progress meter"><div style:width="{Math.min(100, (quota.used / quota.limit) * 100)}%"></div></div>
      <div class="body-small variant">{count(quota.refreshReserve)} kept for the 30-day refresh.</div>
    </div>
    {#each Object.entries(quota.byPurpose) as [purpose, units] (purpose)}
      <div class="list-item"><div class="text body-large">{purpose}</div><span class="body-large">{count(units)}</span></div>
    {/each}
    <div class="section-header">By user</div>
    {#each quota.byUser as u, i (i)}
      <div class="list-item"><div class="text"><div class="body-large ellipsis">{u.email ?? 'The server'}</div><div class="body-medium variant">{u.purpose}</div></div><span class="body-large">{count(u.units)}</span></div>
    {/each}
  {/if}
  {#if catalog}
    <div class="section-header">Catalog</div>
    <div class="list-item"><div class="text body-large">Channels</div><span class="body-large">{count(catalog.channels)}</span></div>
    <div class="list-item"><div class="text body-large">Videos</div><span class="body-large">{count(catalog.videos)}</span></div>
    <div class="list-item"><div class="text body-large">Imports in progress</div><span class="body-large">{count(catalog.activeImports)}</span></div>
    <div class="list-item">
      <div class="text"><div class="body-large">Oldest YouTube data</div><div class="body-medium variant">Must stay under 30 days (refreshed from 25).</div></div>
      <span class="body-large" class:error={oldDays >= 30}>{catalog.oldestFetchedAt ? `${oldDays.toFixed(1)} days` : '—'}</span>
    </div>
    {#if catalog.olderThanHardStop > 0}<p class="error pad">{count(catalog.olderThanHardStop)} videos are past 30 days. The hourly hard stop should delete them; check the server's logs.</p>{/if}
  {/if}
{/if}

<Dialog open={removing != null} onclose={() => (removing = null)} title="Remove {removing?.email}?">
  Their account, invite, loops, history and settings are deleted, and they're signed out everywhere.
  {#snippet actions()}
    <button class="btn text" onclick={() => (removing = null)}>Cancel</button>
    <button class="btn text danger" onclick={() => { const u = removing!; removing = null; act(() => api.delete(`/admin/users/${u.id}`)); }}>Remove</button>
  {/snippet}
</Dialog>

<style>
  .tabs { display: flex; border-bottom: 1px solid var(--outline-variant); overflow-x: auto; }
  .tab { position: relative; height: 48px; padding: 0 16px; border: none; background: transparent; cursor: pointer; color: var(--on-surface-variant); font: 500 14px/20px var(--font); white-space: nowrap; }
  .tab[aria-selected='true'] { color: var(--primary); }
  .tab[aria-selected='true']::after { content: ''; position: absolute; left: 16px; right: 16px; bottom: 0; height: 3px; border-radius: 3px 3px 0 0; background: var(--primary); }
  .invite { display: flex; gap: 12px; align-items: center; padding: 16px; max-width: 640px; }
  .grow { flex: 1; }
  .pad { padding: 0 16px 8px; }
  .error { color: var(--error); padding: 0 16px; }
  .meter { margin: 8px 0; }
  .list-item .linear-progress { margin-top: 6px; }
</style>
