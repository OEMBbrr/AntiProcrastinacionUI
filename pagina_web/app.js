class ZenSoundEngine {
    constructor() {
        this.ready = false;
        this.ctxStarted = false;
        this.lastWind = 0;
        this.cooldown = 2400;
        this.hasTone = typeof window.Tone !== 'undefined';
        this._ambOn = false;
    }

    async _start() {
        if (!this.hasTone) return false;
        if (!this.ctxStarted) {
            this.ctxStarted = true;
            try { await Tone.start(); } catch (e) {}
        }
        return this._init();
    }

    _init() {
        if (!this.hasTone || this.ready) return this.ready;
        try {
            // Bus maestro: empuje de ganancia hacia -6 dBFS + limitador de seguridad
            this.master = new Tone.Gain(1.5);
            this.bus = new Tone.Limiter(-1);
            this.master.connect(this.bus);
            this.bus.toDestination();

            // Reverberacion espacial compartida (IR generada por Tone)
            const revOut = new Tone.Gain(0.9).connect(this.master);
            this.rev = new Tone.Reverb({ decay: 4.2, preDelay: 0.04 });
            this.rev.connect(revOut);

            // GOTA PROFUNDA: membrana estilo 808, barrida de ~7 kHz hasta A1
            this.dropMembrane = new Tone.MembraneSynth({
                pitchDecay: 0.08,
                octaves: 7,
                oscillator: { type: 'sine' },
                envelope: { attack: 0.001, decay: 0.9, sustain: 0.01, release: 1.6 },
                volume: -4
            }).connect(this.master);
            this._send(this.dropMembrane, 0.5);

            // Cuerpo de agua: rafaga grave filtrada, sin siseo
            this.splashNoise = new Tone.NoiseSynth({
                noise: { type: 'brown' },
                envelope: { attack: 0.004, decay: 0.42, sustain: 0 },
                volume: -10
            });
            this.splashFilter = new Tone.Filter({ frequency: 240, type: 'lowpass', rolloff: -24 });
            this.splashNoise.connect(this.splashFilter);
            this.splashFilter.connect(this.master);
            this._send(this.splashFilter, 0.45);

            // VIENTO ZEN: ruido marron continuo cuyo filtro respira
            this.windSrc = new Tone.Noise({ type: 'brown', volume: -18 });
            this.windFilter = new Tone.Filter({ frequency: 130, type: 'lowpass', rolloff: -24 });
            this.windGain = new Tone.Gain(0);
            this.windSrc.connect(this.windFilter);
            this.windFilter.connect(this.windGain);
            this.windGain.connect(this.master);
            this._send(this.windGain, 0.55);
            this.windSrc.start();

            // CUENCO TIBIO: acorde abierto de senos puros con colas largas
            this.bowlSynth = new Tone.PolySynth(Tone.Synth, {
                oscillator: { type: 'sine' },
                envelope: { attack: 0.05, decay: 3.6, sustain: 0.03, release: 4.5 },
                volume: -7
            }).connect(this.master);
            this._send(this.bowlSynth, 0.65);

            // TOQUE GRAVE: golpe corto sin metalicidad
            this.tickSynth = new Tone.MembraneSynth({
                pitchDecay: 0.02,
                octaves: 3,
                envelope: { attack: 0.001, decay: 0.16, sustain: 0, release: 0.25 },
                volume: -8
            }).connect(this.master);
            this._send(this.tickSynth, 0.2);

            // CHISPA DE LA GOTA: unico destello agudo permitido en la pagina
            this.dropSpark = new Tone.PolySynth(Tone.Synth, {
                oscillator: { type: 'sine' },
                envelope: { attack: 0.001, decay: 0.3, sustain: 0 },
                volume: -14
            }).connect(this.master);
            this._send(this.dropSpark, 0.55);

            // ECOS DE POZO: dings que descienden, muy tenues, solo textura
            this.dropEcho = new Tone.PolySynth(Tone.Synth, {
                oscillator: { type: 'sine' },
                envelope: { attack: 0.002, decay: 1.1, sustain: 0 },
                volume: -23
            }).connect(this.master);
            this._send(this.dropEcho, 0.7);

            // AMBIENTE: colchon de ruido rosa muy suave que respira siempre
            this.ambNoise = new Tone.Noise({ type: 'pink', volume: -26 });
            this.ambFilter = new Tone.Filter({ frequency: 480, type: 'lowpass', rolloff: -24 });
            this.ambGain = new Tone.Gain(0).connect(this.bus);
            this.ambLfo = new Tone.LFO({ frequency: 0.05, min: 0.35, max: 0.9 }).start();
            this.ambLfo.connect(this.ambGain.gain);
            this.ambNoise.connect(this.ambFilter);
            this.ambFilter.connect(this.ambGain);
            // el ambiente no arranca aqui: se enciende al terminar la intro

            this.ready = true;
        } catch (e) {
            this._initError = (e && e.message) || 'error desconocido';
            this.ready = false;
        }
        return this.ready;
    }

    _send(node, amount) {
        try {
            const g = new Tone.Gain(amount).connect(this.rev);
            node.connect(g);
        } catch (e) {}
    }

    wind() {
        const now = Date.now();
        if (now - this.lastWind < this.cooldown || !this.ready) return;
        this.lastWind = now;
        const t = Tone.now();
        try {
            this.windGain.gain.cancelScheduledValues(t);
            this.windGain.gain.setValueAtTime(0, t);
            this.windGain.gain.linearRampToValueAtTime(1, t + 0.9);
            this.windGain.gain.linearRampToValueAtTime(0.35, t + 1.8);
            this.windGain.gain.linearRampToValueAtTime(0, t + 2.7);
            const f = this.windFilter.frequency;
            f.cancelScheduledValues(t);
            f.setValueAtTime(115, t);
            f.exponentialRampToValueAtTime(330, t + 1.1);
            f.exponentialRampToValueAtTime(90, t + 2.6);
        } catch (e) {}
    }

    drop() {
        const play = () => {
            if (!this.ready) return;
            const t = Tone.now();
            try {
                this.dropSpark.triggerAttackRelease('E5', '16n', t, 0.7);
                this.dropMembrane.triggerAttackRelease('A1', '4n', t + 0.03);
                this.splashNoise.triggerAttackRelease(0.4, t + 0.035);
            } catch (e) {}
            // ecos tipo pozo: cada ding mas grave y mas tenue que el anterior
            [['D5', 0.36, 0.45], ['A4', 0.72, 0.32], ['D4', 1.08, 0.22], ['G3', 1.44, 0.14]].forEach(([n, d, v]) => {
                try { this.dropEcho.triggerAttackRelease(n, '8n', t + d, v); } catch (e) {}
            });
        };
        if (this.ready) { play(); return; }
        // el motor aun se inicializa (telefonos lentos): sonar en cuanto este listo
        this._start().then(play);
    }

    bowl() {
        if (!this.ready) return;
        const t = Tone.now();
        try {
            ['G3', 'D4', 'A4'].forEach((n, i) => {
                this.bowlSynth.triggerAttackRelease(n, 3, t + i * 0.014);
            });
        } catch (e) {}
    }

    tick() {
        if (!this.ready) return;
        try {
            const t = Tone.now();
            this.tickSynth.triggerAttackRelease('E1', '16n', t);
        } catch (e) {}
    }

    hover() {
        if (!this.ready) return;
        const now = Date.now();
        if (now - (this._lastHover || 0) < 350) return;
        this._lastHover = now;
        // viento zen profundo y largo; su cooldown propio evita saturar
        this.wind();
    }

    ambient() {
        this._start().then(ok => {
            if (!ok || !this.ambNoise) return;
            try {
                if (!this._ambOn) {
                    this._ambOn = true;
                    this.ambNoise.start();
                }
            } catch (e) {}
        });
    }
}

