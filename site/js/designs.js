/* Ten Designs: a thumbnail swaps the big screenshot, the caption and the page colour (--mundo).
   It walks through them on its own while in view, until you pick one. No JS = the first screenshot and the list. */
(() => {
  const root = document.querySelector('[data-demo="designs"]');
  if (!root) return;
  const BASE = document.body.dataset.base || '';
  const SUF = document.body.dataset.suffix || '';
  const url = id => BASE + 'img/designs/' + id + SUF + '.webp?v=20270102';
  const still = matchMedia('(prefers-reduced-motion: reduce)');
  const screen = root.querySelector('.ld-designs-screen');
  const first = screen.querySelector('img');
  const second = first.cloneNode();
  second.removeAttribute('fetchpriority'); second.alt = ''; second.setAttribute('aria-hidden', 'true');
  first.classList.add('is-on'); screen.appendChild(second);
  const layers = [first, second];
  const name = root.querySelector('.ld-designs-name'), tag = root.querySelector('.ld-designs-tag');
  const items = [...root.querySelectorAll('.ld-designs-list button')];
  let cur = 0, token = 0, timer = 0, seen = false, mine = false;

  const colour = i => document.documentElement.style.setProperty('--mundo', items[i].dataset.c);
  const show = i => {
    cur = i;
    items.forEach((b, j) => b.setAttribute('aria-pressed', j === i));
    const b = items[i], on = layers.find(l => l.classList.contains('is-on')), off = layers.find(l => l !== on), t = ++token;
    name.textContent = b.dataset.name; tag.textContent = b.dataset.tag; colour(i);
    off.src = url(b.dataset.id);
    const swap = () => {
      if (t !== token) return;
      off.alt = b.dataset.alt; off.removeAttribute('aria-hidden'); off.classList.add('is-on');
      on.alt = ''; on.setAttribute('aria-hidden', 'true'); on.classList.remove('is-on');
    };
    (off.decode ? off.decode() : Promise.resolve()).then(swap, swap);
    new Image().src = url(items[(i + 1) % items.length].dataset.id);
  };
  const stop = () => { clearInterval(timer); timer = 0; };
  const play = () => { if (!timer && seen && !mine && !still.matches) timer = setInterval(() => show((cur + 1) % items.length), 3800); };

  items.forEach((b, i) => {
    b.addEventListener('click', () => { mine = true; stop(); show(i); });
    b.addEventListener('pointerenter', () => { new Image().src = url(b.dataset.id); });
  });
  root.addEventListener('pointerenter', stop);
  root.addEventListener('pointerleave', play);
  root.addEventListener('focusin', stop);
  root.addEventListener('focusout', play);
  // Short video of a Design being applied: it loads and plays only when it is on screen.
  const video = root.querySelector('.ld-apply-video');
  if (video) {
    if (still.matches || !('IntersectionObserver' in window)) { video.src = video.dataset.src; video.controls = true; }
    else new IntersectionObserver(([e]) => {
      if (e.isIntersecting) { if (!video.src) video.src = video.dataset.src; video.play().catch(() => { video.controls = true; }); }
      else video.pause();
    }, { threshold: 0.4 }).observe(video);
  }
  if ('IntersectionObserver' in window) {
    // The section owns the page colour while it is on screen; the hero demo takes it back above.
    new IntersectionObserver(([e]) => {
      seen = e.isIntersecting;
      if (seen) { colour(cur); play(); } else stop();
    }, { threshold: 0.35 }).observe(root);
  }
})();
