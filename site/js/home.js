/* Hero "Try it here": the LiteDash home screen, live in the browser.
   Mount: <div data-demo="home"> with a fallback screenshot inside .ld-home-screen. */
(() => {
  const root = document.querySelector('[data-demo="home"]');
  if (!root || !(window.CSS && CSS.supports('width', '1cqw'))) return; // old browsers keep the screenshot
  const screen = root.querySelector('.ld-home-screen');
  const BASE = document.body.dataset.base || '';
  const EN = document.documentElement.lang === 'en';
  const LANG = EN ? 'en-US' : 'es-MX';
  const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;

  const T = {
    es: {
      demo: 'Demo del inicio de LiteDash', design: 'Diseño', car: 'Tu auto', models: '29 modelos en la app',
      hint: 'Arrástralo para girarlo', src: 'ARCHIVOS', play: 'Reproducir', pause: 'Pausar', next: 'Siguiente canción', prev: 'Canción anterior',
      unit: 'km/h', street: 'Calle Amberes', spin: 'en 3D: arrástralo o usa las flechas para girarlo',
      designs: { malecon: 'Malecón', grafito: 'Grafito', nube: 'Nube', pista: 'Pista', neon: 'Neón', esmeralda: 'Esmeralda' },
      tracks: ['Midnight Drive', 'Luces de la ciudad', 'Carretera 15']
    },
    en: {
      demo: 'LiteDash home screen demo', design: 'Design', car: 'Your car', models: '29 models in the app',
      hint: 'Drag to spin it', src: 'FILES', play: 'Play', pause: 'Pause', next: 'Next song', prev: 'Previous song',
      unit: 'mph', street: 'Amberes St', spin: 'in 3D: drag it or use the arrow keys to spin it',
      designs: { malecon: 'Boardwalk', grafito: 'Graphite', nube: 'Cloud', pista: 'Track', neon: 'Neon', esmeralda: 'Emerald' },
      tracks: ['Midnight Drive', 'City Lights', 'Highway 15']
    }
  }[EN ? 'en' : 'es'];

  // Each Design: its background (img/home/<id>.webp, a lighter copy of the app's wallpaper), thumb and accent.
  const DESIGNS = [
    { id: 'malecon', thumb: 'malecon-neon', c: '#FF4FA3' },
    { id: 'grafito', thumb: 'grafito-cielo', c: '#FFB224' },
    { id: 'nube', thumb: 'nube-dunas', c: '#FF9F0A' },
    { id: 'pista', thumb: 'pista-ocaso', c: '#FF453A' },
    { id: 'neon', thumb: 'neon-luna', c: '#FF4F9A' },
    { id: 'esmeralda', thumb: 'cristal-aurora', c: '#3DDBB4' }
  ];
  const CARS = [
    { id: 'lancer', name: 'Lancer Evo X', img: 'mitsubishi-lancer-evo-2010', spin: true },
    { id: 'corolla', name: 'Corolla 2011', img: 'toyota-corolla-e140-2011' },
    { id: 'rav4', name: 'RAV4 2016', img: 'toyota-rav4-2016' },
    { id: 'jetta', name: 'Jetta 2015', img: 'volkswagen-jetta-2015' },
    { id: 'tacoma', name: 'Tacoma 2012', img: 'toyota-tacoma-2012' },
    { id: 's1000rr', name: 'S1000 RR', img: 'bmw-s1000-rr' }
  ];
  const TRACKS = [
    { a: 'Neon Highway', d: 222, cover: 'linear-gradient(165deg,#120f3a 0%,#4a2382 48%,#ff6f61 84%,#ffb37a 100%)' },
    { a: 'Kilómetro 9', d: 185, cover: 'linear-gradient(160deg,#03252e 0%,#0f6b73 52%,#7fe0c8 100%)' },
    { a: 'Los Faros', d: 250, cover: 'linear-gradient(170deg,#2a1206 0%,#a2420f 50%,#ffc35a 100%)' }
  ];

  const bgSrc = id => BASE + 'img/home/' + id + '.webp';
  const frameSrc = i => BASE + 'img/giro/' + String(i).padStart(2, '0') + '.webp';
  const loadImg = src => new Promise(res => { const i = new Image(); i.onload = i.onerror = () => res(i); i.src = src; });
  const svg = (paths, cls) => `<svg viewBox="0 0 24 24" aria-hidden="true"${cls ? ` class="${cls}"` : ''}><path d="${paths}"/></svg>`;
  const ICON = {
    home: 'M4 11l8-6.5 8 6.5v8.5a1 1 0 0 1-1 1h-4.5v-6h-5v6H5a1 1 0 0 1-1-1z',
    nav: 'M12 3.5l7 17-7-4-7 4z',
    music: 'M9 17.5V5.5l11-2v12M9 17.5a3 3 0 1 1-6 0a3 3 0 0 1 6 0zM20 15.5a3 3 0 1 1-6 0a3 3 0 0 1 6 0z',
    apps: 'M4.5 4.5h5.5v5.5H4.5zM14 4.5h5.5v5.5H14zM4.5 14h5.5v5.5H4.5zM14 14h5.5v5.5H14z',
    tune: 'M4 7.5h16M4 16.5h16M9 4.5v6M15 13.5v6',
    play: 'M8 5v14l11-7z', pause: 'M7 5h3.6v14H7zM13.4 5H17v14h-3.6z',
    next: 'M6 5.5l9 6.5-9 6.5zM16 5.5h2.4v13H16z', prev: 'M18 5.5l-9 6.5 9 6.5zM5.6 5.5H8v13H5.6z'
  };

  let started = false;
  const start = () => {
    if (started) return; started = true;

    // ── Gauge ticks (240° sweep, like the app's dial)
    let ticks = '';
    for (let i = 0; i <= 24; i++) {
      const a = (150 + i * 10) * Math.PI / 180, big = i % 4 === 0, r1 = big ? 31 : 33.5, r2 = 37;
      const f = n => n.toFixed(2);
      ticks += `<line class="tick${big ? ' big' : ''}" x1="${f(50 + r1 * Math.cos(a))}" y1="${f(50 + r1 * Math.sin(a))}" x2="${f(50 + r2 * Math.cos(a))}" y2="${f(50 + r2 * Math.sin(a))}"/>`;
    }
    const ARC = 'M11.9 72A44 44 0 1 1 88.1 72';

    const live = document.createElement('div');
    live.className = 'ld-home-live';
    live.setAttribute('role', 'group');
    live.setAttribute('aria-label', T.demo);
    live.innerHTML = `
      <img class="ld-home-bg is-on" alt=""><img class="ld-home-bg" alt="">
      <div class="ld-home-bar" aria-hidden="true">${svg(ICON.home, 'is-on')}${svg(ICON.nav)}${svg(ICON.music)}${svg(ICON.apps)}${svg(ICON.tune)}</div>
      <div class="ld-home-clock" aria-hidden="true"><div class="ld-home-time"></div><div class="ld-home-date"></div></div>
      <div class="ld-home-car" tabindex="0" role="img"><img alt="" draggable="false"><span class="ld-home-hint">${T.hint}</span></div>
      <div class="ld-home-speed" aria-hidden="true">
        <svg viewBox="0 0 100 100"><path class="trk" d="${ARC}"/>${ticks}<path class="arc" d="${ARC}" pathLength="100" stroke-dasharray="0 100"/></svg>
        <div class="ld-home-read"><span class="ld-home-num">0</span><span class="ld-home-unit">${T.unit}</span><span class="ld-home-gps">GPS</span></div>
      </div>
      <div class="ld-home-glass ld-home-music">
        <div class="ld-home-cover" aria-hidden="true"></div>
        <div class="ld-home-meta">
          <span class="ld-home-src">${T.src}</span>
          <span class="ld-home-title"></span><span class="ld-home-artist"></span>
          <div class="ld-home-prog" aria-hidden="true"><i></i></div>
          <div class="ld-home-ctl">
            <button type="button" data-act="prev" aria-label="${T.prev}">${svg(ICON.prev)}</button>
            <button type="button" class="ld-home-play" data-act="play"></button>
            <button type="button" data-act="next" aria-label="${T.next}">${svg(ICON.next)}</button>
          </div>
        </div>
      </div>
      <div class="ld-home-glass ld-home-map" aria-hidden="true">
        <svg viewBox="0 0 300 160" preserveAspectRatio="xMidYMid slice">
          <rect class="bg" width="300" height="160"/>
          <rect class="blk" x="14" y="14" width="86" height="34" rx="4"/><rect class="blk" x="138" y="14" width="40" height="34" rx="4"/>
          <rect class="blk" x="14" y="76" width="86" height="30" rx="4"/><rect class="blk" x="138" y="76" width="70" height="30" rx="4"/>
          <rect class="blk" x="230" y="76" width="60" height="70" rx="4"/><rect class="blk" x="138" y="128" width="70" height="30" rx="4"/>
          <path class="rd" d="M-10 62H310M-10 118H310M120-10V170M218-10V170"/><path class="rd s" d="M196 62L260 0M14 150L60 118"/>
          <path class="route" d="M-10 118H120V62H196L262-6"/>
          <circle class="halo" cx="120" cy="96" r="15"/><path class="me" d="M120 84l7.5 18-7.5-4.2-7.5 4.2z"/>
        </svg>
        <span class="ld-home-street">${T.street}</span>
      </div>`;
    screen.appendChild(live);

    const $ = s => live.querySelector(s);
    const bgs = live.querySelectorAll('.ld-home-bg');
    const car = $('.ld-home-car'), carImg = car.querySelector('img'), hint = $('.ld-home-hint');
    const num = $('.ld-home-num'), arc = $('.arc');
    const cover = $('.ld-home-cover'), title = $('.ld-home-title'), artist = $('.ld-home-artist'), bar = $('.ld-home-prog i');
    const playBtn = $('[data-act=play]');

    // ── Clock and date (the visitor's own time)
    const tf = new Intl.DateTimeFormat(LANG, { hour: 'numeric', minute: '2-digit', hour12: true });
    const df = new Intl.DateTimeFormat(LANG, { weekday: 'long', day: 'numeric', month: 'long' });
    const clock = () => {
      const now = new Date(), parts = tf.formatToParts(now);
      const hm = parts.filter(p => p.type !== 'dayPeriod').map(p => p.value).join('').trim();
      const dp = (parts.find(p => p.type === 'dayPeriod') || {}).value || '';
      $('.ld-home-time').innerHTML = `${hm}<small>${dp}</small>`;
      const d = df.format(now); $('.ld-home-date').textContent = d.charAt(0).toUpperCase() + d.slice(1);
    };
    clock(); let clockT = 0; // el reloj solo corre mientras el héroe está a la vista (run/halt)

    // ── Car: 24 frames of the silver Lancer (same as the catalog), or a still picture
    const N = 24, START = 4, frames = [];
    let shown = START, framesLoaded = false, touched = false, spinCar = true;
    // Mientras bajan los cuadros, el auto se queda en el que ya se ve (el arrastre no se siente roto).
    const show = i => { const j = ((i % N) + N) % N, f = frames[j]; if (f && f.complete && f.naturalWidth) { shown = j; carImg.src = f.src; } };
    const loadFrames = () => {
      if (framesLoaded) return; framesLoaded = true;
      for (let i = 0; i < N; i++) { const f = new Image(); f.src = frameSrc(i); frames[i] = f; }
    };
    const setCar = c => {
      spinCar = !!c.spin;
      car.classList.toggle('is-static', !spinCar);
      car.tabIndex = spinCar ? 0 : -1;
      car.setAttribute('aria-label', c.name + (spinCar ? ' ' + T.spin : ''));
      hint.hidden = !spinCar;
      if (spinCar) { carImg.src = frameSrc(shown); } else { carImg.src = BASE + 'img/autos/' + c.img + '.webp'; }
    };
    let dragX = null, base = START;
    car.addEventListener('pointerdown', e => {
      if (!spinCar) return;
      loadFrames(); touched = true; hint.classList.add('is-gone');
      dragX = e.clientX; base = shown; car.setPointerCapture(e.pointerId);
    });
    car.addEventListener('pointermove', e => {
      if (dragX === null) return;
      show(base - Math.round((e.clientX - dragX) / Math.max(12, car.clientWidth / 32)));
    });
    const stop = () => { dragX = null; };
    car.addEventListener('pointerup', stop); car.addEventListener('pointercancel', stop);
    car.addEventListener('keydown', e => {
      if (!spinCar || (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight')) return;
      e.preventDefault(); loadFrames(); touched = true; hint.classList.add('is-gone');
      show(shown + (e.key === 'ArrowLeft' ? 1 : -1));
    });

    // ── Speedometer: eases between 0 and ~62 km/h (still with reduced motion)
    const MAX = 120, SEQ = [34, 52, 62, 47, 58, 26, 0, 0, 41, 62, 55, 18];
    let v = calm ? 48 : 0, target = 0, seqI = 0, nextAt = 0, lastShown = -1;
    const drawSpeed = () => {
      arc.setAttribute('stroke-dasharray', (Math.min(v, MAX) / MAX * 100).toFixed(2) + ' 100');
      const n = Math.round(EN ? v * 0.621371 : v);
      if (n !== lastShown) { num.textContent = n; lastShown = n; }
    };

    // ── Music: three made-up songs, progress that runs, play/pause and next that answer
    let track = 0, elapsed = 64, playing = true;
    const setTrack = (i, keep) => {
      track = (i + TRACKS.length) % TRACKS.length; if (!keep) elapsed = 0;
      const t = TRACKS[track];
      cover.style.setProperty('--cover', t.cover); title.textContent = T.tracks[track]; artist.textContent = t.a;
    };
    const setPlaying = p => {
      playing = p; playBtn.innerHTML = svg(p ? ICON.pause : ICON.play);
      playBtn.setAttribute('aria-label', p ? T.pause : T.play);
    };
    live.querySelector('.ld-home-ctl').addEventListener('click', e => {
      const b = e.target.closest('button'); if (!b) return;
      const act = b.dataset.act;
      if (act === 'play') setPlaying(!playing);
      else if (act === 'next') setTrack(track + 1);
      else if (act === 'prev') { if (elapsed > 3) elapsed = 0; else setTrack(track - 1); }
      drawMusic();
    });
    const drawMusic = () => { bar.style.width = (elapsed / TRACKS[track].d * 100).toFixed(2) + '%'; };
    setTrack(0, true); setPlaying(true);

    // ── One loop, only while the demo is on screen and the tab is visible
    let visible = true, raf = 0, last = 0;
    const loop = t => {
      raf = 0;
      const dt = last ? Math.min(t - last, 100) : 16; last = t;
      if (!calm) {
        if (t > nextAt) { target = SEQ[seqI++ % SEQ.length]; nextAt = t + 2600 + Math.random() * 1800; }
        v += (target - v) * (1 - Math.exp(-dt / 900));
        drawSpeed();
      }
      if (playing) {
        elapsed += dt / 1000;
        if (elapsed >= TRACKS[track].d) setTrack(track + 1);
        drawMusic();
      }
      run();
    };
    const run = () => {
      if (!visible || document.hidden) return;
      if (!clockT) { clock(); clockT = setInterval(clock, 15000); }
      if (!raf) raf = requestAnimationFrame(loop);
    };
    const halt = () => { if (raf) cancelAnimationFrame(raf); raf = 0; last = 0; clearInterval(clockT); clockT = 0; };
    document.addEventListener('visibilitychange', () => (document.hidden ? halt() : run()));
    if ('IntersectionObserver' in window) new IntersectionObserver(es => { visible = es[0].isIntersecting; visible ? run() : halt(); }).observe(root);
    drawSpeed(); drawMusic();

    // ── Designs: background crossfade + tokens (accent, glass, light/dark) all at once
    let design = root.dataset.design || 'grafito', bgToken = 0;
    // La página toma el color del Diseño elegido (--mundo en landing.css).
    const world = id => { const d = DESIGNS.find(x => x.id === id); if (d) document.documentElement.style.setProperty('--mundo', d.c); };
    world(design);
    const setDesign = id => {
      design = id; root.dataset.design = id; world(id);
      const token = ++bgToken, on = live.querySelector('.ld-home-bg.is-on'), off = on === bgs[0] ? bgs[1] : bgs[0];
      off.src = bgSrc(id);
      const swap = () => { if (token !== bgToken) return; off.classList.add('is-on'); on.classList.remove('is-on'); };
      (off.decode ? off.decode() : Promise.resolve()).then(swap, swap);
    };

    // ── Chips: two radiogroups (arrows move and pick, like native radios)
    const controls = document.createElement('div');
    controls.className = 'ld-home-controls';
    const chip = (attrs, inner, label) => `<button type="button" class="ld-home-chip" role="radio" ${attrs}>${inner}<span>${label}</span></button>`;
    controls.innerHTML = `
      <div class="ld-home-row"><div class="ld-home-label"><span id="ld-home-l1">${T.design}</span></div>
        <div class="ld-home-chips" role="radiogroup" aria-labelledby="ld-home-l1" data-group="design">${DESIGNS.map(d =>
          chip(`data-id="${d.id}"`, `<span class="ld-home-sw" style="--c:${d.c};background-image:url('${BASE}wallpapers/${d.thumb}-hd-thumb.webp')"></span>`, T.designs[d.id])).join('')}</div></div>
      <div class="ld-home-row"><div class="ld-home-label"><span id="ld-home-l2">${T.car}</span><span class="ld-home-more">${T.models}</span></div>
        <div class="ld-home-chips" role="radiogroup" aria-labelledby="ld-home-l2" data-group="car">${CARS.map(c =>
          chip(`data-id="${c.id}"`, `<img class="ld-home-cimg" src="${BASE}img/autos/${c.img}.webp" alt="" loading="lazy" width="54" height="27">`, c.name)).join('')}</div></div>`;
    root.insertBefore(controls, root.querySelector('.ld-home-note'));

    const pick = (group, id) => {
      group.querySelectorAll('[role=radio]').forEach(b => { const on = b.dataset.id === id; b.setAttribute('aria-checked', on); b.tabIndex = on ? 0 : -1; });
      if (group.dataset.group === 'design') { if (id !== design) setDesign(id); }
      else setCar(CARS.find(c => c.id === id));
    };
    const preload = id => { const d = DESIGNS.find(x => x.id === id); if (d && !d.pre) { d.pre = true; new Image().src = bgSrc(id); } };
    controls.querySelectorAll('[role=radiogroup]').forEach(group => {
      const items = [...group.querySelectorAll('[role=radio]')];
      const isDesign = group.dataset.group === 'design';
      group.addEventListener('click', e => { const b = e.target.closest('[role=radio]'); if (b) pick(group, b.dataset.id); });
      group.addEventListener('keydown', e => {
        const i = items.indexOf(document.activeElement); if (i < 0) return;
        const k = e.key, last = items.length - 1;
        const j = k === 'ArrowRight' || k === 'ArrowDown' ? (i === last ? 0 : i + 1) : k === 'ArrowLeft' || k === 'ArrowUp' ? (i === 0 ? last : i - 1) : k === 'Home' ? 0 : k === 'End' ? last : -1;
        if (j < 0) return;
        e.preventDefault(); items[j].focus(); items[j].scrollIntoView({ block: 'nearest', inline: 'nearest' }); pick(group, items[j].dataset.id);
      });
      if (isDesign) items.forEach(b => {
        const pre = () => preload(b.dataset.id);
        b.addEventListener('pointerenter', pre); b.addEventListener('focus', pre); b.addEventListener('touchstart', pre, { passive: true });
      });
    });
    const [gDesign, gCar] = controls.querySelectorAll('[role=radiogroup]');
    pick(gDesign, design); preload(design);
    pick(gCar, 'lancer');

    // ── First paint stays the screenshot; the live screen fades in once its background and car are ready
    bgs[0].src = bgSrc(design);
    const ready = () => {
      if (root.classList.contains('is-ready')) return;
      root.classList.add('is-ready');
      const fb = root.querySelector('.ld-home-fallback'); if (fb) { fb.alt = ''; fb.setAttribute('aria-hidden', 'true'); }
      run();
      // Los otros 23 cuadros (~860 KB) solo bajan al tocar/arrastrar el auto o cuando el héroe lleva un rato a la
      // vista, sin «ahorro de datos» ni movimiento reducido; entonces da una vuelta de bienvenida.
      const saveData = !!(navigator.connection && navigator.connection.saveData);
      if (calm || saveData || !('IntersectionObserver' in window)) return;
      let dwell = 0;
      const io = new IntersectionObserver(es => {
        clearTimeout(dwell);
        if (!es[0].isIntersecting) return;
        dwell = setTimeout(() => {
          io.disconnect();
          if (touched) return;
          loadFrames();
          const wait = () => frames.every(f => f.complete) ? spin() : setTimeout(wait, 150);
          const spin = () => { let k = 0; const t = setInterval(() => { if (touched || !spinCar || ++k > N) return clearInterval(t); show(START + k); }, 70); };
          setTimeout(wait, 300);
        }, 2500);
      }, { threshold: .6 });
      io.observe(car);
    };
    Promise.all([loadImg(bgSrc(design)), loadImg(frameSrc(START))]).then(ready);
    setTimeout(ready, 4000);
  };

  if ('IntersectionObserver' in window) {
    const io = new IntersectionObserver(es => { if (es[0].isIntersecting) { io.disconnect(); start(); } }, { rootMargin: '300px' });
    io.observe(root);
  } else start();
})();