const zenSound = new ZenSoundEngine();
window.zenSound = zenSound;
(function initTheme() {
    const htmlEl = document.documentElement;
    const useEl = document.querySelector('#theme-icon use');
    function applyTheme(mode) {
        if (mode === 'dark') htmlEl.setAttribute('data-theme', 'dark');
        else htmlEl.removeAttribute('data-theme');
        if (useEl) useEl.setAttribute('href', mode === 'dark' ? '#i-sun' : '#i-moon');
    }
    let saved = null;
    try { saved = localStorage.getItem('theme'); } catch (e) {}
    applyTheme(saved === 'dark' ? 'dark' : 'light');
    const btn = document.getElementById('theme-toggle-btn');
    if (btn) {
        btn.addEventListener('click', () => {
            const next = htmlEl.getAttribute('data-theme') === 'dark' ? 'light' : 'dark';
            applyTheme(next);
            try { localStorage.setItem('theme', next); } catch (e) {}
            zenSound.bowl();
        });
    }
})();

(function initHoverSfx() {
    const sel = '.btn, .btn-nav, .btn-cancel';
    document.querySelectorAll(sel).forEach(el => {
        let last = 0;
        el.addEventListener('mouseenter', () => {
            const t = Date.now();
            if (t - last < 400) return;
            last = t;
            zenSound.hover();
        });
    });
})();

