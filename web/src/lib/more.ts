/**
 * `use:more={load}`: calls load() when the element scrolls into view, for lists that render in
 * pages (a library can hold thousands of videos).
 */
export function more(node: HTMLElement, load: () => void) {
  let current = load;
  const io = new IntersectionObserver((entries) => { if (entries.some((e) => e.isIntersecting)) current(); }, { rootMargin: '800px' });
  io.observe(node);
  return {
    update(next: () => void) { current = next; },
    destroy() { io.disconnect(); },
  };
}

export const PAGE = 60;
