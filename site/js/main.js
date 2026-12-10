/* VK Tea: прелоадер, плавный скролл, анимации от скролла, данные релиза. */
(function () {
  'use strict';

  const html = document.documentElement;
  const $ = (sel, root) => (root || document).querySelector(sel);
  const $$ = (sel, root) => Array.from((root || document).querySelectorAll(sel));

  const params = new URLSearchParams(location.search);
  const isStatic = params.has('static');
  const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  const finePointer = window.matchMedia('(hover: hover) and (pointer: fine)').matches;
  const hasGsap = typeof window.gsap !== 'undefined';
  const animate = hasGsap && !reduce && !isStatic;

  const REPO = 'explorerTNT/vk-tea';
  const MONTHS = ['января', 'февраля', 'марта', 'апреля', 'мая', 'июня', 'июля', 'августа', 'сентября', 'октября', 'ноября', 'декабря'];
  const CHANGELOG_LIMIT = 4;
  const CHANGELOG_SKIP = ['прочее', 'other'];

  /* ---------- статический режим (?static=1&s=id): всё видно без анимаций, для снимков ---------- */

  function initStatic() {
    html.classList.add('is-static');
    const id = params.get('s');
    const target = id && document.getElementById(id);
    if (target) document.body.style.marginTop = -target.getBoundingClientRect().top + 'px';
  }

  /* ---------- навигация и меню ---------- */

  function initNav(lenis) {
    const nav = $('#nav');
    const burger = $('.nav__burger');
    const menu = $('#menu');
    let menuOpen = false;
    let lastY = window.scrollY;

    function onScroll(y, direction) {
      nav.classList.toggle('is-solid', y > 24);
      nav.classList.toggle('is-hidden', !menuOpen && direction === 1 && y > 480);
    }

    function setMenu(open) {
      menuOpen = open;
      html.classList.toggle('menu-open', open);
      burger.setAttribute('aria-expanded', String(open));
      menu.setAttribute('aria-hidden', String(!open));
      if (lenis) {
        if (open) lenis.stop();
        else lenis.start();
      }
      document.body.style.overflow = open ? 'hidden' : '';
    }

    if (lenis) lenis.on('scroll', info => onScroll(info.scroll, info.direction));
    else window.addEventListener('scroll', () => {
      const y = window.scrollY;
      onScroll(y, y > lastY ? 1 : -1);
      lastY = y;
    }, { passive: true });
    onScroll(lastY, -1);

    burger.addEventListener('click', () => setMenu(!menuOpen));

    document.addEventListener('click', event => {
      const link = event.target.closest('a[href^="#"]');
      if (!link) return;
      const hash = link.getAttribute('href');
      const target = hash.length > 1 && document.getElementById(hash.slice(1));
      if (!target) return;
      event.preventDefault();
      if (menuOpen) setMenu(false);
      if (lenis) lenis.scrollTo(target, { offset: -72, duration: 1.5 });
      else target.scrollIntoView({ behavior: reduce ? 'auto' : 'smooth', block: 'start' });
      history.replaceState(null, '', hash);
    });
  }

  /* ---------- экраны: активный блок переключает картинку в телефоне ---------- */

  function initShowcase() {
    const features = $$('.feature');
    if (!features.length || !('IntersectionObserver' in window)) return;
    const shots = $$('[data-shot-img]');
    let current = null;
    const setActive = name => {
      const switched = current !== null && current !== name;
      current = name;
      features.forEach(f => f.classList.toggle('is-on', f.dataset.shot === name));
      shots.forEach(s => s.classList.toggle('is-on', s.dataset.shotImg === name));
      // телефон слегка подпрыгивает при смене экрана
      if (switched && hasGsap) window.gsap.fromTo('.phone-wrap--show', { y: -14 }, { y: 0, duration: 0.9, ease: 'power3.out', overwrite: 'auto' });
    };
    const io = new IntersectionObserver(entries => {
      entries.forEach(entry => {
        if (entry.isIntersecting) setActive(entry.target.dataset.shot);
      });
    }, { rootMargin: '-45% 0px -45% 0px' });
    features.forEach(f => io.observe(f));
  }

  /* ---------- фонарик за курсором на карточках ---------- */

  function initSpotlight() {
    if (!finePointer) return;
    $$('.card').forEach(card => {
      card.addEventListener('pointermove', event => {
        const rect = card.getBoundingClientRect();
        card.style.setProperty('--mx', event.clientX - rect.left + 'px');
        card.style.setProperty('--my', event.clientY - rect.top + 'px');
      });
    });
  }

  /* ---------- релиз: версия, ссылка на APK, размер, дата, changelog ---------- */

  function formatSize(bytes) {
    return bytes >= 1048576 ? Math.round(bytes / 1048576) + ' МБ' : Math.round(bytes / 1024) + ' КБ';
  }

  function formatDate(iso) {
    const date = new Date(iso);
    return isNaN(date.getTime()) ? '' : MONTHS[date.getMonth()] + ' ' + date.getFullYear();
  }

  function plural(count, forms) {
    const n = Math.abs(count) % 100;
    const d = n % 10;
    if (n > 10 && n < 20) return forms[2];
    if (d > 1 && d < 5) return forms[1];
    if (d === 1) return forms[0];
    return forms[2];
  }

  /* на странице короткая выжимка: технические разделы и хвост списка уходят в ссылку на GitHub */
  function renderChangelog(text, root, url) {
    const parts = [];
    let part = null;
    let skipped = false;
    let hidden = 0;
    text.split(/\r?\n/).forEach(raw => {
      const line = raw.trim();
      if (!line || line === '---') return;
      if (/^#{1,6}\s/.test(line)) {
        if (/^###\s/.test(line)) {
          const name = line.replace(/^###\s*/, '');
          part = null;
          skipped = CHANGELOG_SKIP.some(word => name.toLowerCase().includes(word));
          if (skipped) return;
          part = { name, items: [] };
          parts.push(part);
        }
        return;
      }
      if (/^\s*[-*]\s/.test(line)) {
        if (skipped) {
          hidden++;
          return;
        }
        if (!part) {
          part = { name: '', items: [] };
          parts.push(part);
        }
        part.items.push(line.replace(/^\s*[-*]\s*/, '').replace(/^(feat|fix|docs|test|chore|ci|refactor|perf|build)(\([^)]*\))?:\s*/i, ''));
      }
    });
    parts.forEach(entry => {
      const box = document.createElement('div');
      if (entry.name) {
        const title = document.createElement('h4');
        title.textContent = entry.name;
        box.appendChild(title);
      }
      const list = document.createElement('ul');
      entry.items.slice(0, CHANGELOG_LIMIT).forEach(text => {
        const item = document.createElement('li');
        item.textContent = text;
        list.appendChild(item);
      });
      hidden += Math.max(0, entry.items.length - CHANGELOG_LIMIT);
      box.appendChild(list);
      root.appendChild(box);
    });
    if (hidden > 0 && url) {
      const more = document.createElement('a');
      more.className = 'changelog__more';
      more.href = url;
      more.target = '_blank';
      more.rel = 'noopener';
      more.textContent = 'Ещё ' + hidden + ' ' + plural(hidden, ['изменение', 'изменения', 'изменений']) + ' на GitHub';
      root.appendChild(more);
    }
  }

  function applyRelease(release) {
    const apk = (release.assets || []).find(asset => /\.apk$/i.test(asset.name));
    const tag = release.tag_name || '';
    if (tag) $$('[data-release-tag]').forEach(el => { el.textContent = tag; });
    if (apk) {
      $$('[data-download]').forEach(link => { link.href = apk.browser_download_url; });
      $$('[data-release-size]').forEach(el => { el.textContent = formatSize(apk.size); });
    }
    if (release.published_at) $$('[data-release-date]').forEach(el => { el.textContent = formatDate(release.published_at); });
    const box = $('.dl__changelog');
    const list = $('[data-changelog]');
    if (box && list && release.body) {
      renderChangelog(release.body, list, release.html_url);
      if (list.querySelector('li')) {
        box.hidden = false;
        if (hasGsap && window.ScrollTrigger) ScrollTrigger.refresh();
      }
    }
  }

  function loadRelease() {
    fetch('https://api.github.com/repos/' + REPO + '/releases/latest', { headers: { Accept: 'application/vnd.github+json' } })
      .then(response => (response.ok ? response.json() : Promise.reject(new Error('HTTP ' + response.status))))
      .then(applyRelease)
      .catch(() => {});
  }

  /* ---------- анимации ---------- */

  function initLenis() {
    if (typeof window.Lenis === 'undefined' || !window.ScrollTrigger) return null;
    const lenis = new window.Lenis({ lerp: 0.09, wheelMultiplier: 0.9 });
    lenis.on('scroll', window.ScrollTrigger.update);
    window.gsap.ticker.add(time => lenis.raf(time * 1000));
    window.gsap.ticker.lagSmoothing(0);
    // липкий телефон заваливается от скорости скролла
    const stickyPhone = $('.phone-wrap--show');
    if (stickyPhone && !reduce) {
      const setSkew = window.gsap.quickTo(stickyPhone, 'skewY', { duration: 0.5, ease: 'power3.out' });
      lenis.on('scroll', info => setSkew(Math.max(-2.4, Math.min(2.4, (info.velocity || 0) * 0.045))));
    }
    html.classList.add('has-lenis');
    return lenis;
  }

  function splitHero() {
    if (!window.SplitText) return [];
    const chars = [];
    $$('.hero__title [data-chars]').forEach(el => {
      chars.push(...window.SplitText.create(el, { type: 'chars', charsClass: 'char' }).chars);
    });
    return chars;
  }

  function floatIdle() {
    window.gsap.to('.phone--hero', { y: -14, duration: 3.6, yoyo: true, repeat: -1, ease: 'sine.inOut' });
    window.gsap.to('.teapot__body', { rotation: 1.4, duration: 5.2, yoyo: true, repeat: -1, ease: 'sine.inOut', transformOrigin: '60% 90%' });
  }

  // счётчик прелоадера стартует сразу, шторка же уходит, только когда готовы шрифты и досчитан счётчик
  function startLoader() {
    const loader = $('.loader');
    const gate = { loader, counted: false, open: null };
    if (!loader) return gate;
    const count = $('.loader__count');
    if (count) {
      // цифры видны, только когда загрузился фирменный шрифт: подмена шрифта не дёргает вёрстку
      const faces = document.fonts;
      const ready = faces && faces.load ? Promise.race([
        faces.load('800 40px Unbounded', '0123456789'),
        new Promise(resolve => setTimeout(resolve, 600))
      ]) : Promise.resolve();
      ready.then(() => count.classList.add('is-ready'));
    }
    const bar = $('.loader__bar i');
    const state = { n: 0 };
    const duration = html.classList.contains('is-seen') ? 0.45 : 1.45;
    window.gsap.timeline({
      onComplete() {
        gate.counted = true;
        if (gate.open) gate.open();
      }
    })
      .to(state, { n: 100, duration, ease: 'power2.inOut', onUpdate() { count.textContent = Math.round(state.n); } })
      .to(bar, { scaleX: 1, duration, ease: 'power2.inOut' }, 0);
    return gate;
  }

  function startIntro(gate) {
    try { sessionStorage.setItem('vktea-seen', '1'); } catch (e) { /* приватный режим */ }

    const chars = splitHero();
    window.gsap.set(chars, { yPercent: 130 });
    window.gsap.set('.hero [data-intro]', { y: 26, opacity: 0 });
    window.gsap.set('.teapot', { scale: 0.5, opacity: 0, transformOrigin: '62% 72%' });
    window.gsap.set('.phone--hero', { y: 110, opacity: 0 });
    window.gsap.set('.strike', { rotation: -7, scaleX: 0 });

    const intro = window.gsap.timeline({ paused: true, defaults: { ease: 'power4.out' }, onComplete: floatIdle });
    if (chars.length) intro.to(chars, { yPercent: 0, duration: 1.3, stagger: 0.03 }, 0);
    intro
      .to('.teapot', { scale: 1, opacity: 1, duration: 1.8, ease: 'elastic.out(1, 0.6)' }, 0.3)
      .to('.phone--hero', { y: 0, opacity: 1, duration: 1.5 }, 0.45)
      .to('.hero [data-intro]', { y: 0, opacity: 1, duration: 1, stagger: 0.09 }, 0.6)
      .to('.strike', { scaleX: 1, duration: 0.8, ease: 'power3.inOut' }, chars.length ? 0.95 : 0.2);

    if (!gate.loader) {
      intro.progress(1);
      return;
    }

    const open = () => {
      const loader = gate.loader;
      window.gsap.timeline()
        .to('.loader__row, .loader__bar', { y: -12, opacity: 0, duration: 0.4, ease: 'power2.in' })
        .to('.loader__count', { yPercent: 30, opacity: 0, duration: 0.6, ease: 'power3.in' }, '<')
        .to(loader, { yPercent: -100, duration: 1.05, ease: 'power4.inOut', onComplete() { loader.remove(); } }, '-=0.25')
        .add(() => intro.play(), '-=0.7');
    };
    gate.open = open;
    if (gate.counted) open();
  }

  function initScroll() {
    const heroScroll = () => ({ trigger: '.hero', start: 'top top', end: 'bottom top', scrub: true });
    const gsap = window.gsap;

    gsap.to('.hero__copy', { yPercent: -24, opacity: 0, ease: 'none', scrollTrigger: heroScroll() });
    gsap.to('.hero__stage', { yPercent: -12, ease: 'none', scrollTrigger: heroScroll() });
    gsap.to('.teapot', { rotation: -7, y: -50, ease: 'none', scrollTrigger: heroScroll() });

    $$('[data-reveal]').forEach(el => {
      const scrollTrigger = { trigger: el, start: 'top 88%', once: true };
      const delay = parseFloat(el.dataset.delay) || 0;
      if (el.dataset.reveal === 'zoom') {
        // раскрывается из центра, как чайник, с которого снимают крышку
        gsap.fromTo(el,
          { clipPath: 'inset(24% 9% 24% 9% round 110px)', y: 90 },
          { clipPath: 'inset(0% 0% 0% 0% round 40px)', y: 0, duration: 1.5, ease: 'power4.out', scrollTrigger, clearProps: 'clip-path' });
        return;
      }
      gsap.from(el, { y: 44, opacity: 0, duration: 1.1, ease: 'power3.out', delay, scrollTrigger });
    });

    if (window.SplitText) {
      $$('[data-lines]').forEach(el => {
        const split = window.SplitText.create(el, { type: 'lines', linesClass: 'sl', mask: 'lines' });
        gsap.from(split.lines, { yPercent: 115, duration: 1.2, ease: 'power4.out', stagger: 0.1, scrollTrigger: { trigger: el, start: 'top 86%', once: true } });
      });

      const story = $('[data-words]');
      if (story) {
        const split = window.SplitText.create(story, { type: 'words', wordsClass: 'word' });
        split.words.forEach(word => {
          if (/^\d{4}$/.test(word.textContent)) word.classList.add('word--hi');
        });
        gsap.fromTo(split.words, { opacity: 0.14 }, {
          opacity: 1,
          stagger: 0.06,
          ease: 'none',
          scrollTrigger: { trigger: story, start: 'top 78%', end: 'bottom 45%', scrub: 0.4 }
        });
      }
    }

    gsap.from('.years__num', { yPercent: 60, opacity: 0, duration: 1.1, ease: 'power4.out', stagger: 0.12, scrollTrigger: { trigger: '.years', start: 'top 82%', once: true } });
    gsap.from('.vs__row', { y: 30, opacity: 0, duration: 0.9, ease: 'power3.out', stagger: 0.08, scrollTrigger: { trigger: '.vs', start: 'top 80%', once: true } });

    $$('[data-parallax]').forEach(el => {
      const range = parseFloat(el.dataset.parallax) || 60;
      gsap.fromTo(el, { y: range }, { y: -range, ease: 'none', scrollTrigger: { trigger: el.parentElement, start: 'top bottom', end: 'bottom top', scrub: true } });
    });

    const mark = $('.footer__mark');
    if (mark) gsap.from(mark, { yPercent: 46, ease: 'none', scrollTrigger: { trigger: '.footer', start: 'top bottom', end: 'bottom bottom', scrub: true } });
  }

  function initMarquee() {
    const gsap = window.gsap;
    const tweens = $$('.ribbon__track').map((track, index) => (index === 0
      ? gsap.fromTo(track, { xPercent: 0 }, { xPercent: -50, ease: 'none', duration: 38, repeat: -1 })
      : gsap.fromTo(track, { xPercent: -50 }, { xPercent: 0, ease: 'none', duration: 46, repeat: -1 })));
    html.classList.add('is-animated');

    // скорость и направление ленты зависят от скролла
    let decay;
    window.ScrollTrigger.create({
      start: 0,
      end: 'max',
      onUpdate(self) {
        const boost = 1 + Math.min(Math.abs(self.getVelocity()) / 700, 6);
        const sign = self.direction < 0 ? -1 : 1;
        tweens.forEach(tween => tween.timeScale(sign * boost));
        clearTimeout(decay);
        decay = setTimeout(() => {
          tweens.forEach(tween => gsap.to(tween, { timeScale: tween.timeScale() < 0 ? -1 : 1, duration: 1.4, ease: 'power2.out' }));
        }, 140);
      }
    });
  }

  function initTilt() {
    if (!finePointer) return;
    const gsap = window.gsap;
    const hero = $('.hero');
    const phone = $('.phone--hero');
    const pot = $('.teapot__body');
    if (!hero || !phone || !pot) return;
    const toPhoneX = gsap.quickTo(phone, 'rotationX', { duration: 0.9, ease: 'power3.out' });
    const toPhoneY = gsap.quickTo(phone, 'rotationY', { duration: 0.9, ease: 'power3.out' });
    const toPot = gsap.quickTo(pot, 'x', { duration: 1.2, ease: 'power3.out' });
    const chips = $$('.chip').map((chip, index) => ({
      to: gsap.quickTo(chip, 'x', { duration: 1.1, ease: 'power3.out' }),
      depth: index === 0 ? -26 : 30
    }));

    hero.addEventListener('pointermove', event => {
      const nx = event.clientX / window.innerWidth - 0.5;
      const ny = event.clientY / window.innerHeight - 0.5;
      toPhoneY(-13 + nx * 16);
      toPhoneX(5 - ny * 11);
      toPot(nx * 14);
      chips.forEach(chip => chip.to(nx * chip.depth));
    });
    hero.addEventListener('pointerleave', () => {
      toPhoneY(-13);
      toPhoneX(5);
      toPot(0);
      chips.forEach(chip => chip.to(0));
    });
  }

  function initMagnetic() {
    if (!finePointer) return;
    const gsap = window.gsap;
    $$('[data-magnetic]').forEach(el => {
      const xTo = gsap.quickTo(el, 'x', { duration: 0.6, ease: 'power3.out' });
      const yTo = gsap.quickTo(el, 'y', { duration: 0.6, ease: 'power3.out' });
      el.addEventListener('pointermove', event => {
        const rect = el.getBoundingClientRect();
        xTo((event.clientX - rect.left - rect.width / 2) * 0.28);
        yTo((event.clientY - rect.top - rect.height / 2) * 0.28);
      });
      el.addEventListener('pointerleave', () => {
        xTo(0);
        yTo(0);
      });
    });
  }

  function initCursor() {
    if (!finePointer) return;
    const gsap = window.gsap;
    const dot = $('.cursor__dot');
    const ring = $('.cursor__ring');
    if (!dot || !ring) return;
    gsap.set([dot, ring], { xPercent: -50, yPercent: -50, x: window.innerWidth / 2, y: window.innerHeight / 2 });
    const dx = gsap.quickTo(dot, 'x', { duration: 0.14, ease: 'power2.out' });
    const dy = gsap.quickTo(dot, 'y', { duration: 0.14, ease: 'power2.out' });
    const rx = gsap.quickTo(ring, 'x', { duration: 0.5, ease: 'power3.out' });
    const ry = gsap.quickTo(ring, 'y', { duration: 0.5, ease: 'power3.out' });
    const scale = gsap.quickTo(ring, 'scale', { duration: 0.4, ease: 'power3.out' });
    let shown = false;

    window.addEventListener('pointermove', event => {
      dx(event.clientX);
      dy(event.clientY);
      rx(event.clientX);
      ry(event.clientY);
      if (!shown) {
        shown = true;
        html.classList.add('has-cursor');
      }
    }, { passive: true });

    document.addEventListener('pointerover', event => {
      const on = !!event.target.closest('a, button, summary, [data-cursor]');
      html.classList.toggle('cursor-hover', on);
      scale(on ? 1.7 : 1);
    });
  }

  function initSteam() {
    const canvas = $('.steam');
    const pot = $('.teapot');
    if (!canvas || !pot || typeof window.TeaSteam === 'undefined') return;
    const steam = new window.TeaSteam(canvas, () => {
      const box = canvas.getBoundingClientRect();
      const teapot = pot.getBoundingClientRect();
      return { x: teapot.right - box.left - teapot.width * 0.012, y: teapot.top - box.top + teapot.height * 0.46 };
    });
    if ('IntersectionObserver' in window) {
      new IntersectionObserver(entries => {
        entries.forEach(entry => (entry.isIntersecting ? steam.start() : steam.stop()));
      }, { rootMargin: '80px' }).observe(canvas);
    } else {
      steam.start();
    }
  }

  /* ---------- запуск ---------- */

  function init() {
    if (hasGsap) {
      window.gsap.registerPlugin(window.ScrollTrigger);
      if (window.SplitText) window.gsap.registerPlugin(window.SplitText);
    }
    if (isStatic) initStatic();

    const lenis = animate ? initLenis() : null;
    initNav(lenis);
    initShowcase();
    initSpotlight();
    loadRelease();

    if (!animate) {
      const loader = $('.loader');
      if (loader) loader.remove();
      return;
    }

    const gate = startLoader();
    const fonts = document.fonts && document.fonts.ready ? document.fonts.ready : Promise.resolve();
    Promise.race([fonts, new Promise(resolve => setTimeout(resolve, 2500))]).then(() => {
      startIntro(gate);
      initSteam();
      initScroll();
      initMarquee();
      initTilt();
      initMagnetic();
      initCursor();
    });
  }

  init();
})();