(function initIntro() {
    const intro = document.getElementById('zen-intro');
    if (!intro) {
        document.documentElement.classList.add('no-intro', 'intro-done');
        return;
    }
    document.documentElement.classList.add('intro-locked');
    const vv = window.visualViewport;
    if (vv) {
        const syncVV = () => {
            const root = document.documentElement.style;
            root.setProperty('--vv-x', vv.offsetLeft + 'px');
            root.setProperty('--vv-y', vv.offsetTop + 'px');
            root.setProperty('--vv-w', vv.width + 'px');
            root.setProperty('--vv-h', vv.height + 'px');
        };
        syncVV();
        vv.addEventListener('resize', syncVV);
        vv.addEventListener('scroll', syncVV);
    }
    let started = false;
    let finished = false;
    const finish = () => {
        if (finished) return;
        finished = true;
        document.documentElement.classList.remove('intro-locked');
        intro.classList.add('is-leaving');
        document.documentElement.classList.add('intro-done');
        window.dispatchEvent(new CustomEvent('zen:intro-finished'));
        setTimeout(() => {
            intro.remove();
            zenSound.wind();
            zenSound.ambient();
        }, 900);
    };
    const begin = () => {
        if (started || finished) return;
        started = true;
        zenSound._start();
        intro.classList.remove('is-waiting');
        setTimeout(() => { if (!finished) zenSound.drop(); }, 1560);
        setTimeout(finish, 6000);
    };
    intro.addEventListener('pointerdown', begin);
    document.addEventListener('keydown', e => {
        if ((e.key === 'Enter' || e.key === ' ') && !started && !finished) {
            e.preventDefault();
            begin();
        }
    });
    const skip = document.getElementById('btn-skip-intro');
    if (skip) skip.addEventListener('click', e => {
        e.stopPropagation();
        finish();
    });
    try {
        if (new URLSearchParams(location.search).has('nointro')) {
            intro.remove();
            document.documentElement.classList.add('no-intro', 'intro-done');
            window.dispatchEvent(new CustomEvent('zen:intro-finished'));
        }
    } catch (e) {}
})();

