<script lang="ts">
  import { ApiError, OfflineError } from '../lib/api';
  import { app } from '../lib/app.svelte';
  import YoyoIcon from '../components/YoyoIcon.svelte';
  import { SOURCE_URL } from '../lib/source';

  /** Google Identity Services, loaded only on this screen. */
  interface Gis {
    accounts: { id: {
      initialize(o: { client_id: string; callback: (r: { credential: string }) => void; auto_select?: boolean; ux_mode?: string }): void;
      renderButton(el: HTMLElement, o: Record<string, unknown>): void;
    } };
  }

  let keep = $state(true);
  let error = $state<string | null>(null);
  let busy = $state(false);
  let button: HTMLDivElement | undefined = $state();

  function loadGis(): Promise<Gis> {
    const w = window as unknown as { google?: Gis };
    if (w.google?.accounts) return Promise.resolve(w.google);
    return new Promise((resolve, reject) => {
      const s = document.createElement('script');
      s.src = 'https://accounts.google.com/gsi/client';
      s.async = true;
      s.onload = () => (w.google ? resolve(w.google) : reject(new Error('Google sign-in failed to load')));
      s.onerror = () => reject(new OfflineError("Couldn't load Sign in with Google."));
      document.head.appendChild(s);
    });
  }

  async function signIn(credential: string) {
    busy = true;
    error = null;
    try {
      await app.signIn(credential, keep);
    } catch (e) {
      if (e instanceof ApiError && e.code === 'not_invited') error = "This Google account isn't invited. Ask the admin for an invite.";
      else if (e instanceof ApiError && e.code === 'account_disabled') error = 'This account is disabled.';
      else if (e instanceof OfflineError) error = "Can't reach the server. Try again in a moment.";
      else error = e instanceof Error ? e.message : 'Sign-in failed.';
    } finally {
      busy = false;
    }
  }

  $effect(() => {
    const id = app.googleClientId;
    if (!id || !button) return;
    const el = button;
    loadGis().then((g) => {
      g.accounts.id.initialize({ client_id: id, callback: (r) => signIn(r.credential), ux_mode: 'popup' });
      g.accounts.id.renderButton(el, { theme: 'filled_blue', size: 'large', shape: 'pill', text: 'signin_with', width: 280 });
    }).catch((e) => { error = e.message; });
  });
</script>

<main class="sign-in">
  <div class="card filled panel">
    <div class="logo"><YoyoIcon size={72} /></div>
    <h1 class="headline-small">Revolutions</h1>
    <p class="body-medium variant">Yo-yo tutorials, looped and slowed down. Your loops and favorites follow you between the phone and the web.</p>

    {#if app.offline && !app.googleClientId}
      <p class="body-medium">Can't reach the server, so you can't sign in right now.</p>
      <button class="btn tonal" onclick={() => location.reload()}>Try again</button>
    {:else if !app.googleClientId}
      <p class="body-medium">Sign-in isn't set up on this server yet (GOOGLE_WEB_CLIENT_ID).</p>
    {:else}
      <div class="google" bind:this={button} aria-busy={busy}></div>
      <label class="keep body-medium">
        <input type="checkbox" bind:checked={keep} />
        Keep me signed in
      </label>
      <p class="body-small variant">
        {keep ? 'You stay signed in on this browser, and can open your saved copy offline.' : 'You’re signed out when the browser closes, and nothing is kept on this computer.'}
      </p>
    {/if}
    {#if error}<p class="error body-medium" role="alert">{error}</p>{/if}
  </div>
  <a class="source body-small" href={SOURCE_URL} target="_blank" rel="noopener">Source code · GNU AGPL v3</a>
</main>

<style>
  .source { margin-top: 16px; color: var(--on-surface-variant); }
  .sign-in { display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 100vh; padding: 24px; }
  .panel { width: min(400px, 100%); padding: 32px 24px; display: flex; flex-direction: column; align-items: center; gap: 12px; text-align: center; border-radius: var(--shape-xl); }
  .logo { color: var(--primary); }
  h1 { margin: 0; }
  p { margin: 0; }
  .google { min-height: 44px; margin-top: 12px; }
  .keep { display: flex; align-items: center; gap: 8px; cursor: pointer; }
  .keep input { width: 18px; height: 18px; accent-color: var(--primary); }
  .error { color: var(--error); }
</style>
