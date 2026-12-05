<script lang="ts">
  /** The app's yoyo (ic_launcher_monochrome), for the Revolution button and the app icon. */
  let { size = 40 }: { size?: number } = $props();
</script>

<svg width={size} height={size} viewBox="0 0 108 108" fill="none" stroke="currentColor" aria-hidden="true">
  <path d="M54,24 L54,50" stroke-width="3" stroke-linecap="round" />
  <circle cx="54" cy="62" r="15" fill="currentColor" stroke="none" />
  <path d="M75.61,69.87 A23,23 0 0,1 33.69,72.80" stroke-width="3.5" stroke-linecap="round" />
  <path d="M30.61,65.52 L29.34,73.58 L37.13,70.43 Z" fill="currentColor" stroke="none" />
</svg>