(function initZenHubDemo() {
    const screen = document.getElementById('zh-screen');
    if (!screen) return;

    const $ = id => document.getElementById(id);
    const els = {
        launcher: $('zh-launcher'),
        lock: $('zh-lock'),
        done: $('zh-done'),
        modal: $('zh-modal-tregua'),
        cursor: $('zh-cursor'),
        timer: $('zh-timer'),
        grayRow: $('zh-gray-row'),
        minBox: $('zh-min-box'),
        minVal: $('zh-min-val'),
        iniciar: $('zh-btn-iniciar'),
        treguaBtn: $('zh-btn-tregua'),
        pill: $('zh-tregua-pill'),
        math: $('zh-math'),
        solving: $('zh-solving'),
        checkOk: $('zh-check-ok'),
        choice: $('zh-challenge-choice'),
        mathBox: $('zh-challenge-math'),
        fraseBox: $('zh-challenge-frase'),
        optMath: $('zh-opt-math'),
        optFrase: $('zh-opt-frase'),
        fraseText: $('zh-frase-text'),
        lockQuote: $('zh-lock-quote'),
        lockNotes: $('zh-lock-notes'),
        finSesion: $('zh-btn-finalizar-sesion'),
        notasView: $('zh-notas'),
        notasTitle: $('zh-notas-title'),
        notasBack: $('zh-notas-back'),
        pop: $('demo-pop')
    };

    // caption publicitario flotante junto al teléfono
    async function showPop(txt, ms, tk) {
        const c = els.pop;
        if (!c) return;
        c.innerHTML = txt;
        c.classList.add('is-on');
        await sleep(ms);
        if (alive(tk)) c.classList.remove('is-on');
    }
    const stateEl = document.getElementById('demo-state');
    const replayBtn = document.getElementById('btn-demo-replay');

    function setState(txt) {
        if (stateEl) stateEl.textContent = txt;
    }

    let runToken = 0;
    let hovered = false;
    let inView = true;

    const wrap = screen.closest('.phone-mockup') || screen;
    wrap.addEventListener('mouseenter', () => hovered = true);
    wrap.addEventListener('mouseleave', () => hovered = false);
    if ('IntersectionObserver' in window) {
        new IntersectionObserver(en => inView = en[0].isIntersecting, { threshold: 0.15 }).observe(screen);
    }

    const sleep = ms => new Promise(r => setTimeout(r, ms));
    const alive = t => t === runToken;

    async function gate(t) {
        while ((hovered || !inView || document.hidden)) {
            if (!alive(t)) return false;
            setState('Demo en pausa — retira el cursor para continuar');
            await sleep(240);
        }
        return true;
    }

    function centerOf(el) {
        const r = el.getBoundingClientRect();
        const s = screen.getBoundingClientRect();
        return {
            x: r.left + r.width / 2 - s.left,
            y: r.top + r.height / 2 - s.top
        };
    }

    async function moveTo(el, ms) {
        const p = centerOf(el);
        els.cursor.style.transform = 'translate(' + (p.x - 12) + 'px, ' + (p.y - 12) + 'px)';
        els.cursor.classList.add('is-visible');
        await sleep(Math.max(ms || 0, 600) + 80);
    }

    async function tap(el, label) {
        el.classList.add('pressed');
        els.cursor.classList.add('tapping');
        if (!demoMuted) zenSound.tick();
        setTimeout(() => {
            el.classList.remove('pressed');
            els.cursor.classList.remove('tapping');
        }, 200);
        if (label) setState(label);
        await sleep(300);
    }

    const fmt = s => String(Math.floor(s / 60)).padStart(2, '0') + ':' + String(s % 60).padStart(2, '0');

    // Cuenta regresiva realista: los segundos bajan de a uno, los minutos
    // ruedan solos al llegar :00. Arranca en tiempo real y acelera de forma
    // progresiva hasta un giro veloz; el tramo final vuelve a desacelerar.
    async function countdown(from, to, t, base) {
        base = base || 0;
        let s = from;
        while (s > to) {
            if (!alive(t)) return false;
            els.timer.textContent = fmt(s);
            const done = base + (from - s);
            let d;
            if (done < 4) {
                // arranque: 1 segundo real por segundo
                d = 950;
                if (!demoMuted) zenSound.tick();
            } else {
                // aceleración exponencial hasta el piso del bucle
                d = Math.max(8, 380 * Math.pow(0.92, done - 4));
            }
            await sleep(d);
            s--;
        }
        els.timer.textContent = fmt(to);
        return true;
    }

    const rnd = () => Math.floor(Math.random() * 89) + 10;
    // la primera pasada del demo suena; las siguientes van en silencio
    let demoAudioArmed = true;
    let demoMuted = false;
    // frases reales que rota el lock de la app
    const QUOTES = [
        '&#127756; Apuesta por tu palabra contigo mismo hoy y tu yo del futuro te lo agradecer&aacute;.',
        'Hoy, entre el trabajo hecho con calma y cinco minutos que se vuelven cincuenta, elige el trabajo hecho con calma.',
        '&#127919; La diferencia est&aacute; en elegir una promesa cumplida en lugar del drama de la &uacute;ltima hora.'
    ];

    function setMin(v) {
        els.minVal.textContent = v;
        els.iniciar.textContent = 'Iniciar \u25B6 ' + v + ' min';
    }

    function resetScene() {
        els.lock.classList.add('is-off');
        els.done.classList.add('is-off');
        els.notasView.classList.add('is-off');
        els.launcher.classList.remove('is-off');
        els.launcher.scrollTop = 0;
        els.modal.classList.remove('is-open');
        els.choice.classList.remove('hidden');
        els.mathBox.classList.add('hidden');
        els.fraseBox.classList.add('hidden');
        els.pill.classList.remove('is-on');
        els.checkOk.classList.remove('is-on');
        els.solving.style.display = '';
        els.solving.textContent = 'Resolviendo';
        els.grayRow.classList.remove('zh-toggle-on');
        screen.classList.remove('is-gray');
        els.lockNotes.classList.remove('is-spot');
        if (els.pop) els.pop.classList.remove('is-on');
        setMin(25);
        els.timer.textContent = '25:00';
        els.lockQuote.innerHTML = QUOTES[0];
        els.lockNotes.textContent = 'Mis Notas (Anotar idea o pendiente)';
        els.lockNotes.classList.remove('is-typing');
    }

    async function typeNotes(txt, t) {
        els.lockNotes.textContent = '';
        els.lockNotes.classList.add('is-typing');
        for (const ch of txt) {
            if (!alive(t)) return;
            els.lockNotes.textContent += ch;
            await sleep(46);
        }
        await sleep(500);
        els.lockNotes.classList.remove('is-typing');
    }

    function glide(el, to, ms) {
        return new Promise(res => {
            const from = el.scrollTop;
            const d = to - from;
            const t0 = performance.now();
            (function step(now) {
                const k = Math.min(1, (now - t0) / ms);
                const e = k < 0.5 ? 2 * k * k : 1 - Math.pow(-2 * k + 2, 2) / 2;
                el.scrollTop = Math.round(from + d * e);
                if (k < 1) requestAnimationFrame(step); else res();
            })(performance.now());
        });
    }

    async function fullCycle(t) {
        // solo la primera pasada del demo lleva audio; el bucle y las repeticiones van mudos
        demoMuted = !demoAudioArmed;
        demoAudioArmed = false;
        resetScene();
        setState('Panel de modos — vista real de la app');
        await sleep(1700);
        if (!alive(t) || !(await gate(t))) return;

        await moveTo(els.grayRow, 460);
        await tap(els.grayRow, 'Activando escala de grises…');
        els.grayRow.classList.add('zh-toggle-on');
        screen.classList.add('is-gray');
        await sleep(950);
        if (!alive(t) || !(await gate(t))) return;

        // stepper real: cada toque suma +1 minuto
        await moveTo(els.minBox, 430);
        await tap(els.minBox, 'Ajustando duración…');
        setMin(26);
        await sleep(430);
        if (!alive(t)) return;
        await tap(els.minBox, '');
        setMin(27);
        await sleep(700);
        if (!alive(t) || !(await gate(t))) return;

        await moveTo(els.iniciar, 480);
        await tap(els.iniciar, 'Iniciando enfoque…');
        els.launcher.classList.add('is-off');
        els.lock.classList.remove('is-off');
        els.lockQuote.innerHTML = QUOTES[Math.floor(Math.random() * QUOTES.length)];
        els.timer.textContent = fmt(27 * 60);
        setState('Modo Enfoque activo');
        if (!demoMuted) zenSound.wind();
        await sleep(600);
        if (!alive(t)) return;

        // arranque en tiempo real: 4 segundos reales que se ven ticar
        if (!await countdown(27 * 60, 27 * 60 - 4, t)) return;
        if (!alive(t) || !(await gate(t))) return;

        // anota una idea en Mis Notas, como en el lock real
        await moveTo(els.lockNotes, 480);
        await tap(els.lockNotes, 'Anotando una idea…');
        els.lockNotes.classList.add('is-spot');
        showPop('&#9997;&#65039; Anota ideas sin salir del bloqueo', 3400, t);
        await typeNotes('Idea: retomar el curso de inglés', t);
        els.lockNotes.classList.remove('is-spot');
        if (!alive(t) || !(await gate(t))) return;

        await moveTo(els.treguaBtn, 520);
        await tap(els.treguaBtn, 'Pidiendo tregua…');
        const usaMath = Math.random() < 0.5;
        els.choice.classList.remove('hidden');
        els.mathBox.classList.add('hidden');
        els.fraseBox.classList.add('hidden');
        els.modal.classList.add('is-open');
        await sleep(1500);
        if (!alive(t)) return;

        if (usaMath) {
            await moveTo(els.optMath, 450);
            await tap(els.optMath, 'Desafío matemático elegido');
            els.choice.classList.add('hidden');
            els.mathBox.classList.remove('hidden');
            const a = 34 + Math.floor(Math.random() * 30);
            const b = 12 + Math.floor(Math.random() * 20);
            els.math.innerHTML = a + ' &times; ' + b;
            els.solving.textContent = 'Resolviendo';
        } else {
            await moveTo(els.optFrase, 450);
            await tap(els.optFrase, 'Frase de enfoque elegida');
            els.choice.classList.add('hidden');
            els.fraseBox.classList.remove('hidden');
            els.solving.textContent = 'Escribiendo';
            await moveTo(els.fraseText, 420);
            if (!alive(t)) return;
        }
        els.checkOk.classList.remove('is-on');
        els.solving.style.display = '';
        await sleep(1900);
        if (!alive(t)) return;
        els.solving.style.display = 'none';
        els.checkOk.classList.add('is-on');
        showPop('&#129504; Gana tu tregua con un reto', 2400, t);
        await sleep(900);
        els.modal.classList.remove('is-open');
        els.pill.classList.add('is-on');
        setState('Tregua concedida · sigue el enfoque');
        await sleep(800);
        if (!alive(t) || !(await gate(t))) return;

        // aceleración progresiva y cierre lento hasta 00:00 (continúa desde 26:56)
        if (!await countdown(27 * 60 - 4, 0, t, 4)) return;
        els.timer.textContent = '00:00';
        els.pill.classList.remove('is-on');
        els.lock.classList.add('is-off');
        els.done.classList.remove('is-off');
        setState('¡Tiempo completado!');
        showPop('&#127881; &#161;Cumpliste tu promesa!', 3000, t);
        await sleep(1600);
        if (!alive(t) || !(await gate(t))) return;

        await moveTo(els.finSesion, 480);
        await tap(els.finSesion, 'Finalizando sesión de enfoque…');
        els.done.classList.add('is-off');
        els.launcher.classList.remove('is-off');
        await sleep(750);
        els.grayRow.classList.remove('zh-toggle-on');
        screen.classList.remove('is-gray');
        if (!alive(t) || !(await gate(t))) return;

        // tour final por el fondo real del panel
        setState('Notas y favoritos del panel');
        await glide(els.launcher, els.launcher.scrollHeight - els.launcher.clientHeight, 2400);
        await sleep(1200);
        if (!alive(t)) return;
        await glide(els.launcher, Math.max(0, els.notasTitle.offsetTop - 34), 1100);
        await sleep(600);
        if (!alive(t) || !(await gate(t))) return;

        // abre la pestaña Notas como en la app real
        await moveTo(els.notasTitle, 430);
        await tap(els.notasTitle, 'Abriendo Notas…');
        els.launcher.classList.add('is-off');
        els.notasView.classList.remove('is-off');
        setState('Pestaña Notas — sincronizadas con la extensión');
        await sleep(2400);
        if (!alive(t)) return;
        await moveTo(els.notasBack, 430);
        await tap(els.notasBack, 'De vuelta al panel…');
        els.notasView.classList.add('is-off');
        els.launcher.classList.remove('is-off');
        await sleep(600);
        if (!alive(t)) return;
        await glide(els.launcher, 0, 1700);
        await sleep(350);
        els.cursor.classList.remove('is-visible');
    }

    async function runner(my) {
        while (alive(my)) {
            try {
                await fullCycle(my);
            } catch (e) {
                if (String(e) !== 'stale') console.error(e);
                return;
            }
            await sleep(500);
        }
    }

    function start() {
        runToken++;
        els.cursor.classList.remove('is-visible');
        runner(runToken);
    }

    if (replayBtn) replayBtn.addEventListener('click', start);
    // el demo arranca 1.5 s después de que la intro termina (o de inmediato si no hay intro)
    const armStart = () => setTimeout(start, 1500);
    if (document.documentElement.classList.contains('intro-done')) {
        armStart();
        zenSound.ambient();
    } else {
        window.addEventListener('zen:intro-finished', armStart, { once: true });
    }
})();

