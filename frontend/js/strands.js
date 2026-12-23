// The signature graphic: many fine lines in two bundles, the student's run and the correct one.
// They flow together and part when `split` is true. Drawn on a canvas; decorative, so aria-hidden.
import { reducedMotion } from './motion.js';

const LINES = 46;
const BUNDLES = [
  { from: [228, 85, 45], to: [250, 178, 70], side: -1 },
  { from: [14, 150, 128], to: [62, 120, 214], side: 1 },
];
const mix = (a, b, t) => a.map((v, i) => Math.round(v + (b[i] - v) * t));

export function strands(canvas, { at = 0.36, split = false } = {}) {
  const still = reducedMotion();
  const ctx = canvas.getContext('2d');
  let goal = split ? 1 : 0;
  let open = goal;
  let frame = 0;
  let visible = true;
  let paused = false;
  let clock = 0;
  let last = 0;
  let w = 0;
  let h = 0;

  function draw() {
    ctx.clearRect(0, 0, w, h);
    for (const { from, to, side } of BUNDLES) {
      for (let k = 0; k < LINES; k++) {
        const u = k / (LINES - 1);
        ctx.strokeStyle = `rgba(${mix(from, to, u)}, ${0.85 - 0.3 * u})`;
        ctx.lineWidth = 1.6;
        ctx.beginPath();
        for (let x = -20; x <= w + 20; x += 14) {
          const p = x / w;
          const parted = 1 / (1 + Math.exp(-(p - at) * 9));
          const y = h * 0.46 + (k - LINES / 2) * (h / 760) * (2 + 7 * Math.hypot(p - at, 0.06))
            + Math.sin(p * 5 + clock * 0.4 + u * 1.9 + side * 0.2) * h * 0.045
            + side * parted * open * (h * 0.33 + u * h * 0.04);
          if (x < 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
        }
        ctx.stroke();
      }
    }
  }
  function tick(now) {
    // 30 frames a second is enough for a slow drift and halves the work.
    if (now - last > 32) {
      clock += Math.min((now - last) / 1000, 0.1);
      last = now;
      open += (goal - open) * 0.07;
      draw();
    }
    frame = requestAnimationFrame(tick);
  }
  function sync() {
    cancelAnimationFrame(frame);
    if (still.matches) { open = goal; draw(); } else if (visible && !paused) frame = requestAnimationFrame(tick);
  }
  new ResizeObserver(() => {
    const ratio = Math.min(devicePixelRatio || 1, 2);
    w = canvas.clientWidth;
    h = canvas.clientHeight;
    canvas.width = w * ratio;
    canvas.height = h * ratio;
    ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
    draw();
  }).observe(canvas);
  new IntersectionObserver(([entry]) => { visible = entry.isIntersecting; sync(); }).observe(canvas);
  still.addEventListener('change', sync);
  return {
    split(on) { goal = on ? 1 : 0; if (still.matches) sync(); },
    pause(on) { paused = on; sync(); },
  };
}
