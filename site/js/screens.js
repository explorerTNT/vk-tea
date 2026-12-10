// Макеты экранов приложения в рамках телефонов.
// Разметка лежит в шаблонах index.html, здесь она собирается и наполняется.
(function () {
  'use strict';

  const PLAYERS = {
    music: {
      cover: '#scr-cover-sun',
      elapsed: '1:24',
      duration: '3:24',
      title: 'Тёплый вечер',
      artist: 'Марина Соловьёва (320 kbps | 8.5 МБ)',
      progress: 41,
      buffer: 78,
      on: [],
      busy: []
    },
    offline: {
      cover: '#scr-cover-moon',
      elapsed: '0:47',
      duration: '4:01',
      title: 'Дорога к морю',
      artist: 'Северный ветер (256 kbps | 7.1 МБ)',
      progress: 19.5,
      buffer: 31,
      on: ['save', 'shuffle'],
      busy: ['download']
    }
  };

  // столбики голосового сообщения в px макета 720x1536, сыграны первые 9
  const WAVE = [8, 18, 30, 44, 36, 22, 14, 40, 48, 34, 20, 12, 26, 38, 46, 30, 16, 10, 24, 42, 36, 18, 12, 28, 20];
  const WAVE_PLAYED = 9;

  const template = id => document.getElementById(id);

  function clock() {
    const now = new Date();
    return now.getHours() + ':' + String(now.getMinutes()).padStart(2, '0');
  }

  function buildPlayer(name) {
    const data = PLAYERS[name];
    const root = template('tpl-scr-player').content.cloneNode(true);
    const slot = key => root.querySelector('[data-slot="' + key + '"]');
    slot('cover').setAttribute('href', data.cover);
    slot('elapsed').textContent = data.elapsed;
    slot('duration').textContent = data.duration;
    slot('title').textContent = data.title;
    slot('artist').textContent = data.artist;
    slot('buffer').style.width = data.buffer + '%';
    slot('progress').style.width = data.progress + '%';
    slot('thumb').style.left = data.progress + '%';
    data.on.forEach(key => slot(key).classList.add('cell--on'));
    data.busy.forEach(key => slot(key).classList.add('is-busy'));
    return root;
  }

  function buildWave() {
    return WAVE.map((height, index) =>
      '<i class="' + (index < WAVE_PLAYED ? 'on' : '') + '" style="height:calc(var(--dp) * ' + height / 2 + ')"></i>'
    ).join('');
  }

  function build(name) {
    const screen = document.createElement('div');
    screen.className = 'screen screen--' + name;
    if (name === 'music' || name === 'offline') {
      screen.append(buildPlayer(name));
    } else if (name === 'theme') {
      for (const variant of ['', ' night']) {
        const app = document.createElement('div');
        app.className = 'app' + variant;
        app.append(template('tpl-scr-feed').content.cloneNode(true));
        screen.append(app);
      }
    } else {
      const app = document.createElement('div');
      app.className = 'app' + (name === 'chat' ? ' chat' : '');
      app.append(template('tpl-scr-' + name).content.cloneNode(true));
      screen.append(app);
    }
    for (const node of screen.querySelectorAll('[data-clock]')) node.textContent = clock();
    for (const wave of screen.querySelectorAll('.voice__wave')) wave.innerHTML = buildWave();
    return screen;
  }

  function mountInto(host) {
    if (host.dataset.screenMounted) return;
    host.append(build(host.dataset.screen));
    host.dataset.screenMounted = '1';
  }

  // экраны тяжёлые: собираются, когда их телефон подъезжает к окну, а не все сразу при загрузке
  function mountLazy() {
    const hosts = document.querySelectorAll('[data-screen]:not([data-screen-mounted])');
    if (!('IntersectionObserver' in window)) {
      hosts.forEach(mountInto);
      return;
    }
    const io = new IntersectionObserver(entries => {
      for (const entry of entries) {
        if (!entry.isIntersecting) continue;
        io.unobserve(entry.target);
        mountInto(entry.target);
      }
    }, { rootMargin: '900px 0px' });
    hosts.forEach(host => io.observe(host));
  }

  function mount() {
    document.querySelectorAll('[data-screen]:not([data-screen-mounted])').forEach(mountInto);
  }

  window.VKTeaScreens = { build, mount };
  mountLazy();
})();