(function initSandbox() {
    const phraseEl = document.getElementById('sample-phrase');
    const inputEl = document.getElementById('typing-input');
    const fillEl = document.getElementById('typing-progress');
    const statusEl = document.getElementById('match-status');
    const wordsEl = document.getElementById('word-count');
    if (!phraseEl || !inputEl) return;

    const required = phraseEl.textContent.trim().replace(/\s+/g, ' ');
    const totalWords = required.split(' ').length;

    const icons = {
        wait: '#i-keyboard',
        typing: '#i-pencil',
        error: '#i-alert',
        perfect: '#i-check-circle'
    };

    function setStatus(kind, text) {
        const cls = kind === 'perfect' ? ' state-perfect'
            : kind === 'error' ? ' state-error'
            : kind === 'typing' ? ' state-typing' : '';
        statusEl.className = 'match-status' + cls;
        statusEl.innerHTML = '<svg class="icon"><use href="' + icons[kind] + '"/></svg> ' + text;
    }

    setStatus('wait', 'Esperando escritura...');
    wordsEl.textContent = '0 / ' + totalWords + ' palabras';

    [inputEl, phraseEl].forEach(el => {
        ['paste', 'copy', 'cut'].forEach(ev => el.addEventListener(ev, e => e.preventDefault()));
        el.addEventListener('contextmenu', e => e.preventDefault());
    });

    inputEl.addEventListener('input', () => {
        const userText = inputEl.value.replace(/\s+/g, ' ');
        let matchLen = 0;
        for (let i = 0; i < userText.length; i++) {
            if (userText[i] === required[i]) matchLen++;
            else break;
        }
        const pct = Math.min(100, Math.floor((userText.length / required.length) * 100));
        fillEl.style.width = pct + '%';

        const words = userText.trim().length ? userText.trim().split(' ').filter(w => w.length > 0).length : 0;
        wordsEl.textContent = words + ' / ' + totalWords + ' palabras';

        if (!userText.length) setStatus('wait', 'Esperando escritura...');
        else if (userText === required) setStatus('perfect', '¡Coincidencia perfecta! Autodisciplina demostrada.');
        else if (matchLen === userText.length && userText.length < required.length) setStatus('typing', 'Escribiendo correctamente...');
        else setStatus('error', 'Hay un error en el texto. Revisa el último carácter.');
    });
})();

