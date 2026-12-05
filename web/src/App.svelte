<script lang="ts">
  import { onMount } from 'svelte';
  import Icon, { type IconName } from './components/Icon.svelte';
  import OfflineBanner from './components/OfflineBanner.svelte';
  import Snackbar from './components/Snackbar.svelte';
  import YoyoIcon from './components/YoyoIcon.svelte';
  import { app } from './lib/app.svelte';
  import { media } from './lib/media.svelte';
  import { link, router } from './lib/router.svelte';
  import AddChannel from './screens/AddChannel.svelte';
  import Admin from './screens/Admin.svelte';
  import ChannelPage from './screens/ChannelPage.svelte';
  import Channels from './screens/Channels.svelte';
  import ElementPage from './screens/ElementPage.svelte';
  import Favorites from './screens/Favorites.svelte';
  import History from './screens/History.svelte';
  import Player from './screens/Player.svelte';
  import Settings from './screens/Settings.svelte';
  import SignIn from './screens/SignIn.svelte';
  import TrickPage from './screens/TrickPage.svelte';
  import Tricks from './screens/Tricks.svelte';

  onMount(() => {
    app.start().catch((e) => { console.error(e); app.status = 'signedOut'; });
    return () => app.stop();
  });

  // Theme: the user's setting, or the system's.
  $effect(() => {
    const t = app.theme;
    const dark = matchMedia('(prefers-color-scheme: dark)');
    const apply = () => { document.documentElement.dataset.theme = t === 'Dark' || (t === 'System' && dark.matches) ? 'dark' : 'light'; };
    apply();
    dark.addEventListener('change', apply);
    return () => dark.removeEventListener('change', apply);
  });

  interface Dest { href: string; label: string; icon: IconName; match: (p: string) => boolean }
  const dests = $derived<Dest[]>([
    { href: '/', label: 'Tricks', icon: 'school', match: (p) => p === '/' || p.startsWith('/trick') || p.startsWith('/element') },
    { href: '/channels', label: 'Channels', icon: 'subscriptions', match: (p) => p.startsWith('/channels') },
    { href: '/favorites', label: 'Favorites', icon: 'favorite', match: (p) => p.startsWith('/favorites') },
    { href: '/history', label: 'History', icon: 'history', match: (p) => p.startsWith('/history') },
    ...(media.compact ? [] : [
      { href: '/settings', label: 'Settings', icon: 'settings', match: (p: string) => p.startsWith('/settings') } as Dest,
      ...(app.user?.role === 'admin' ? [{ href: '/admin', label: 'Admin', icon: 'shield', match: (p: string) => p.startsWith('/admin') } as Dest] : []),
    ]),
  ]);

  const watching = $derived(router.path.startsWith('/watch/'));
  const parts = (prefix: string) => router.match(prefix) ?? [];
</script>

{#if app.status === 'loading'}
  <div class="loading"><div class="spinner"></div></div>
{:else if app.status === 'signedOut'}
  <SignIn />
{:else}
  <div class="shell" class:compact={media.compact} class:watching>
    {#if !media.compact && !watching}
      <nav class="rail" aria-label="Main">
        <div class="logo"><YoyoIcon size={40} /></div>
        {#each dests as d (d.href)}
          <a class="nav-item" href={d.href} onclick={link} aria-current={d.match(router.path) ? 'page' : undefined}>
            <span class="indicator"><Icon name={d.icon} /></span>
            <span class="label-medium">{d.label}</span>
          </a>
        {/each}
      </nav>
    {/if}
    <div class="main">
      {#if !watching}<OfflineBanner />{/if}
      {#if watching}
        {#key parts('/watch/')[0]}<Player videoId={parts('/watch/')[0]} />{/key}
      {:else if router.path === '/'}
        <Tricks />
      {:else if router.path.startsWith('/trick/')}
        <TrickPage key={parts('/trick/')[0]} />
      {:else if router.path.startsWith('/element/')}
        <ElementPage key={parts('/element/')[0]} />
      {:else if router.path === '/channels/add'}
        <AddChannel />
      {:else if router.path.startsWith('/channels/')}
        <ChannelPage id={parts('/channels/')[0]} />
      {:else if router.path === '/channels'}
        <Channels />
      {:else if router.path === '/favorites'}
        <Favorites />
      {:else if router.path === '/history'}
        <History />
      {:else if router.path === '/settings'}
        <Settings />
      {:else if router.path === '/admin' && app.user?.role === 'admin'}
        <Admin />
      {:else}
        <div class="empty"><p class="body-large">There's nothing here.</p><a class="btn" href="/" onclick={link}>Go to Tricks</a></div>
      {/if}
    </div>
    {#if media.compact && !watching}
      <nav class="bar" aria-label="Main">
        {#each dests as d (d.href)}
          <a class="nav-item" href={d.href} onclick={link} aria-current={d.match(router.path) ? 'page' : undefined}>
            <span class="indicator"><Icon name={d.icon} /></span>
            <span class="label-medium">{d.label}</span>
          </a>
        {/each}
      </nav>
    {/if}
  </div>
{/if}
<Snackbar />

<style>
  .loading { display: grid; place-items: center; height: 100vh; }
  .shell { display: flex; min-height: 100vh; }
  .shell.compact { flex-direction: column; padding-bottom: 80px; }
  .shell.watching { padding-bottom: 0; }
  .main { flex: 1; min-width: 0; }

  .rail {
    position: sticky; top: 0; height: 100vh; width: 80px; flex: none; display: flex; flex-direction: column; align-items: center; gap: 12px;
    padding: 12px 0; background: var(--surface); border-right: 1px solid var(--outline-variant);
  }
  .logo { color: var(--primary); margin-bottom: 16px; }
  .rail .nav-item { display: flex; flex-direction: column; align-items: center; gap: 4px; width: 80px; }

  .bar {
    position: fixed; left: 0; right: 0; bottom: 0; z-index: 10; height: 80px; display: flex;
    background: var(--surface-container); padding-bottom: env(safe-area-inset-bottom);
  }
  .bar .nav-item { flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 4px; }

  .nav-item { position: relative; color: var(--on-surface-variant); text-decoration: none; border-radius: var(--shape-l); }
  .nav-item::after { display: none; }
  .indicator { position: relative; display: grid; place-items: center; width: 56px; height: 32px; border-radius: var(--shape-l); overflow: hidden; }
  .indicator::after { content: ''; position: absolute; inset: 0; background: currentColor; opacity: 0; transition: opacity 0.15s; }
  .nav-item:hover .indicator::after { opacity: 0.08; }
  .nav-item[aria-current='page'] { color: var(--on-surface); }
  .nav-item[aria-current='page'] .indicator { background: var(--secondary-container); color: var(--on-secondary-container); }
</style>
