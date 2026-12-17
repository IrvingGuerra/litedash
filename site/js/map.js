/* LiteDash map demo (litedash.dev): search -> results -> amber route -> simulated guidance + voice.
   Streets are real OpenStreetMap data of Mexico City, pre-projected by tools/web-map-demo.py into
   data/map-demo.json. No tiles, no APIs at run time. */
(() => {
  'use strict';
  const root = document.querySelector('[data-demo="map"]');
  if (!root) return;

  const BASE = document.body.dataset.base || '';
  const LANG = (document.documentElement.lang || 'es').slice(0, 2) === 'en' ? 'en' : 'es';
  const NS = 'http://www.w3.org/2000/svg';
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');

  const TXT = {
    es: {
      screen: 'Demo del mapa de LiteDash', search: 'Buscar un lugar', clear: 'Cerrar búsqueda',
      quick: { fuel: 'Gasolinera', cafe: 'Café', parking: 'Estacionamiento' },
      near: 'Cerca de ti', none: 'Sin resultados en esta demo. Prueba «café», «gasolina» o «estacionamiento».',
      start: 'Iniciar guía', next: 'Siguiente', hear: 'Oír la guía', mute: 'Silenciar', reset: 'Reiniciar',
      min: 'min', arrive: 'llegada', arrived: 'Llegaste', again: 'Repetir', arrivedTo: 'Llegaste a {p}',
      limit: 'Límite de velocidad: {s} km/h', limitTyp: 'Límite típico en la ciudad: {s} km/h (sin dato en OpenStreetMap)',
      inD: 'En {d}', then: 'luego',
      left: 'gira a la izquierda', right: 'gira a la derecha', slightLeft: 'mantente a la izquierda',
      slightRight: 'mantente a la derecha', sharpLeft: 'gira cerrado a la izquierda',
      sharpRight: 'gira cerrado a la derecha', straight: 'sigue derecho', uturn: 'da vuelta en U',
      cont: 'continúa', round: 'en la glorieta toma la {x}.ª salida', arriveAt: 'llegas a tu destino',
      onto: 'hacia {n}', along: 'por {n}', speakArrived: 'Llegaste a tu destino', m: 'm', km: 'km', mSpoken: 'metros', kmSpoken: 'kilómetros',
      note: 'Demo con calles reales de OpenStreetMap. En LiteDash funciona sin internet en 82 países.',
      credit: '© OpenStreetMap contributors', voice: 'es',
      words: { fuel: 'gasolina gasolinera combustible', cafe: 'café cafe cafetería coffee', parking: 'estacionamiento estacionar parking' },
    },
    en: {
      screen: 'LiteDash map demo', search: 'Search a place', clear: 'Close search',
      quick: { fuel: 'Gas station', cafe: 'Coffee', parking: 'Parking' },
      near: 'Near you', none: 'No results in this demo. Try “coffee”, “gas” or “parking”.',
      start: 'Start guidance', next: 'Next', hear: 'Hear guidance', mute: 'Mute', reset: 'Reset',
      min: 'min', arrive: 'arrive', arrived: 'You have arrived', again: 'Replay', arrivedTo: 'You have arrived at {p}',
      limit: 'Speed limit: {s} km/h', limitTyp: 'Typical city limit: {s} km/h (not in OpenStreetMap)',
      inD: 'In {d}', then: 'then',
      left: 'turn left', right: 'turn right', slightLeft: 'keep left', slightRight: 'keep right',
      sharpLeft: 'make a sharp left', sharpRight: 'make a sharp right', straight: 'go straight', uturn: 'make a U-turn',
      cont: 'continue', round: 'at the roundabout, take the {x} exit', arriveAt: 'you reach your destination',
      onto: 'onto {n}', along: 'onto {n}', speakArrived: 'You have arrived', m: 'm', km: 'km', mSpoken: 'meters', kmSpoken: 'kilometers',
      note: 'Demo with real OpenStreetMap streets. In LiteDash it works offline in 82 countries.',
      credit: '© OpenStreetMap contributors', voice: 'en',
      words: { fuel: 'gas fuel petrol station', cafe: 'coffee cafe café', parking: 'parking park garage' },
    },
  }[LANG];

  // 24x24 stroke icons
  const ICON = {
    straight: 'M12 20V5M6 11l6-6 6 6',
    right: 'M7 20v-7a4 4 0 0 1 4-4h8M15 5l4 4-4 4',
    left: 'M17 20v-7a4 4 0 0 0-4-4H5M9 5 5 9l4 4',
    slightRight: 'M9 20v-6l7-8M11 6h5v5',
    slightLeft: 'M15 20v-6L8 6M13 6H8v5',
    sharpRight: 'M8 20V6l8 8M16 8v6h-6',
    sharpLeft: 'M16 20V6l-8 8M8 8v6h6',
    uturn: 'M16 20V9a4 4 0 0 0-8 0v6M4 11l4 4 4-4',
    round: 'M12 21v-6M12 15a4 4 0 1 1 3-1.4M15 13.6l4 4M15 18h4v-4',
    arrive: 'M12 21s-6-5.6-6-11a6 6 0 0 1 12 0c0 5.4-6 11-6 11zM12 12a2 2 0 1 0 0-4 2 2 0 0 0 0 4z',
    fuel: 'M6 20V6a1 1 0 0 1 1-1h6a1 1 0 0 1 1 1v14M4.5 20h11M8 9h4M14 11h2l2 2v4.5a1 1 0 0 0 2 0V9l-2.5-2.5',
    cafe: 'M5 9h11v5a4 4 0 0 1-4 4H9a4 4 0 0 1-4-4zM16 10h1.5a2 2 0 0 1 0 4H16M8.5 4.5v2M12 4v2.5',
    parking: 'M9 19V5h4.5a3.5 3.5 0 0 1 0 7H9',
    speaker: 'M4 10v4h3l5 4V6L7 10zM16 9a4 4 0 0 1 0 6M18.5 6.5a7.5 7.5 0 0 1 0 11',
    muted: 'M4 10v4h3l5 4V6L7 10zM16 9.5l5 5M21 9.5l-5 5',
    close: 'M6 6l12 12M18 6 6 18',
    search: 'M10.5 17a6.5 6.5 0 1 0 0-13 6.5 6.5 0 0 0 0 13zM15.5 15.5 20 20',
  };
  const icon = (k, cls = '') =>
    `<svg class="ld-map-ico ${cls}" viewBox="0 0 24 24" aria-hidden="true" focusable="false"><path d="${ICON[k]}"/></svg>`;
  const el = (tag, attrs = {}, parent) => {
    const n = document.createElementNS(NS, tag);
    for (const k in attrs) n.setAttribute(k, attrs[k]);
    if (parent) parent.appendChild(n);
    return n;
  };
  const fmt = (s, o) => s.replace(/\{(\w)\}/g, (_, k) => o[k]);
  const esc = (s) => s.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

  // ── start only when the block gets near the screen ──
  let started = false;
  const io = new IntersectionObserver((es) => {
    for (const e of es) {
      if (e.isIntersecting && !started) {
        started = true;
        fetch(BASE + 'data/map-demo.json').then((r) => r.json()).then(build).catch(() => {});
      }
      visible = e.isIntersecting;
      if (visible) kickFn();
    }
  }, { rootMargin: '300px' });
  let visible = false, kickFn = () => {};
  io.observe(root);
  document.addEventListener('visibilitychange', () => { if (!document.hidden && visible) kickFn(); });

  function build(D) {
    root.classList.add('ld-map');
    root.innerHTML = `
      <div class="ld-map-screen" role="region" aria-label="${TXT.screen}">
        <svg class="ld-map-svg" aria-hidden="true" focusable="false"></svg>
        <div class="ld-map-top">
          <form class="ld-map-search" role="search">
            ${icon('search')}
            <input type="search" enterkeyhint="search" autocomplete="off" placeholder="${TXT.search}" aria-label="${TXT.search}">
            <button type="button" class="ld-map-iconbtn ld-map-clear" aria-label="${TXT.clear}" hidden>${icon('close')}</button>
          </form>
          <div class="ld-map-quick">
            ${['fuel', 'cafe', 'parking'].map((c) => `<button type="button" class="ld-map-chip" data-cat="${c}">${icon(c)}<span>${TXT.quick[c]}</span></button>`).join('')}
          </div>
          <div class="ld-map-results" hidden><p class="ld-map-results-title"></p><ul></ul></div>
        </div>
        <div class="ld-map-guide" hidden>
          <div class="ld-map-guide-ico"></div>
          <div class="ld-map-guide-txt"><b class="ld-map-guide-dist"></b><span class="ld-map-guide-instr"></span><small class="ld-map-guide-street"></small></div>
        </div>
        <div class="ld-map-limit" hidden role="img"><span></span></div>
        <div class="ld-map-bottom" hidden>
          <div class="ld-map-eta" aria-live="polite"><b></b><span></span></div>
          <div class="ld-map-actions">
            <button type="button" class="ld-map-btn ld-map-voice" hidden>${icon('speaker')}<span>${TXT.hear}</span></button>
            <button type="button" class="ld-map-btn ld-map-go">${TXT.start}</button>
            <button type="button" class="ld-map-iconbtn ld-map-reset" aria-label="${TXT.reset}" title="${TXT.reset}">${icon('close')}</button>
          </div>
        </div>
        <p class="ld-map-live ld-map-sr" aria-live="assertive"></p>
      </div>
      <p class="ld-map-note">${TXT.note} <a href="https://www.openstreetmap.org/copyright" rel="noopener">${TXT.credit}</a></p>`;

    const $ = (s) => root.querySelector(s);
    const screen = $('.ld-map-screen'), svg = $('.ld-map-svg');
    const input = $('.ld-map-search input'), clearBtn = $('.ld-map-clear');
    const quick = $('.ld-map-quick'), results = $('.ld-map-results'), list = results.querySelector('ul');
    const guide = $('.ld-map-guide'), limit = $('.ld-map-limit'), bottom = $('.ld-map-bottom');
    const eta = $('.ld-map-eta'), goBtn = $('.ld-map-go'), voiceBtn = $('.ld-map-voice'), live = $('.ld-map-live');

    // ── map drawing ──
    const world = el('g', {}, svg);
    el('rect', { x: -400, y: -400, width: D.w + 800, height: D.h + 800, class: 'ld-map-bg' }, world);
    el('path', { d: D.parks, class: 'ld-map-park' }, world);
    ['ld-map-r2', 'ld-map-r1', 'ld-map-r0'].forEach((c, i) => el('path', { d: D.roads[2 - i], class: 'ld-map-road ' + c }, world));
    const routeG = el('g', {}, world);
    const routePath = el('path', { class: 'ld-map-route' }, routeG);
    const donePath = el('path', { class: 'ld-map-done' }, routeG);
    const overlay = el('g', {}, svg); // screen-sized things (labels, pins, car)
    const labels = D.labels.map((l) => {
      const t = el('text', { class: 'ld-map-label' }, overlay);
      t.textContent = l.t;
      return { ...l, n: t };
    });
    const pinG = el('g', {}, overlay);
    const car = el('g', { class: 'ld-map-car' }, overlay);
    el('circle', { r: 17, class: 'ld-map-car-halo' }, car);
    el('path', { d: 'M0-12 9 10 0 5-9 10Z', class: 'ld-map-car-arrow' }, car);

    // ── state ──
    let state = 'idle', place = null, pins = [], routeLen = 0, mPerUnit = 1, cum = [];
    let carPos = D.start.slice(), carHead = headingOf(D.places[0].route), driveM = 0, stepIdx = -1;
    let driving = false, last = 0, voiceOn = false, voice = null, lastSpoken = -1;
    const cam = { cx: D.w / 2, cy: D.h / 2, w: D.w, rot: 0, ax: 0.5, ay: 0.5 }, tgt = { ...cam };
    let follow = false;

    function headingOf(r, i = 0) {
      const a = r[i], b = r[Math.min(i + 1, r.length - 1)];
      return (Math.atan2(b[0] - a[0], -(b[1] - a[1])) * 180) / Math.PI;
    }
    const size = () => [screen.clientWidth || 1, screen.clientHeight || 1];

    // Camera target that fits a bbox into the free part of the screen.
    function fit(xs, ys, topPx, botPx, leftPx = 0, pad = 36) {
      const [sw, sh] = size();
      const x0 = Math.min(...xs), x1 = Math.max(...xs), y0 = Math.min(...ys), y1 = Math.max(...ys);
      const availW = Math.max(80, sw - leftPx), availH = Math.max(80, sh - topPx - botPx);
      const s = Math.max((x1 - x0 + 20) / Math.max(60, availW - pad * 2), (y1 - y0 + 20) / Math.max(60, availH - pad * 2), 0.35);
      const w = sw * s, h = sh * s, ax = (leftPx + availW / 2) / sw, ay = (topPx + availH / 2) / sh;
      // slide toward the map's inside (no empty edge) while the bbox stays in the free area
      const clamp = (v, lo, hi) => Math.min(Math.max(v, lo), hi);
      const slide = (c, lo, hi, mlo, mhi) => (mlo <= mhi ? clamp(clamp(c, mlo, mhi), lo, hi) : c);
      const cx = slide((x0 + x1) / 2, x1 + pad * s - w * (1 - ax), x0 - (pad + leftPx) * s + w * ax, w * ax, D.w - w * (1 - ax));
      const cy = slide((y0 + y1) / 2, y1 + (pad + botPx) * s - h * (1 - ay), y0 - (pad + topPx) * s + h * ay, h * ay, D.h - h * (1 - ay));
      Object.assign(tgt, { cx, cy, w, rot: 0, ax, ay });
      follow = false;
    }
    function overview() { // the whole zone, with the car below the search chips
      const [sw, sh] = size();
      const s = Math.min(D.w / sw, D.h / sh) * (sw < 640 ? 0.62 : 0.92), w = sw * s, h = sh * s, ax = 0.5, ay = 0.6;
      const clamp = (v, lo, hi) => (lo <= hi ? Math.min(Math.max(v, lo), hi) : (lo + hi) / 2);
      Object.assign(tgt, {
        cx: clamp(D.start[0] + 80, w * ax, D.w - w * (1 - ax)),
        cy: clamp(D.start[1], h * ay, D.h - h * (1 - ay)),
        w, rot: 0, ax, ay,
      });
      follow = false;
    }
    const topH = () => root.querySelector(state === 'results' ? '.ld-map-top' : '.ld-map-guide').offsetHeight + 16;
    const botH = () => (bottom.hidden ? 0 : bottom.offsetHeight + 12);

    // ── render loop ──
    let raf = 0;
    function kick() { if (!raf && svg.isConnected) raf = requestAnimationFrame(frame); }
    kickFn = kick;
    function frame(t) {
      raf = 0;
      // fuera de vista o con la pestaña oculta no se dibuja; el observador o visibilitychange lo reanudan
      if (!visible || document.hidden) { last = 0; return; }
      const dt = Math.min(0.05, last ? (t - last) / 1000 : 0.016);
      last = t;
      if (driving && visible) advance(dt);
      if (follow) Object.assign(tgt, { cx: carPos[0], cy: carPos[1], rot: carHead });
      const k = reduced.matches ? 1 : 1 - Math.exp(-dt * (follow ? 9 : 5));
      let moving = false;
      for (const p of ['cx', 'cy', 'w', 'ax', 'ay']) {
        const d = tgt[p] - cam[p];
        cam[p] += d * k;
        if (Math.abs(d) > (p[0] === 'a' ? 0.001 : 0.3)) moving = true;
      }
      let dr = ((tgt.rot - cam.rot + 540) % 360) - 180;
      cam.rot += dr * k;
      if (Math.abs(dr) > 0.2) moving = true;
      draw();
      if (moving || driving) raf = requestAnimationFrame(frame);
      else last = 0;
    }
    function toScreen(p) { // world -> viewBox coords
      const r = (-cam.rot * Math.PI) / 180, x = p[0] - cam.cx, y = p[1] - cam.cy;
      return [x * Math.cos(r) - y * Math.sin(r), x * Math.sin(r) + y * Math.cos(r)];
    }
    function draw() {
      const [sw, sh] = size();
      const h = (cam.w * sh) / sw, u = cam.w / sw; // units per css px
      svg.setAttribute('viewBox', `${-cam.w * cam.ax} ${-h * cam.ay} ${cam.w} ${h}`);
      world.setAttribute('transform', `rotate(${-cam.rot}) translate(${-cam.cx} ${-cam.cy})`);
      const rw = Math.max(5 * u, 4);
      routePath.style.strokeWidth = rw;
      donePath.style.strokeWidth = rw + 0.6 * u;
      const fs = 11 * u;
      for (const l of labels) {
        const [x, y] = toScreen(l.p);
        let a = l.a - cam.rot;
        a = ((a + 540) % 360) - 180;
        if (a > 90) a -= 180; else if (a < -90) a += 180;
        l.n.setAttribute('transform', `translate(${x} ${y}) rotate(${a})`);
        l.n.style.fontSize = fs + 'px';
        l.n.style.strokeWidth = 3 * u + 'px';
        l.n.style.display = u > 1.7 ? 'none' : ''; // too zoomed out: names would pile up
      }
      for (const p of pins) {
        const [x, y] = toScreen(p.p);
        p.n.setAttribute('transform', `translate(${x} ${y}) scale(${u})`);
      }
      const [cx, cy] = toScreen(carPos);
      car.setAttribute('transform', `translate(${cx} ${cy}) rotate(${carHead - cam.rot}) scale(${u})`);
    }

    // ── search ──
    function showResults(cat, text) {
      let found;
      if (cat) found = D.places.filter((p) => p.cat === cat);
      else {
        const q = text.trim().toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '');
        const norm = (s) => s.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '');
        found = !q ? [] : D.places.filter((p) => norm(p.name).includes(q) || norm(TXT.words[p.cat] + ' ' + TXT.quick[p.cat]).split(' ').some((w) => w.startsWith(q) || q.startsWith(w)));
      }
      setState('results');
      results.hidden = false;
      results.querySelector('.ld-map-results-title').textContent = found.length ? TXT.near : TXT.none;
      list.innerHTML = found.map((p, i) => `<li><button type="button" class="ld-map-result" data-i="${D.places.indexOf(p)}">
          <span class="ld-map-result-ico">${icon(p.cat)}</span>
          <span class="ld-map-result-txt"><b>${esc(p.name)}</b><small>${TXT.quick[p.cat]} · ${km(p.km * 1000)} · ${p.min} ${TXT.min}</small></span>
        </button></li>`).join('');
      setPins(found);
      if (found.length) {
        const pts = found.map((p) => p.p).concat([D.start]);
        requestAnimationFrame(() => {
          const wide = size()[0] >= 700, panel = root.querySelector('.ld-map-top');
          fit(pts.map((p) => p[0]), pts.map((p) => p[1]), wide ? 0 : topH(), 0, wide ? panel.offsetWidth + 14 : 0);
          kick();
        });
      }
    }
    function setPins(places) {
      pinG.textContent = '';
      pins = places.map((p) => {
        const g = el('g', { class: 'ld-map-pin' }, pinG);
        el('circle', { r: 13 }, g);
        el('path', { d: ICON[p.cat], transform: 'translate(-8.4 -8.4) scale(.7)' }, g);
        return { p: p.p, n: g };
      });
      draw();
    }

    // ── route ──
    function choose(p) {
      place = p;
      setPins([p]);
      const d = 'M' + p.route.map((q) => q.join(' ')).join('L');
      routePath.setAttribute('d', d);
      donePath.setAttribute('d', d);
      routeLen = routePath.getTotalLength();
      mPerUnit = (p.km * 1000) / routeLen;
      cum = [0];
      for (let i = 1; i < p.route.length; i++) cum.push(cum[i - 1] + Math.hypot(p.route[i][0] - p.route[i - 1][0], p.route[i][1] - p.route[i - 1][1]));
      routeG.style.display = '';
      donePath.style.strokeDasharray = `0 ${routeLen + 1}`;
      if (!reduced.matches && routePath.animate) {
        routePath.style.strokeDasharray = routeLen;
        routePath.animate([{ strokeDashoffset: routeLen }, { strokeDashoffset: 0 }], { duration: 900, easing: 'cubic-bezier(.4,0,.2,1)' })
          .onfinish = () => { routePath.style.strokeDasharray = ''; };
      }
      driveM = 0; stepIdx = -1; lastSpoken = -1;
      carPos = p.route[0].slice(); carHead = headingOf(p.route);
      input.value = p.name;
      setState('route');
      goBtn.textContent = TXT.start;
      goBtn.hidden = false;
      updateGuide();
      requestAnimationFrame(() => { fit(p.route.map((q) => q[0]), p.route.map((q) => q[1]), topH(), botH()); kick(); });
      goBtn.focus({ preventScroll: true });
    }
    const steps = () => place.steps.filter((s) => s.t !== 'depart' && s.t !== 'exit rotary' && s.t !== 'exit roundabout');
    function km(m) {
      if (m < 1000) return `${m < 100 ? Math.round(m / 10) * 10 : Math.round(m / 50) * 50} ${TXT.m}`;
      return `${(m / 1000).toLocaleString(LANG === 'es' ? 'es-MX' : 'en-US', { maximumFractionDigits: 1 })} ${TXT.km}`;
    }
    function spokenDist(m) {
      if (m < 1000) return `${m < 100 ? Math.round(m / 10) * 10 : Math.round(m / 50) * 50} ${TXT.mSpoken}`;
      return `${(m / 1000).toLocaleString(LANG === 'es' ? 'es-MX' : 'en-US', { maximumFractionDigits: 1 })} ${TXT.kmSpoken}`;
    }
    function maneuver(s) {
      const mod = { left: 'left', right: 'right', 'slight left': 'slightLeft', 'slight right': 'slightRight', 'sharp left': 'sharpLeft', 'sharp right': 'sharpRight', straight: 'straight', uturn: 'uturn' }[s.m] || 'straight';
      if (s.t === 'arrive') return { ico: 'arrive', txt: TXT.arriveAt };
      if (s.t === 'rotary' || s.t === 'roundabout') {
        const x = s.x || 1;
        const ord = LANG === 'es' ? x : x + (['th', 'st', 'nd', 'rd'][(x % 100 > 10 && x % 100 < 14) ? 0 : x % 10 < 4 ? x % 10 : 0]);
        return { ico: 'round', txt: fmt(TXT.round, { x: ord }) };
      }
      if (s.t === 'fork') return { ico: mod.includes('eft') ? 'slightLeft' : 'slightRight', txt: TXT[mod.includes('eft') ? 'slightLeft' : 'slightRight'] };
      if ((s.t === 'new name' || s.t === 'continue') && (mod === 'straight' || s.t === 'new name')) return { ico: 'straight', txt: TXT.cont };
      return { ico: mod, txt: TXT[mod] };
    }
    function stepText(s, dist, spoken) {
      const m = maneuver(s);
      const street = s.t !== 'arrive' && s.n ? s.n : '';
      const d = spoken ? spokenDist(dist) : km(dist);
      return { ...m, d, street, say: `${fmt(TXT.inD, { d })}, ${m.txt}${street ? ' ' + fmt(m.txt === TXT.cont ? TXT.along : TXT.onto, { n: street }) : ''}` };
    }
    function updateGuide() {
      const list = steps();
      let i = list.findIndex((s) => s.at > driveM + 1);
      if (i < 0) i = list.length - 1;
      const s = list[i];
      const arrived = state === 'arrived';
      const dist = Math.max(0, s.at - driveM);
      const st = stepText(s, dist);
      guide.hidden = false;
      if (arrived) {
        guide.querySelector('.ld-map-guide-ico').innerHTML = icon('arrive');
        guide.querySelector('.ld-map-guide-dist').textContent = TXT.arrived;
        guide.querySelector('.ld-map-guide-instr').textContent = place.name;
        guide.querySelector('.ld-map-guide-street').textContent = '';
      } else {
        guide.querySelector('.ld-map-guide-ico').innerHTML = icon(st.ico);
        guide.querySelector('.ld-map-guide-dist').textContent = fmt(TXT.inD, { d: st.d });
        guide.querySelector('.ld-map-guide-instr').textContent = st.txt;
        guide.querySelector('.ld-map-guide-street').textContent = st.street;
      }
      // the limit of the street we are on (the step we are inside)
      const all = place.steps;
      let cur = all[0];
      for (const x of all) if (x.at <= driveM + 1 && x.t !== 'arrive') cur = x;
      limit.hidden = arrived;
      limit.querySelector('span').textContent = cur.s;
      limit.setAttribute('aria-label', fmt(cur.typ ? TXT.limitTyp : TXT.limit, { s: cur.s }));
      limit.title = limit.getAttribute('aria-label');
      // ETA
      const left = Math.max(0, place.km * 1000 - driveM);
      const mins = Math.max(arrived ? 0 : 1, Math.round((place.min * left) / (place.km * 1000)));
      const at = new Date(Date.now() + mins * 60000).toLocaleTimeString(LANG === 'es' ? 'es-MX' : 'en-US', { hour: 'numeric', minute: '2-digit' });
      eta.querySelector('b').textContent = arrived ? '0 ' + TXT.min : `${mins} ${TXT.min}`;
      eta.querySelector('span').textContent = arrived ? place.name : `${km(left)} · ${TXT.arrive} ${at}`;
      if (i !== stepIdx) {
        stepIdx = i;
        if (state === 'drive' || state === 'arrived') speakNow();
      }
    }

    // ── guidance simulation ──
    function posAt(u) {
      const r = place.route;
      let i = 1;
      while (i < cum.length - 1 && cum[i] < u) i++;
      const t = Math.min(1, Math.max(0, (u - cum[i - 1]) / ((cum[i] - cum[i - 1]) || 1)));
      return { p: [r[i - 1][0] + (r[i][0] - r[i - 1][0]) * t, r[i - 1][1] + (r[i][1] - r[i - 1][1]) * t], h: headingOf(r, i - 1) };
    }
    function placeCar(m) {
      driveM = Math.min(m, place.km * 1000);
      const u = driveM / mPerUnit;
      const at = posAt(u);
      carPos = at.p;
      // smooth the arrow's turn
      const dh = ((at.h - carHead + 540) % 360) - 180;
      carHead += reduced.matches ? dh : dh * 0.25;
      donePath.style.strokeDasharray = `${u} ${routeLen + 1}`;
    }
    function advance(dt) {
      const total = place.km * 1000;
      const dur = Math.min(30, Math.max(18, (total / 1000) * 11)); // seconds for the whole drive
      const v = total / dur;
      const left = total - driveM;
      const ease = Math.min(1, 0.35 + driveM / 80, 0.25 + left / 60); // soft start and stop
      placeCar(driveM + v * ease * dt);
      if (driveM >= total - 0.5) finish();
      updateGuide();
    }
    function startDrive() {
      if (state === 'arrived') { driveM = 0; stepIdx = -1; lastSpoken = -1; carHead = headingOf(place.route); placeCar(0); }
      setState('drive');
      if (reduced.matches) {
        goBtn.textContent = TXT.next;
        Object.assign(tgt, { w: driveWidth(), ax: 0.5, ay: 0.68 });
        follow = true;
        nextStep(true);
      } else {
        goBtn.hidden = true;
        driving = true;
        follow = true;
        Object.assign(tgt, { w: driveWidth(), ax: 0.5, ay: 0.68 });
        speakNow();
      }
      kick();
    }
    function driveWidth() { const [sw] = size(); return Math.min(620, Math.max(320, sw * 0.5)); }
    function nextStep(first) { // reduced motion: jump from maneuver to maneuver
      if (!first) {
        const list = steps(), s = list[Math.max(0, stepIdx)];
        placeCar(s.at);
        const after = posAt(s.at / mPerUnit + 2);
        carHead = after.h;
        if (s.t === 'arrive' || driveM >= place.km * 1000 - 1) return finish();
      }
      updateGuide();
      if (first) speakNow();
      kick();
    }
    function finish() {
      driving = false;
      placeCar(place.km * 1000);
      setState('arrived');
      goBtn.hidden = false;
      goBtn.textContent = TXT.again;
      updateGuide();
      say(TXT.speakArrived);
      live.textContent = fmt(TXT.arrivedTo, { p: place.name });
      requestAnimationFrame(() => { fit(place.route.map((q) => q[0]), place.route.map((q) => q[1]), topH(), botH()); kick(); });
    }

    // ── voice (browser speech synthesis) ──
    function pickVoice() {
      if (!('speechSynthesis' in window)) return null;
      const vs = speechSynthesis.getVoices().filter((v) => v.lang && v.lang.toLowerCase().startsWith(TXT.voice));
      const want = LANG === 'es' ? 'es-mx' : 'en-us';
      return vs.find((v) => v.lang.toLowerCase().replace('_', '-') === want) || vs[0] || null;
    }
    function initVoice() {
      voice = pickVoice();
      voiceBtn.hidden = !voice || state === 'idle' || state === 'results';
    }
    if ('speechSynthesis' in window) {
      initVoice();
      speechSynthesis.addEventListener?.('voiceschanged', initVoice);
    }
    function say(text) {
      if (!voiceOn || !voice) return;
      speechSynthesis.cancel();
      const u = new SpeechSynthesisUtterance(text);
      u.voice = voice; u.lang = voice.lang; u.rate = 1.02;
      speechSynthesis.speak(u);
    }
    function speakNow() {
      if (!place || state === 'arrived') return;
      const list = steps(), s = list[Math.max(0, stepIdx)];
      const st = stepText(s, Math.max(0, s.at - driveM), true);
      const text = s.t === 'arrive' ? `${fmt(TXT.inD, { d: st.d })}, ${TXT.arriveAt}` : st.say;
      live.textContent = text;
      if (lastSpoken !== stepIdx || !voiceOn) say(text);
      lastSpoken = stepIdx;
    }
    voiceBtn.addEventListener('click', () => {
      voiceOn = !voiceOn;
      voiceBtn.setAttribute('aria-pressed', voiceOn);
      voiceBtn.innerHTML = `${icon(voiceOn ? 'muted' : 'speaker')}<span>${voiceOn ? TXT.mute : TXT.hear}</span>`;
      if (voiceOn) { lastSpoken = -1; state === 'arrived' ? say(TXT.speakArrived) : speakNow(); } else speechSynthesis.cancel();
    });

    // ── states ──
    function setState(s) {
      state = s;
      root.dataset.state = s;
      const routeish = s === 'route' || s === 'drive' || s === 'arrived';
      quick.hidden = s !== 'idle';
      results.hidden = s !== 'results';
      root.querySelector('.ld-map-top').hidden = routeish;
      clearBtn.hidden = s === 'idle';
      guide.hidden = !routeish;
      limit.hidden = !routeish;
      bottom.hidden = !routeish;
      voiceBtn.hidden = !voice || !routeish;
      if (!routeish) routeG.style.display = 'none';
    }
    function reset() {
      driving = false;
      if ('speechSynthesis' in window) speechSynthesis.cancel();
      place = null;
      input.value = '';
      setPins([]);
      carPos = D.start.slice(); carHead = headingOf(D.places[0].route);
      setState('idle');
      overview();
      kick();
    }

    // ── events ──
    quick.addEventListener('click', (e) => {
      const b = e.target.closest('[data-cat]');
      if (b) { input.value = TXT.quick[b.dataset.cat]; showResults(b.dataset.cat); list.querySelector('button')?.focus({ preventScroll: true }); }
    });
    $('.ld-map-search').addEventListener('submit', (e) => {
      e.preventDefault();
      showResults(null, input.value);
      list.querySelector('button')?.focus({ preventScroll: true });
    });
    input.addEventListener('input', () => {
      if (input.value.trim().length >= 2) showResults(null, input.value);
      else if (!input.value.trim() && state === 'results') { setPins([]); setState('idle'); overview(); kick(); }
    });
    input.addEventListener('keydown', (e) => {
      if (e.key === 'ArrowDown') { e.preventDefault(); list.querySelector('button')?.focus({ preventScroll: true }); }
      if (e.key === 'Escape') reset();
    });
    list.addEventListener('click', (e) => {
      const b = e.target.closest('[data-i]');
      if (b) choose(D.places[+b.dataset.i]);
    });
    list.addEventListener('keydown', (e) => {
      const bs = [...list.querySelectorAll('button')], i = bs.indexOf(document.activeElement);
      if (e.key === 'ArrowDown' && i >= 0) { e.preventDefault(); bs[Math.min(bs.length - 1, i + 1)].focus(); }
      if (e.key === 'ArrowUp' && i >= 0) { e.preventDefault(); (i ? bs[i - 1] : input).focus(); }
      if (e.key === 'Escape') { reset(); input.focus(); }
    });
    clearBtn.addEventListener('click', () => { reset(); input.focus(); });
    $('.ld-map-reset').addEventListener('click', () => { reset(); input.focus({ preventScroll: true }); });
    goBtn.addEventListener('click', () => {
      if (state === 'drive' && reduced.matches) nextStep(false);
      else startDrive();
    });
    new ResizeObserver(() => {
      if (state === 'idle') overview();
      else if (state === 'results') return draw();
      else if (state === 'drive') Object.assign(tgt, { w: driveWidth() });
      else if (place) fit(place.route.map((q) => q[0]), place.route.map((q) => q[1]), topH(), botH());
      Object.assign(cam, tgt, { rot: cam.rot });
      draw();
      kick();
    }).observe(screen);
    reduced.addEventListener?.('change', () => { if (driving) { driving = false; goBtn.hidden = false; goBtn.textContent = TXT.next; } });

    setState('idle');
    overview();
    Object.assign(cam, tgt);
    draw();
    kick();
  }
})();