(function initEcoStatus() {
    const el = document.getElementById('eco-status');
    if (!el) return;
    const seq = ['hace 2 s', 'hace 5 s', 'hace 9 s', 'hace 14 s'];
    let i = 0;
    setInterval(() => {
        i = (i + 1) % seq.length;
        el.textContent = 'Sincronizado ' + seq[i];
    }, 3000);
})();

(function initIosModal() {
    const overlay = document.getElementById('ios-guide-modal');
    if (!overlay) return;
    const openers = [
        document.getElementById('btn-open-ios-modal'),
        document.getElementById('btn-open-ios-modal-2')
    ].filter(Boolean);
    const closer = document.getElementById('btn-close-ios-modal');

    function open() {
        overlay.classList.add('is-open');
        document.body.style.overflow = 'hidden';
        zenSound.wind();
    }
    function close() {
        overlay.classList.remove('is-open');
        document.body.style.overflow = '';
    }

    openers.forEach(b => b.addEventListener('click', open));
    if (closer) closer.addEventListener('click', close);
    overlay.addEventListener('click', e => {
        if (e.target === overlay) close();
    });
    document.addEventListener('keydown', e => {
        if (e.key === 'Escape') close();
    });
})();

(function initRevealOnScroll() {
    const items = document.querySelectorAll('.reveal-on-scroll');
    if (!items.length) return;
    if (!('IntersectionObserver' in window)) {
        items.forEach(el => el.classList.add('is-visible'));
        return;
    }
    const io = new IntersectionObserver(entries => {
        entries.forEach(entry => {
            if (entry.isIntersecting) {
                entry.target.classList.add('is-visible');
                io.unobserve(entry.target);
            }
        });
    }, { threshold: 0.12 });
    items.forEach(el => io.observe(el));
})();
