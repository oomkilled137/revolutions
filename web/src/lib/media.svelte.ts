/** Whether the window is narrow enough for the phone layout (bottom bar, pull-up sheet). */
class Media {
  compact = $state(false);
  constructor() {
    const q = matchMedia('(max-width: 699px)');
    this.compact = q.matches;
    q.addEventListener('change', (e) => { this.compact = e.matches; });
  }
}
export const media = new Media();
