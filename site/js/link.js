// Connect section: the color dots repaint the car on the phone and on the screen (two captures per color).
(() => {
  const stage = document.querySelector('[data-demo="link"]');
  if (!stage) return;
  const base = document.body.dataset.base || '', suffix = document.body.dataset.suffix || '';
  const dots = stage.querySelectorAll('.ld-link-dots button');
  dots.forEach((dot) => dot.addEventListener('click', () => {
    dots.forEach((other) => other.setAttribute('aria-pressed', String(other === dot)));
    for (const part of ['phone', 'screen']) {
      stage.querySelector(`[data-part="${part}"]`).src = `${base}img/connect/${part}-${dot.dataset.color}${suffix}.webp`;
    }
  }));
})();
