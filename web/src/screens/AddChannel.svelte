<script lang="ts">
  import Icon from '../components/Icon.svelte';
  import ImportProgress from '../components/ImportProgress.svelte';
  import Thumb from '../components/Thumb.svelte';
  import TopBar from '../components/TopBar.svelte';
  import { api, ApiError, OfflineError, type Schemas } from '../lib/api';
  import { app } from '../lib/app.svelte';
  import { count, date } from '../lib/format';
  import { channelUrl, link } from '../lib/router.svelte';

  type BuiltIn = Schemas['BuiltIn'];
  type Found = Schemas['FoundChannel'];
  type Upload = Schemas['Upload'];

  let builtIns = $state<BuiltIn[]>([]);
  let query = $state('');
  let found = $state<Found[] | null>(null);
  let searching = $state(false);
  let error = $state<string | null>(null);
  let adding = $state(new Set<string>());
  let previews = $state<Record<string, Upload[] | 'loading'>>({});
  /** Channels added here that are importing, to show their progress. */
  let importing = $state<string[]>([]);

  const followed = $derived(new Set(app.channels.map((c) => c.id)));
  const looksLikeLink = $derived(/^(@|UC[\w-]{22}$|https?:\/\/|(www\.|m\.)?youtube\.com)/i.test(query.trim()));

  $effect(() => {
    api.get<BuiltIn[]>('/channels/builtin').then((b) => (builtIns = b)).catch(() => {});
  });

  function explain(e: unknown) {
    if (e instanceof OfflineError) return "Can't reach the server. Adding channels needs it.";
    if (e instanceof ApiError) return e.message;
    return 'Something went wrong.';
  }

  async function add(ref: string, key = ref) {
    error = null;
    adding = new Set(adding).add(key);
    try {
      const r = await api.post<Schemas['AddChannelResponse']>('/channels', { channel: ref });
      if (r.import && r.import.status !== 'done') importing = [...importing, r.channel.id];
      await app.syncNow();
      await app.sync?.fetchChannel(r.channel.id).catch(() => {});
      app.toast(`Added ${r.channel.title}`);
      if (looksLikeLink) query = '';
    } catch (e) {
      error = explain(e);
    } finally {
      const next = new Set(adding);
      next.delete(key);
      adding = next;
    }
  }

  async function search() {
    const q = query.trim();
    if (!q) return;
    if (looksLikeLink) return add(q);
    searching = true;
    error = null;
    try {
      found = await api.get<Found[]>(`/channels/search?q=${encodeURIComponent(q)}`);
    } catch (e) {
      error = explain(e);
    } finally {
      searching = false;
    }
  }

  const uploadsOf = (id: string): Upload[] => (Array.isArray(previews[id]) ? (previews[id] as Upload[]) : []);

  async function preview(id: string) {
    if (previews[id]) { const { [id]: _, ...rest } = previews; previews = rest; return; }
    previews = { ...previews, [id]: 'loading' };
    try {
      previews = { ...previews, [id]: await api.get<Upload[]>(`/channels/${encodeURIComponent(id)}/preview`) };
    } catch (e) {
      error = explain(e);
      const { [id]: _, ...rest } = previews;
      previews = rest;
    }
  }
</script>

<TopBar title="Add channels" back fallback="/channels" />

{#if app.offline}
  <div class="list-item"><div class="text body-medium variant">Adding channels needs the server, which can't be reached right now.</div></div>
{/if}

<form class="pad" onsubmit={(e) => { e.preventDefault(); search(); }}>
  <label class="search">
    <Icon name="search" />
    <input type="search" bind:value={query} placeholder="Search YouTube, or paste a channel link or @handle" aria-label="Search channels" disabled={app.offline} />
    <button class="btn text" type="submit" disabled={!query.trim() || app.offline || searching}>{looksLikeLink ? 'Add' : 'Search'}</button>
  </label>
  <p class="body-small variant hint">A search uses some of the server's daily YouTube allowance; links and handles don't.</p>
</form>
{#if error}<p class="error body-medium pad" role="alert">{error}</p>{/if}

{#each importing as id (id)}
  <div class="pad"><a href={channelUrl(id)} onclick={link} class="title-small">{app.channels.find((c) => c.id === id)?.title ?? id}</a><ImportProgress channelId={id} /></div>
{/each}

{#if searching}<div class="pad"><div class="linear-progress indeterminate"><div></div></div></div>{/if}
{#if found}
  <div class="section-header">Results</div>
  {#each found as f (f.id)}
    <div class="list-item">
      {#if f.thumbnailUrl}<img class="avatar" src={f.thumbnailUrl} alt="" referrerpolicy="no-referrer" />{:else}<div class="avatar"></div>{/if}
      <div class="text">
        <div class="body-large ellipsis">{f.title}</div>
        <div class="body-medium variant ellipsis">{f.handle ?? ''}{f.videoCount != null ? ` · ${count(f.videoCount)} videos` : ''}{f.inCatalog ? ' · ready to add' : ''}</div>
      </div>
      <button class="btn text" onclick={() => preview(f.id)}>{previews[f.id] ? 'Hide' : 'Preview'}</button>
      {#if followed.has(f.id)}<span class="label-large variant added">Added</span>
      {:else}<button class="btn tonal" disabled={adding.has(f.id) || app.offline} onclick={() => add(f.id)}>Add</button>{/if}
    </div>
    {#if previews[f.id] === 'loading'}<div class="pad"><div class="linear-progress indeterminate"><div></div></div></div>
    {:else if previews[f.id]}
      <div class="uploads">
        {#each uploadsOf(f.id) as u (u.videoId)}
          <div class="upload"><Thumb url={u.thumbnailUrl} width={160} /><div class="body-small clamp2">{u.title}</div><div class="label-small variant">{date(u.publishedAt)}</div></div>
        {/each}
      </div>
    {/if}
  {/each}
  {#if found.length === 0}<p class="pad body-medium variant">No channels found.</p>{/if}
{/if}

<div class="section-header">Built-in channels</div>
{#each builtIns as b (b.handle)}
  <div class="list-item">
    {#if b.channel?.thumbnailUrl}<img class="avatar" src={b.channel.thumbnailUrl} alt="" referrerpolicy="no-referrer" />{:else}<div class="avatar"></div>{/if}
    <div class="text">
      <div class="body-large ellipsis">{b.name}</div>
      <div class="body-medium variant ellipsis">{b.handle}{b.channel ? ` · ${count(b.channel.videoCount)} videos` : ' · importing on the server'}</div>
    </div>
    {#if b.channel && followed.has(b.channel.id)}<span class="label-large variant added">Added</span>
    {:else}<button class="btn tonal" disabled={adding.has(b.handle) || app.offline} onclick={() => add(b.handle)}>Add</button>{/if}
  </div>
{/each}
{#if builtIns.length === 0 && !app.offline}<div class="pad"><div class="linear-progress indeterminate"><div></div></div></div>{/if}

<style>
  .pad { padding: 0 16px 8px; }
  .hint { margin: 4px 16px 0; }
  .error { color: var(--error); }
  .avatar { width: 40px; height: 40px; border-radius: 50%; flex: none; object-fit: cover; background: var(--secondary-container); }
  .added { padding: 0 12px; }
  .uploads { display: flex; gap: 12px; overflow-x: auto; padding: 0 16px 12px 72px; }
  .upload { width: 160px; flex: none; display: flex; flex-direction: column; gap: 4px; }
</style>
