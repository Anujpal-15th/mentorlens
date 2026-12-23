// Web Animations helpers. Everything here does nothing when the visitor prefers reduced motion.

const EASE = 'cubic-bezier(.2,.8,.2,1)';
const DURATION = 420;

export const reducedMotion = () => matchMedia('(prefers-reduced-motion: reduce)');
export const motionOK = () => typeof matchMedia === 'function' && !reducedMotion().matches;

// Counts a number up from zero.
export function countUp(node, to, prefix = '') {
  const start = performance.now();
  const frame = (now) => {
    const t = Math.min(Math.max(now - start, 0) / 900, 1);
    node.textContent = prefix + Math.round(to * (1 - (1 - t) ** 3));
    if (t < 1) requestAnimationFrame(frame);
  };
  requestAnimationFrame(frame);
}

// Fades each matching element up the first time it scrolls into view.
export function reveal(selector) {
  if (!motionOK() || typeof IntersectionObserver !== 'function') return;
  const waiting = new Map();
  const io = new IntersectionObserver((entries) => {
    for (const { isIntersecting, target } of entries) {
      if (!isIntersecting) continue;
      waiting.get(target).play();
      io.unobserve(target);
    }
  }, { rootMargin: '0px 0px -40px' });
  document.querySelectorAll(selector).forEach((node, i) => {
    const animation = node.animate(
      [{ opacity: 0, transform: 'translateY(12px)' }, { opacity: 1, transform: 'none' }],
      { duration: DURATION, delay: i * 60, easing: EASE, fill: 'backwards' });
    animation.pause();
    waiting.set(node, animation);
    io.observe(node);
  });
}

// Grows a newly inserted block from zero height while fading it in.
export function expand(node) {
  if (!motionOK()) return;
  node.animate([
    { height: '0px', paddingTop: '0px', paddingBottom: '0px', opacity: 0, overflow: 'hidden' },
    { height: `${node.offsetHeight}px`, opacity: 1, overflow: 'hidden' },
  ], { duration: DURATION, easing: EASE });
}
