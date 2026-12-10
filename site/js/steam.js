/* Пар над носиком чайника: мягкие частицы на canvas 2d, позиция считается от возраста. */
(function () {
  'use strict';

  class TeaSteam {
    constructor(canvas, emitter) {
      this.canvas = canvas;
      this.ctx = canvas.getContext('2d');
      this.emitter = emitter;
      this.parts = [];
      this.max = 64;
      this.running = false;
      this.raf = 0;
      this.last = 0;
      // на телефонах хватит и полутора пикселей на точку: канвас пара там в полтора раза меньше
      this.dpr = Math.min(window.devicePixelRatio || 1, window.matchMedia && window.matchMedia('(pointer: coarse)').matches ? 1.5 : 2);
      this.sprite = TeaSteam.sprite();
      this.resize = this.resize.bind(this);
      this.frame = this.frame.bind(this);
      window.addEventListener('resize', this.resize);
      this.resize();
    }

    static sprite() {
      const size = 128;
      const canvas = document.createElement('canvas');
      canvas.width = canvas.height = size;
      const g = canvas.getContext('2d');
      const grad = g.createRadialGradient(size / 2, size / 2, 0, size / 2, size / 2, size / 2);
      grad.addColorStop(0, 'rgba(255,246,228,0.5)');
      grad.addColorStop(0.4, 'rgba(255,240,214,0.2)');
      grad.addColorStop(1, 'rgba(255,236,205,0)');
      g.fillStyle = grad;
      g.fillRect(0, 0, size, size);
      return canvas;
    }

    resize() {
      const rect = this.canvas.getBoundingClientRect();
      this.w = rect.width;
      this.h = rect.height;
      this.canvas.width = Math.max(1, Math.round(rect.width * this.dpr));
      this.canvas.height = Math.max(1, Math.round(rect.height * this.dpr));
      this.ctx.setTransform(this.dpr, 0, 0, this.dpr, 0, 0);
    }

    start() {
      if (this.running) return;
      this.running = true;
      for (let i = 0; i < 40; i += 1) this.spawn(true);
      this.last = performance.now();
      this.raf = requestAnimationFrame(this.frame);
    }

    stop() {
      this.running = false;
      cancelAnimationFrame(this.raf);
      this.ctx.clearRect(0, 0, this.w, this.h);
    }

    // seed: частицы «уже летят», чтобы пар появлялся не из пустоты
    spawn(seed) {
      const origin = this.emitter();
      this.parts.push({
        x: origin.x + (Math.random() - 0.5) * 10,
        y: origin.y + (Math.random() - 0.5) * 6,
        vy: 34 + Math.random() * 30,
        vx: (Math.random() - 0.5) * 14 + 6,
        wind: 0.4 + Math.random() * 0.8,
        freq: 0.9 + Math.random() * 1.1,
        phase: Math.random() * 6.28,
        age: seed ? Math.random() * 3.5 : 0,
        life: 4 + Math.random() * 2.2,
        size: 14 + Math.random() * 14
      });
    }

    frame(now) {
      if (!this.running) return;
      const dt = Math.min((now - this.last) / 1000, 0.05) || 0.016;
      this.last = now;
      const ctx = this.ctx;
      ctx.clearRect(0, 0, this.w, this.h);
      ctx.globalCompositeOperation = 'lighter';
      for (let i = this.parts.length - 1; i >= 0; i -= 1) {
        const p = this.parts[i];
        p.age += dt;
        const k = p.age / p.life;
        if (k >= 1) {
          this.parts.splice(i, 1);
          continue;
        }
        const spread = 10 + k * k * 70;
        const x = p.x + p.vx * p.age * k + Math.sin(p.age * p.freq + p.phase) * spread + p.wind * k * k * 60;
        const y = p.y - p.vy * p.age;
        const size = p.size * (1 + k * 2.8);
        ctx.globalAlpha = Math.min(k / 0.1, 1) * Math.pow(1 - k, 1.25) * 0.8;
        ctx.drawImage(this.sprite, x - size / 2, y - size / 2, size, size);
      }
      ctx.globalAlpha = 1;
      if (this.parts.length < this.max && Math.random() < dt * 16) this.spawn(false);
      this.raf = requestAnimationFrame(this.frame);
    }
  }

  window.TeaSteam = TeaSteam;
})();
