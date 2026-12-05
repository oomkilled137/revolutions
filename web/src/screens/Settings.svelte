<script lang="ts">
  import Dialog from '../components/Dialog.svelte';
  import Icon from '../components/Icon.svelte';
  import TopBar from '../components/TopBar.svelte';
  import { api, ApiError, type Schemas } from '../lib/api';
  import { app, type Theme } from '../lib/app.svelte';
  import { ago, dateTime } from '../lib/format';
  import { link } from '../lib/router.svelte';
  import { SOURCE_URL } from '../lib/source';
  import { SPEEDS } from '../lib/speed';

  const FRAME_STEPS = [1, 5, 10, 15, 30];
  let devices = $state<Schemas['Device'][] | null>(null);
  let confirmSignOut = $state(false);
  let confirmDelete = $state(false);
  let deleteEmail = $state('');
  let deleteError = $state<string | null>(null);

  $effect(() => { api.get<Schemas['Device'][]>('/me/devices').then((d) => (devices = d)).catch(() => {}); });

  async function signOutDevice(id: string) {
    await api.delete(`/me/devices/${id}`);
    devices = devices?.filter((d) => d.id !== id) ?? null;
  }

  function signOut() {
    if (app.pending > 0 && !confirmSignOut) { confirmSignOut = true; return; }
    confirmSignOut = false;
    app.signOut();
  }

  async function exportData() {
    const r = await fetch('/api/me/export', { headers: { Authorization: `Bearer ${api.accessToken}` } });
    if (!r.ok) return app.toast("Couldn't export. Try again when the server is reachable.");
    const url = URL.createObjectURL(await r.blob());
    const a = document.createElement('a');
    a.href = url;
    a.download = `revolutions-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
  }

  async function deleteAccount() {
    deleteError = null;
    try {
      await api.delete('/me', { email: deleteEmail });
      confirmDelete = false;
      await app.signOut();
    } catch (e) {
      deleteError = e instanceof ApiError ? e.message : "Can't reach the server.";
    }
  }
</script>

<TopBar title="Settings" back={false} />

<div class="settings">
  <div class="section-header">Appearance</div>
  <div class="list-item">
    <div class="text body-large">Theme</div>
    <div class="segmented" role="radiogroup" aria-label="Theme">
      {#each ['System', 'Light', 'Dark'] as t (t)}
        <button role="radio" aria-checked={app.theme === t} class:on={app.theme === t} onclick={() => app.setSetting('theme', t === 'System' ? null : t as Theme)}>
          {#if app.theme === t}<Icon name="check" size={18} />{/if}{t}
        </button>
      {/each}
    </div>
  </div>

  <div class="section-header">Revolution</div>
  <label class="list-item">
    <div class="text"><div class="body-large">Loop speed</div><div class="body-medium variant">The speed a new loop starts at once B is set.</div></div>
    <select class="select" value={app.defaultSpeed?.key ?? ''} onchange={(e) => app.setSetting('default_speed', e.currentTarget.value || null)}>
      <option value="">Ask each time</option>
      {#each SPEEDS as s (s.key)}<option value={s.key}>{s.label}</option>{/each}
    </select>
  </label>
  <label class="list-item">
    <div class="text"><div class="body-large">Frame buttons move</div><div class="body-medium variant">Beside play while paused, and the , and . keys.</div></div>
    <select class="select" value={String(app.frameStep)} onchange={(e) => app.setSetting('frame_step', e.currentTarget.value)}>
      {#each FRAME_STEPS as f (f)}<option value={String(f)}>{f === 1 ? '1 frame' : `${f} frames`}</option>{/each}
    </select>
  </label>
  <div class="list-item body-small variant keys">
    Keys: space play/pause · ← → 5 seconds · , . frames · R Revolution · A, B set A and B · F full screen · M mirror
  </div>

  <div class="section-header">History</div>
  <label class="list-item clickable">
    <div class="text"><div class="body-large">Keep history</div><div class="body-medium variant">Off clears it everywhere. Resume points stay.</div></div>
    <input type="checkbox" class="switch" checked={app.keepHistory} onchange={(e) => app.setSetting('keep_history', e.currentTarget.checked ? null : 'false')} />
  </label>

  <div class="section-header">Sync</div>
  <div class="list-item">
    <div class="text">
      <div class="body-large">{app.syncing ? 'Syncing…' : app.offline ? 'Offline' : 'Up to date'}</div>
      <div class="body-medium variant">
        {app.lastSyncAt ? `Last synced ${ago(app.lastSyncAt)}` : 'Not synced yet'}{app.pending ? ` · ${app.pending} waiting to sync` : ''}
      </div>
    </div>
    <button class="btn text" onclick={() => app.syncNow()} disabled={app.syncing}>Sync now</button>
  </div>
  {#if app.sync?.rejected.length}
    <div class="list-item body-small variant">{app.sync.rejected.length} change(s) were refused by the server and dropped.</div>
  {/if}

  <div class="section-header">Account</div>
  <div class="list-item">
    {#if app.user?.picture}<img class="avatar" src={app.user.picture} alt="" referrerpolicy="no-referrer" />{:else}<div class="avatar"><Icon name="person" /></div>{/if}
    <div class="text"><div class="body-large ellipsis">{app.user?.name || app.user?.email}</div><div class="body-medium variant ellipsis">{app.user?.email}</div></div>
    <button class="btn outlined icon-left" onclick={signOut}><Icon name="logout" size={18} /> Sign out</button>
  </div>
  {#if app.user?.role === 'admin'}
    <a class="list-item clickable" href="/admin" onclick={link}><Icon name="shield" /><div class="text body-large">Admin</div><Icon name="chevronRight" /></a>
  {/if}

  <div class="section-header">Signed-in devices</div>
  {#each devices ?? [] as d (d.id)}
    <div class="list-item">
      <div class="text">
        <div class="body-large">{d.name || d.type}{d.current ? ' (this browser)' : ''}</div>
        <div class="body-medium variant">Last used {dateTime(d.lastUsedAt)}</div>
      </div>
      {#if !d.current}<button class="btn text" onclick={() => signOutDevice(d.id)}>Sign out</button>{/if}
    </div>
  {/each}
  {#if devices == null}<div class="list-item body-medium variant">{app.offline ? 'Shown when the server is reachable.' : 'Loading…'}</div>{/if}

  <div class="section-header">Your data</div>
  <button class="list-item clickable" onclick={exportData} disabled={app.offline}>
    <Icon name="download" /><div class="text"><div class="body-large">Export my data</div><div class="body-medium variant">Loops, favorites, history and settings, as a JSON file.</div></div>
  </button>
  <button class="list-item clickable danger" onclick={() => { deleteEmail = ''; deleteError = null; confirmDelete = true; }} disabled={app.offline}>
    <Icon name="delete" /><div class="text"><div class="body-large">Delete my account</div><div class="body-medium variant">Everything of yours, on every device, at once.</div></div>
  </button>

  <div class="section-header">About</div>
  <a class="list-item clickable" href={SOURCE_URL} target="_blank" rel="noopener">
    <Icon name="code" />
    <div class="text"><div class="body-large">Source code</div><div class="body-medium variant">Free software under the GNU AGPL v3 or later · version {__APP_VERSION__}</div></div>
    <Icon name="openInNew" />
  </a>
</div>

<Dialog bind:open={confirmSignOut} title="Sign out with unsent changes?">
  {app.pending === 1 ? '1 change hasn’t' : `${app.pending} changes haven’t`} reached the server yet. Signing out deletes them from this browser.
  {#snippet actions()}
    <button class="btn text" onclick={() => (confirmSignOut = false)}>Cancel</button>
    <button class="btn text danger" onclick={signOut}>Sign out anyway</button>
  {/snippet}
</Dialog>

<Dialog bind:open={confirmDelete} title="Delete your account?">
  <p>Your loops, favorites, history, channels and settings are deleted from the server and every device. This can't be undone; to come back you'd need a new invite.</p>
  <label class="field" style="--field-bg: var(--surface-container-high)">
    <input bind:value={deleteEmail} type="email" autocomplete="off" placeholder={app.user?.email} />
    <span class="label">Type your email to confirm</span>
  </label>
  {#if deleteError}<p class="error">{deleteError}</p>{/if}
  {#snippet actions()}
    <button class="btn text" onclick={() => (confirmDelete = false)}>Cancel</button>
    <button class="btn text danger" disabled={deleteEmail.trim().toLowerCase() !== app.user?.email} onclick={deleteAccount}>Delete</button>
  {/snippet}
</Dialog>

<style>
  .settings { max-width: 760px; padding-bottom: 32px; }
  .segmented { display: flex; border: 1px solid var(--outline); border-radius: var(--shape-full); overflow: hidden; }
  .segmented button { display: flex; align-items: center; gap: 4px; height: 40px; padding: 0 16px; border: none; background: transparent; cursor: pointer; font: 500 14px/20px var(--font); }
  .segmented button + button { border-left: 1px solid var(--outline); }
  .segmented .on { background: var(--secondary-container); color: var(--on-secondary-container); }
  .select { height: 40px; padding: 0 12px; border: 1px solid var(--outline); border-radius: var(--shape-xs); background: var(--surface); }
  .switch { width: 44px; height: 24px; accent-color: var(--primary); }
  .avatar { width: 40px; height: 40px; border-radius: 50%; display: grid; place-items: center; background: var(--secondary-container); flex: none; }
  .danger { color: var(--error); }
  .danger .variant { color: var(--error); opacity: 0.8; }
  .keys { min-height: 0; }
  .error { color: var(--error); }
  button.list-item:disabled { opacity: 0.38; cursor: default; }
</style>
