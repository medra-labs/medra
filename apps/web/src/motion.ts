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
