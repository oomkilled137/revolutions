<script lang="ts">
  import { api, type Schemas } from '../lib/api';
  import { app } from '../lib/app.svelte';
  import { count } from '../lib/format';

  /** A channel's import, polled until it's done; then the library syncs to bring its videos. */
  let { channelId }: { channelId: string } = $props();
  let job = $state<Schemas['Import'] | null>(null);

  $effect(() => {
    let stop = false;
    let timer: ReturnType<typeof setTimeout>;
    const poll = async () => {
      try {
        job = await api.get<Schemas['Import']>(`/channels/${encodeURIComponent(channelId)}/import`);
        if (job.status === 'done' || job.status === 'failed') {
          await app.sync?.fetchChannel(channelId).catch(() => {});
          await app.syncNow();
          return;
        }
      } catch { /* offline: try again later */ }
      if (!stop) timer = setTimeout(poll, 3000);
    };
    poll();
    return () => { stop = true; clearTimeout(timer); };
  });
</script>

{#if job && job.status !== 'done'}
  <div class="progress">
    <div class="linear-progress" class:indeterminate={!job.total}>
      <div style:width={job.total ? `${Math.min(100, (job.done / job.total) * 100)}%` : undefined}></div>
    </div>
    <div class="body-small variant">
      {#if job.status === 'failed'}Import failed{job.error ? `: ${job.error}` : ''}
      {:else if job.status === 'queued'}Waiting to import…
      {:else}Importing {count(job.done)}{job.total ? ` of ${count(job.total)}` : ''} videos…{/if}
    </div>
  </div>
{/if}

<style>
  .progress { display: flex; flex-direction: column; gap: 4px; padding-top: 4px; }
</style>
