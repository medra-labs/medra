// Shared-element transitions: elements that keep their identity travel to their new place instead of
// disappearing and appearing. It uses the browser's View Transitions, so it is off where they do not
// exist and for people who ask for less motion. Add ?novt to the address to turn it off.
export const vt =
  typeof document !== "undefined" &&
  "startViewTransition" in document &&
  !new URLSearchParams(location.search).has("novt") &&
  !matchMedia("(prefers-reduced-motion: reduce)").matches;

export function morph(change: () => Promise<void> | void): Promise<void> {
  if (!vt) {
    void change();
    return Promise.resolve();
  }
  const transition = (document as Document & { startViewTransition: (cb: () => Promise<void> | void) => { finished: Promise<void> } }).startViewTransition(change);
  return transition.finished.catch(() => {});
}

// Things grow into the page as they scroll into view, once. `v-reveal` takes an optional order, so cards in a row
// arrive one after another. Off for people who ask for less motion, and where IntersectionObserver is missing.
const calm = typeof matchMedia !== "undefined" && matchMedia("(prefers-reduced-motion: reduce)").matches;
let watcher: IntersectionObserver | undefined;
function revealWatcher(): IntersectionObserver | undefined {
  if (calm || typeof IntersectionObserver === "undefined") return undefined;
  watcher ??= new IntersectionObserver(
    (entries) => {
      for (const e of entries) {
        if (!e.isIntersecting) continue;
        e.target.classList.add("shown");
        watcher?.unobserve(e.target);
      }
    },
    { rootMargin: "0px 0px -12% 0px", threshold: 0.12 },
  );
  return watcher;
}
export const vReveal = {
  mounted(el: HTMLElement, binding: { value?: number }) {
    const w = revealWatcher();
    if (!w) return;
    el.classList.add("reveal");
    el.style.setProperty("--order", String(binding.value ?? 0));
    w.observe(el);
  },
  unmounted(el: HTMLElement) {
    watcher?.unobserve(el);
  },
};
