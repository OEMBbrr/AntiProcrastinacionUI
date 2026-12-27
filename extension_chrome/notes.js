// Superficie visible para errores inesperados (antes morían en silencio)
window.addEventListener('error', (ev) => {
    try {
        const el = document.getElementById('save-status');
        if (el) {
            el.innerHTML = 'Error: ' + String(ev.message || 'desconocido').slice(0, 120);
            el.className = 'save-status warn';
        }
    } catch (e) {}
});

document.addEventListener('DOMContentLoaded', () => {
    let currentFontSize = 15;
    let selectedCategory = 'general';
    let currentFilter = 'all';
    let notesCache = [];
    // Mapa noteId -> [fechas ISO ya enviadas al planificador] (dedupe local)
    let plannedMap = {};
    // fecha ISO -> Set(ids de cajones que EXISTEN en el planificador de ese día).
    // Permite detectar si un cajón fue BORRADO: la fecha deja de verse tachada.
    let plannerIdsCache = {};

    // ID DERIVABLE nota+fecha: compartido con Android. Si el cajón existe en el
    // planificador de esa fecha, la fecha se muestra "hecha" (verde tachada).
    function noteWidgetId(noteId, iso) { return 'note_' + noteId + '_' + iso; }

    function isNoteDateDone(note, iso) {
        const known = plannerIdsCache[iso];
        if (known) return known.has(noteWidgetId(note.id, iso));
        // sin datos del planificador: fallback al registro guardado
        const fechasRemotas = Array.isArray(note.plannedDates) ? note.plannedDates : [];
        return fechasRemotas.includes(iso) || (plannedMap[note.id] || []).includes(iso);
    }

    function refreshPlannerIds(notesList, cb) {
        const isos = new Set();
        notesList.forEach(n => {
            (Array.isArray(n.plannedDates) ? n.plannedDates : []).forEach(i => isos.add(i));
            (plannedMap[n.id] || []).forEach(i => isos.add(i));
        });
        const list = [...isos];
        if (!list.length) { plannerIdsCache = {}; cb(); return; }
        let pending = list.length;
        const result = {};
        list.forEach(iso => {
            chrome.runtime.sendMessage({ action: 'getDayPlanner', date: iso }, (res) => {
                const ids = new Set();
                ((res && res.blocks) || []).forEach(b => { if (b && b.id) ids.add(b.id); });
                result[iso] = ids;
                if (--pending === 0) { plannerIdsCache = result; cb(); }
            });
        });
    }

    // ================================================================
    // NOTAS → PLANIFICADOR: detección de fechas estilo iPhone.
    // Reconoce: hoy / mañana / pasado mañana, días de semana, fechas
    // escritas ("15 de agosto", "agosto 15"), numéricas (15/8, 15-8-26)
    // y horas ("a las 3", "3pm", "15:30", "de la tarde/noche").
    // ================================================================
    const MESES_ES = { enero:0, febrero:1, marzo:2, abril:3, mayo:4, junio:5, julio:6,
        agosto:7, septiembre:8, setiembre:8, octubre:9, noviembre:10, diciembre:11 };
    const DIAS_ES = { domingo:0, lunes:1, martes:2, miércoles:3, miercoles:3,
        jueves:4, viernes:5, sábado:6, sabado:6 };

    function pad2(n) { return String(n).padStart(2, '0'); }
    function fmtISO(d) { return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`; }

    function parseHoraEn(texto) {
        let m = texto.match(/a\s*las?\s+(\d{1,2})(?::(\d{2}))?(?:\s*(am|pm|hrs?))?(?:\s*de\s+la\s+(mañana|manana|tarde|noche))?/i);
        if (!m) m = texto.match(/\b(\d{1,2}):(\d{2})\b/);
        if (!m) m = texto.match(/\b(\d{1,2})\s*(am|pm)\b/i);
        if (!m) return '';
        let h = parseInt(m[1], 10);
        const min = (m[2] && /^\d{1,2}$/.test(m[2])) ? parseInt(m[2], 10) : 0;
        if (isNaN(h) || h > 23 || min > 59) return '';
        const sufRaw = ((m[3] || '') + ' ' + ((m[4] || ''))).toLowerCase() +
            ' ' + (texto.match(/de\s+la\s+(mañana|manana|tarde|noche)/i)?.[1] || '');
        const suf = sufRaw.trim();
        if ((suf.includes('pm') || suf.includes('tarde') || suf.includes('noche')) && h < 12) h += 12;
        if ((suf.includes('mañana') || suf.includes('manana')) && h === 12) h = 0;
        return `${pad2(h)}:${pad2(min)}`;
    }

    function extraerFrase(origen, idx, len) {
        const antes = origen.lastIndexOf('\n', idx);
        let fin = origen.indexOf('\n', idx + len);
        if (fin === -1) fin = Math.min(origen.length, idx + len + 160);
        return origen.slice(antes + 1, fin).trim().slice(0, 220);
    }

    function detectDatesInText(rawText) {
        const all = detectAllDatesInText(rawText);
        return all.length ? all[0] : null;
    }

    // Detecta TODAS las fechas del texto (no solapadas, por orden de aparición).
    // Devuelve [{index, length, iso, time, phrase}, ...]
    function detectAllDatesInText(rawText) {
        if (!rawText) return [];
        const texto = rawText.toLowerCase();
        const now = new Date();
        const candidates = []; // {index, length, mkDate}

        // 1) "15 de agosto [2026]" / "agosto 15"
        let r;
        const re1a = /\b(\d{1,2})\s+de\s+([a-záéíóúñ]+)(?:\s+(?:de\s+)?(\d{4}))?\b/g;
        while ((r = re1a.exec(texto)) !== null) {
            const dia = parseInt(r[1], 10), mesName = r[2];
            if (MESES_ES[mesName] !== undefined && dia >= 1 && dia <= 31) {
                const year = r[3] ? parseInt(r[3], 10) : null;
                candidates.push({ index: r.index, length: r[0].length, mkDate: () => {
                    const y = year !== null ? year : now.getFullYear();
                    return new Date(y, MESES_ES[mesName], dia, 12);
                } });
            }
        }
        const re1b = /\b([a-záéíóúñ]+)\s+(\d{1,2})\b/g;
        while ((r = re1b.exec(texto)) !== null) {
            const mesName = r[1], dia = parseInt(r[2], 10);
            if (MESES_ES[mesName] !== undefined && dia >= 1 && dia <= 31) {
                candidates.push({ index: r.index, length: r[0].length, mkDate: () =>
                    new Date(now.getFullYear(), MESES_ES[mesName], dia, 12) });
            }
        }
        // 2) numérica 15/8 o 15-8[-2026]
        const re2 = /\b(\d{1,2})[\/\-](\d{1,2})(?:[\/\-](\d{2,4}))?\b/g;
        while ((r = re2.exec(texto)) !== null) {
            const dia = parseInt(r[1], 10), mes = parseInt(r[2], 10) - 1;
            if (mes >= 0 && mes <= 11 && dia >= 1 && dia <= 31) {
                const yearStr = r[3]; // capturar ANTES: r cambia en cada iteración del bucle
                candidates.push({ index: r.index, length: r[0].length, mkDate: () => {
                    let y = yearStr ? parseInt(yearStr, 10) : now.getFullYear();
                    if (y < 100) y += 2000;
                    return new Date(y, mes, dia, 12);
                } });
            }
        }
        // 3) día de semana (próxima ocurrencia, hoy incluido)
        const re3 = /\b(lunes|martes|mi[eé]rcoles|jueves|viernes|s[aá]bado|domingo)\b/g;
        while ((r = re3.exec(texto)) !== null) {
            const target = DIAS_ES[r[1]];
            candidates.push({ index: r.index, length: r[0].length, mkDate: () => {
                const d = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 12);
                d.setDate(d.getDate() + (target - d.getDay() + 7) % 7);
                return d;
            } });
        }
        // 4) relativos ("pasado mañana" antes que "mañana")
        const re4 = /\bpasado\s+mañana\b|\bpasado\s+manana\b|\bmañana\b|\bmanana\b|\bhoy\b/g;
        while ((r = re4.exec(texto)) !== null) {
            const off = r[0].startsWith('pasado') ? 2 : (r[0].startsWith('hoy') ? 0 : 1);
            candidates.push({ index: r.index, length: r[0].length, mkDate: () => {
                const d = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 12);
                d.setDate(d.getDate() + off);
                return d;
            } });
        }

        // Ordenar por posición y descartar solapamientos (gana el que aparece primero)
        candidates.sort((a, b) => a.index - b.index || b.length - a.length);
        const picked = [];
        let lastEnd = -1;
        for (const c of candidates) {
            if (c.index < lastEnd) continue;
            picked.push(c);
            lastEnd = c.index + c.length;
        }

        return picked.map(c => {
            const fecha = c.mkDate(now);
            // Hora SOLO si aparece justo después de esta fecha (±60 chars)
            const ventana = texto.slice(c.index + c.length, c.index + c.length + 60);
            const hm = ventana.match(/\b([01]?\d|2[0-3]):([0-5]\d)\b/) || ventana.match(/\b([01]?\d|2[0-3])(:[0-5]\d)?\s*(am|pm)\b/);
            const hora = hm ? (hm[3] ? `${hm[1]}${hm[2] || ':00'} ${hm[3]}` : hm[0]) : '';
            const frase = extraerFrase(rawText, c.index, c.length);
            return { index: c.index, length: c.length, iso: fmtISO(fecha), time: hora, phrase: frase };
        });
    }

    function fechaBonita(iso) {
        try {
            const [y, mo, d] = iso.split('-').map(Number);
            return new Date(y, mo - 1, d, 12).toLocaleDateString('es', { weekday: 'short', day: 'numeric', month: 'short' });
        } catch (e) { return iso; }
    }

    // V24.1: clave canónica de categoría compartida con Android (tolera mayúsculas/acentos)
    function normalizeCategory(raw) {
        const key = String(raw || '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').trim();
        switch (key) {
            case 'tarea': return 'tarea';
            case 'idea': return 'idea';
            case 'reflexion': return 'reflexion';
            default: return 'general';
        }
    }

    // DOM Elements
    const btnFontSub = document.getElementById('btn-font-sub');
    const btnFontAdd = document.getElementById('btn-font-add');
    const fontSizeDisplay = document.getElementById('font-size-display');
    const userEmailText = document.getElementById('user-email-text');

    const catChips = document.querySelectorAll('.cat-chip');
    const noteTitleInput = document.getElementById('note-title-input');
    const noteTextInput = document.getElementById('note-text-input');
    const noteImgInput = document.getElementById('note-img-input');
    const noteImgPreview = document.getElementById('note-img-preview');
    const imgPreviewEl = document.getElementById('img-preview-el');
    const btnRemoveImg = document.getElementById('btn-remove-img');
    const btnSaveNote = document.getElementById('btn-save-note');

    const searchInput = document.getElementById('search-input');
    const filterChips = document.querySelectorAll('.filter-chip');
    const notesGrid = document.getElementById('notes-grid');

    // 1. Font Size Controller
    function updateFontSize(newSize) {
        currentFontSize = Math.max(12, Math.min(24, newSize));
        fontSizeDisplay.textContent = `${currentFontSize}px`;
        document.documentElement.style.setProperty('--dynamic-font-size', `${currentFontSize}px`);
        chrome.storage.local.set({ userFontSize: currentFontSize });
    }

    if (btnFontSub) btnFontSub.addEventListener('click', () => updateFontSize(currentFontSize - 1));
    if (btnFontAdd) btnFontAdd.addEventListener('click', () => updateFontSize(currentFontSize + 1));

    // Restore Font Size
    chrome.storage.local.get(['userFontSize', 'userEmail', 'syncKey', 'firebaseUid'], (res) => {
        if (res.userFontSize) updateFontSize(res.userFontSize);
        const email = res.userEmail || res.syncKey || res.firebaseUid || 'Cuenta Google Active';
        if (userEmailText) userEmailText.textContent = email;
    });

    // 2. Category Chips Selector
    catChips.forEach(chip => {
        chip.addEventListener('click', () => {
            catChips.forEach(c => c.classList.remove('active'));
            chip.classList.add('active');
            selectedCategory = chip.getAttribute('data-cat');
        });
    });

    // 3. Save Note
    const saveStatus = document.getElementById('save-status');

    function showSaveStatus(ok, text) {
        if (!saveStatus) return;
        saveStatus.innerHTML = text;
        saveStatus.className = 'save-status ' + (ok ? 'ok' : 'warn');
    }

    // Image Upload Logic
    if (noteImgInput) {
        noteImgInput.addEventListener('change', (e) => {
            const file = e.target.files[0];
            if (!file) return;
            const reader = new FileReader();
            reader.onload = (event) => {
                const img = new Image();
                img.onload = () => {
                    const canvas = document.createElement('canvas');
                    const MAX_WIDTH = 800;
                    let width = img.width;
                    let height = img.height;
                    
                    if (width > MAX_WIDTH) {
                        height = Math.round((height * MAX_WIDTH) / width);
                        width = MAX_WIDTH;
                    }
                    canvas.width = width;
                    canvas.height = height;
                    const ctx = canvas.getContext('2d');
                    ctx.drawImage(img, 0, 0, width, height);
                    const compressedBase64 = canvas.toDataURL('image/jpeg', 0.7);
                    
                    if (imgPreviewEl) imgPreviewEl.src = compressedBase64;
                    if (noteImgPreview) noteImgPreview.classList.remove('hidden');
                };
                img.src = event.target.result;
            };
            reader.readAsDataURL(file);
        });
    }

    if (btnRemoveImg) {
        btnRemoveImg.addEventListener('click', () => {
            if (imgPreviewEl) imgPreviewEl.src = '';
            if (noteImgPreview) noteImgPreview.classList.add('hidden');
            if (noteImgInput) noteImgInput.value = '';
        });
    }

    // V20: aplicar modo oscuro compartido a la interfaz del bloc de notas
    function applyTheme(dark) {
        document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
    }

    // V23: menú de perfil y ajustes (Mi Cuenta / Ajustes) con toggles sincronizados
    const btnProfileMenu = document.getElementById('btn-profile-menu');
    const profileDropdown = document.getElementById('profile-dropdown');
    const darkModeSwitch = document.getElementById('dark-mode-switch');
    const crossLockSwitch = document.getElementById('cross-lock-switch');

    if (btnProfileMenu && profileDropdown) {
        btnProfileMenu.addEventListener('click', (e) => {
            e.stopPropagation();
            profileDropdown.classList.toggle('hidden');
        });
    }

    document.addEventListener('click', (e) => {
        if (profileDropdown && !profileDropdown.classList.contains('hidden') && !e.target.closest('.profile-menu-wrap')) {
            profileDropdown.classList.add('hidden');
        }
    });

    document.querySelectorAll('.dropdown-item').forEach(item => {
        item.addEventListener('click', () => {
            const modal = document.getElementById(item.getAttribute('data-open-modal'));
            if (modal) modal.classList.remove('hidden');
            if (profileDropdown) profileDropdown.classList.add('hidden');
        });
    });

    document.querySelectorAll('[data-close-modal]').forEach(btn => {
        btn.addEventListener('click', () => {
            const modal = document.getElementById(btn.getAttribute('data-close-modal'));
            if (modal) modal.classList.add('hidden');
        });
    });

    document.querySelectorAll('.modal-overlay').forEach(overlay => {
        overlay.addEventListener('click', (e) => {
            if (e.target !== overlay) return;
            // El editor NO se cierra con clic fuera: evitar perder ediciones.
            if (overlay.id === 'note-editor-modal') return;
            overlay.classList.add('hidden');
        });
    });

    if (darkModeSwitch) {
        darkModeSwitch.addEventListener('change', () => {
            const value = darkModeSwitch.checked;
            chrome.storage.local.set({ darkModeEnabled: value });
            chrome.runtime.sendMessage({ action: 'setSetting', setting: 'darkMode', value });
            applyTheme(value);
        });
    }

    if (crossLockSwitch) {
        crossLockSwitch.addEventListener('change', () => {
            const value = crossLockSwitch.checked;
            chrome.storage.local.set({ crossDeviceLockEnabled: value });
            chrome.runtime.sendMessage({ action: 'setSetting', setting: 'crossDeviceLock', value });
        });
    }

    const btnGoogleLogin = document.getElementById('btn-google-login');
    if (btnGoogleLogin) {
        btnGoogleLogin.addEventListener('click', () => {
            chrome.tabs.create({ url: chrome.runtime.getURL('login.html') });
        });
    }

    // Escuchar el resultado real de la sincronización en la nube y la configuración
    chrome.runtime.onMessage.addListener((request) => {
        if (request && request.action === 'noteCloudStatus') {
            const msg = request.ok
                ? '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="vertical-align: middle;"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"></path><polyline points="22 4 12 14.01 9 11.01"></polyline></svg> Nota guardada y sincronizada en la nube'
                : '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="vertical-align: middle;"><path d="M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"></path><line x1="12" y1="9" x2="12" y2="13"></line><line x1="12" y1="17" x2="12.01" y2="17"></line></svg> Nota guardada localmente (sin sincronizar): ' + (request.error || '');
            showSaveStatus(request.ok, msg);
        } else if (request && request.action === 'settingsChanged' && request.settings) {
            if (darkModeSwitch) darkModeSwitch.checked = !!request.settings.darkModeEnabled;
            if (crossLockSwitch) crossLockSwitch.checked = !!request.settings.crossDeviceLockEnabled;
            applyTheme(!!request.settings.darkModeEnabled);
        } else if (request && request.action === 'syncWhisper' && request.scope === 'notes') {
            fetchAndRenderNotes();
        }
    });

    if (btnSaveNote && noteTextInput) {
        btnSaveNote.addEventListener('click', () => {
            const content = noteTextInput.value.trim();
            const title = noteTitleInput ? noteTitleInput.value.trim() : '';
            const imgData = imgPreviewEl ? imgPreviewEl.src : '';
            const image = (imgData && imgData.startsWith('data:image')) ? imgData : null;

            if (!content && !title && !image) return;

            btnSaveNote.disabled = true;
            btnSaveNote.textContent = 'Guardando...';
            showSaveStatus(null, 'Guardando nota...');

            chrome.runtime.sendMessage({
                action: 'addNote',
                title: title,
                content: content,
                image: image,
                category: selectedCategory
            }, (res) => {
                btnSaveNote.disabled = false;
                btnSaveNote.textContent = 'Guardar';
                if (res && res.success) {
                    noteTextInput.value = '';
                    if (noteTitleInput) noteTitleInput.value = '';
                    if (btnRemoveImg) btnRemoveImg.click();
                    fetchAndRenderNotes();
                    showSaveStatus(false, '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="vertical-align: middle;"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"></path><polyline points="22 4 12 14.01 9 11.01"></polyline></svg> Nota guardada localmente. Sincronizando...');
                } else {
                    showSaveStatus(false, '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="vertical-align: middle;"><path d="M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"></path><line x1="12" y1="9" x2="12" y2="13"></line><line x1="12" y1="17" x2="12.01" y2="17"></line></svg> No se pudo guardar la nota. Revisa la extensión.');
                }
            });
        });
    }

    // 4. Search and Filters
    if (searchInput) {
        searchInput.addEventListener('input', () => renderNotesGrid());
    }

    filterChips.forEach(chip => {
        chip.addEventListener('click', () => {
            filterChips.forEach(c => c.classList.remove('active'));
            chip.classList.add('active');
            currentFilter = chip.getAttribute('data-filter');
            renderNotesGrid();
        });
    });

    const btnNavCalendar = document.getElementById('btn-nav-calendar');
    if (btnNavCalendar) {
        btnNavCalendar.addEventListener('click', () => {
            window.location.href = 'calendar.html';
        });
    }

    // 4.5 Ayuda de Notas
    const btnNotesHelp = document.getElementById('btn-notes-help');
    const notesHelpOverlay = document.getElementById('notes-help-overlay');
    if (btnNotesHelp && notesHelpOverlay) {
        btnNotesHelp.addEventListener('click', () => notesHelpOverlay.classList.remove('hidden'));
        document.getElementById('btn-notes-help-close')?.addEventListener('click', () => notesHelpOverlay.classList.add('hidden'));
        notesHelpOverlay.addEventListener('click', (e) => {
            if (e.target === notesHelpOverlay) notesHelpOverlay.classList.add('hidden');
        });
    }

    // 5. Fetch & Render Notes
    let lastNotesJson = '';
    let lastPlannerKey = '';
    function fetchAndRenderNotes() {
        if (!notesGrid) return;
        // No interrumpir mientras el usuario está redactando una nota
        if ((noteTextInput && document.activeElement === noteTextInput) ||
            (noteTitleInput && document.activeElement === noteTitleInput)) {
            return;
        }
        chrome.storage.local.get(['notePlannedMap'], (pr) => {
            plannedMap = (pr && pr.notePlannedMap) || {};
            renderWithNotes();
        });
    }

    function renderWithNotes() {
        chrome.runtime.sendMessage({ action: 'getNotes' }, (res) => {
            if (chrome.runtime.lastError) {
                console.error('[Notas] runtime:', chrome.runtime.lastError.message);
                showSaveStatus(false, 'Error de fondo: recarga la extensión (chrome://extensions ↻)');
                return;
            }
            if (!res) {
                console.error('[Notas] el background no respondió (worker muerto?)');
                showSaveStatus(false, 'Sin respuesta del fondo — recarga la extensión ↻');
                return;
            }
            if (res.notes) {
                const json = JSON.stringify(res.notes);
                // Verificar contra los planificadores en CADA ciclo (así borrar un
                // cajón destacha la fecha aunque las notas no hayan cambiado)
                refreshPlannerIds(res.notes, () => {
                    const pkey = Object.keys(plannerIdsCache).sort()
                        .map(k => k + ':' + [...plannerIdsCache[k]].sort().join(',')).join('|');
                    if (json !== lastNotesJson || pkey !== lastPlannerKey) {
                        lastNotesJson = json;
                        lastPlannerKey = pkey;
                        notesCache = res.notes;
                        renderNotesGrid();
                    }
                });
            }
        });
    }

    function renderNotesGrid() {
        if (!notesGrid) return;

        const query = searchInput ? searchInput.value.toLowerCase().trim() : '';

        let filtered = notesCache.filter(note => {
            const matchesQuery = note.content.toLowerCase().includes(query);
            const noteCat = normalizeCategory(note.category);
            const matchesFilter = currentFilter === 'all' || noteCat === currentFilter;
            return matchesQuery && matchesFilter;
        });

        if (filtered.length === 0) {
            notesGrid.innerHTML = `
                <div style="grid-column: 1/-1; text-align:center; padding: 40px; background:transparent;">
                    <div style="margin-bottom:10px;"><svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" style="color: var(--text-muted);"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"></path><polyline points="14 2 14 8 20 8"></polyline><line x1="16" y1="13" x2="8" y2="13"></line><line x1="16" y1="17" x2="8" y2="17"></line><polyline points="10 9 9 9 8 9"></polyline></svg></div>
                    <h3 style="font-size:1.1rem; color:var(--text-main); margin-bottom:6px;">No se encontraron notas</h3>
                    <p style="font-size:0.85rem; color:var(--text-muted);">Añade una nota para liberarte de las distracciones.</p>
                </div>
            `;
            return;
        }

        notesGrid.innerHTML = filtered.map(note => {
            const dateStr = note.timestamp ? new Date(note.timestamp).toLocaleString([], { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit' }) : '';
            const sourceBadge = note.deviceSource === 'android' ? '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="vertical-align: middle;"><rect x="5" y="2" width="14" height="20" rx="2" ry="2"></rect><line x1="12" y1="18" x2="12.01" y2="18"></line></svg>' : '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="vertical-align: middle;"><rect x="2" y="3" width="20" height="14" rx="2" ry="2"></rect><line x1="8" y1="21" x2="16" y2="21"></line><line x1="12" y1="17" x2="12" y2="21"></line></svg>';

            let catText = note.category || 'general';
            if(catText === 'tarea') catText = 'Tarea';
            else if(catText === 'idea') catText = 'Idea';
            else if(catText === 'reflexion') catText = 'Reflexión';
            else catText = 'General';

            // FECHAS COMO LINKS: cada fecha detectada es un enlace dentro del texto.
            //  - pendiente  → azul subrayado; click = crea el cajón y lleva al planificador
            //  - ya creada  → verde TACHADA; click = abre el planificador de ese día
            //  (tachado SOLO si el cajón sigue existiendo: si lo borran, destacha)
            const plannedSet = new Set([...(Array.isArray(note.plannedDates) ? note.plannedDates : []), ...(plannedMap[note.id] || [])]);

            function renderTextWithDateLinks(text) {
                if (!text) return '';
                const dets = detectAllDatesInText(text);
                if (!dets.length) return escapeHtml(text);
                let html = '', pos = 0;
                for (const d of dets) {
                    html += escapeHtml(text.slice(pos, d.index));
                    const raw = text.slice(d.index, d.index + d.length);
                    const done = isNoteDateDone(note, d.iso);
                    const cls = done ? 'date-link done' : 'date-link';
                    html += `<span class="${cls}" data-iso="${d.iso}" data-time="${escapeHtml(d.time || '')}" data-phrase="${escapeHtml(d.phrase || '')}" title="${done ? 'Ver en planificador' : 'Crear cajón en el planificador'}">${escapeHtml(raw)}</span>`;
                    pos = d.index + d.length;
                }
                html += escapeHtml(text.slice(pos));
                return html;
            }

            const titleHtml = note.title ? `<div class="note-card-title">${renderTextWithDateLinks(note.title)}</div>` : '';
            const imgHtml = note.image ? `<img class="note-card-img" src="${note.image}" alt="Imagen adjunta" onload="window.dispatchEvent(new Event('resize'))">` : '';

            return `
                <div class="note-card" data-id="${note.id}">
                    ${imgHtml}
                    ${titleHtml}
                    ${note.content ? `<div class="note-card-text">${renderTextWithDateLinks(note.content)}</div>` : ''}
                    <div class="note-card-footer">
                        <div>
                            <span class="note-card-category">${catText}</span>
                            <span class="note-card-meta" style="margin-left:6px;">${sourceBadge} ${dateStr}</span>
                        </div>
                        <div style="display:flex; align-items:center; gap:4px;">
                            <button class="btn-focus-note" data-id="${note.id}" title="Enfocarme en esto (Pomodoro)"><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="vertical-align: middle;"><circle cx="12" cy="12" r="10"></circle><polyline points="12 6 12 12 16 14"></polyline></svg></button>
                            <button class="btn-del-note" data-id="${note.id}" title="Eliminar nota"><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="vertical-align: middle;"><polyline points="3 6 5 6 21 6"></polyline><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"></path></svg></button>
                        </div>
                    </div>
                </div>
            `;
        }).join('');

        // CLICK EN FECHA-LINK: pendiente → crear cajón; ya creada (tachada) → ver planificador
        notesGrid.querySelectorAll('.date-link').forEach(link => {
            link.addEventListener('click', (e) => {
                e.stopPropagation();
                const iso = link.dataset.iso;
                if (!iso) return;
                const card = link.closest('.note-card');
                const note = notesCache.find(n => n.id === card?.dataset.id);
                if (!note) return;

                if (isNoteDateDone(note, iso)) {
                    window.location.href = 'day_planner.html?date=' + iso;
                    return;
                }

                const time = link.dataset.time || '';
                const phrase = link.dataset.phrase || '';
                const title = (note.title && note.title.trim()) ||
                    (note.content || '').split('\n')[0].slice(0, 50) || 'Nueva tarea';
                const widget = {
                    id: noteWidgetId(note.id, iso),
                    title: title,
                    type: 'checklist',
                    x: 50, y: 50, width: 280, height: null,
                    items: [{ content: (phrase || title).slice(0, 200), checked: false }],
                    color: '#0366d6',
                    priority: 'none',
                    time: time,
                    connections: []
                };
                link.classList.add('done'); // feedback inmediato
                chrome.runtime.sendMessage({ action: 'getDayPlanner', date: iso }, (res) => {
                    const blocks = (res && res.success && Array.isArray(res.blocks)) ? res.blocks.slice() : [];
                    blocks.push(widget);
                    // Preservar el modo bloqueo del día (viaja como meta dentro de blocks)
                    chrome.runtime.sendMessage({ action: 'saveDayPlanner', date: iso, blocks: blocks, lockMode: !!(res && res.lockMode) }, () => {
                        // Dedupe CRUZADO: guardar la fecha DENTRO de la nota (sincroniza a todos)
                        const noteFresh = notesCache.find(n => n.id === note.id);
                        const fechas = Array.isArray(noteFresh && noteFresh.plannedDates) ? noteFresh.plannedDates.slice() : [];
                        if (!fechas.includes(iso)) fechas.push(iso);
                        chrome.runtime.sendMessage({ action: 'updateNoteFields', noteId: note.id, fields: { plannedDates: fechas } }, () => {});
                        chrome.storage.local.get(['notePlannedMap'], (r) => {
                            const map = r.notePlannedMap || {};
                            (map[note.id] = map[note.id] || []).push(iso);
                            chrome.storage.local.set({ notePlannedMap: map }, () => {});
                        });
                        showSaveStatus(false, `Cajón creado en el planificador del ${fechaBonita(iso)} — abriendo...`);
                        // Llevar directo al planificador para acomodar el cajón
                        setTimeout(() => { window.location.href = 'day_planner.html?date=' + iso; }, 450);
                    });
                });
            });
        });

        notesGrid.querySelectorAll('.btn-del-note').forEach(btn => {
            btn.addEventListener('click', (e) => {
                const noteId = e.currentTarget.getAttribute('data-id');
                chrome.runtime.sendMessage({ action: 'deleteNote', noteId }, () => {
                    fetchAndRenderNotes();
                });
            });
        });

        notesGrid.querySelectorAll('.btn-focus-note').forEach(btn => {
            btn.addEventListener('click', (e) => {
                const mins = prompt('¿Cuántos minutos quieres enfocarte en esta tarea?', '25');
                if (mins !== null) {
                    const parsed = parseInt(mins, 10);
                    if (!isNaN(parsed) && parsed > 0) {
                        chrome.runtime.sendMessage({ action: 'startTimer', minutes: parsed }, (res) => {
                            if (res && res.success) {
                                alert(`¡Pomodoro de ${parsed} min iniciado!\nAbre la extensión para ver el temporizador.`);
                            }
                        });
                    } else {
                        alert('Por favor, ingresa un número válido mayor a 0.');
                    }
                }
            });
        });

        // CLICK EN TARJETA → MODO EDITOR (como tocar una nota en el teléfono)
        notesGrid.querySelectorAll('.note-card').forEach(card => {
            card.addEventListener('click', (e) => {
                if (e.target.closest('.date-link, .btn-del-note, .btn-focus-note')) return;
                const note = notesCache.find(n => n.id === card.dataset.id);
                if (note) openNoteEditor(note);
            });
        });

        // Aplicar Masonry calculation (True Masonry via CSS Grid rows)
        setTimeout(applyMasonrySpans, 50);
    }

    function applyMasonrySpans() {
        if (!notesGrid) return;
        const cards = notesGrid.querySelectorAll('.note-card');
        cards.forEach(card => {
            // Remove span to get natural unconstrained height
            card.style.gridRowEnd = '';
            // Get bounding rect instead of offsetHeight for floating point accuracy
            const rect = card.getBoundingClientRect();
            // 16px is the margin-bottom value from CSS
            const height = rect.height + 16; 
            // 10px is the grid-auto-rows value
            const span = Math.ceil(height / 10); 
            card.style.gridRowEnd = `span ${span}`;
        });
    }

    let resizeTimeout;
    window.addEventListener('resize', () => {
        clearTimeout(resizeTimeout);
        resizeTimeout = setTimeout(applyMasonrySpans, 150);
    });

    // ===== MODO EDITOR DE NOTAS (paridad con el teléfono) =====
    const editorModal = document.getElementById('note-editor-modal');
    const editTitleInput = document.getElementById('edit-title-input');
    const editContentInput = document.getElementById('edit-content-input');
    const editCatRow = document.getElementById('edit-category-row');
    const editImgPreview = document.getElementById('edit-img-preview');
    const editImgInput = document.getElementById('edit-img-input');
    const editBtnRemoveImg = document.getElementById('edit-btn-remove-img');
    const editBtnSave = document.getElementById('edit-btn-save');
    const editBtnDelete = document.getElementById('edit-btn-delete');

    let editingNoteId = null;
    let editSelectedCat = 'general';
    let editImgData = null;      // base64 actual de la imagen en el editor
    let editImgDirty = false;    // el usuario tocó la imagen esta sesión
    let editDeleteTimer = null;  // timeout del estado armado del botón eliminar

    function compressImageFile(file, cb) {
        const reader = new FileReader();
        reader.onload = (event) => {
            const img = new Image();
            img.onload = () => {
                const canvas = document.createElement('canvas');
                const MAX_WIDTH = 800;
                let width = img.width;
                let height = img.height;
                if (width > MAX_WIDTH) {
                    height = Math.round((height * MAX_WIDTH) / width);
                    width = MAX_WIDTH;
                }
                canvas.width = width;
                canvas.height = height;
                canvas.getContext('2d').drawImage(img, 0, 0, width, height);
                cb(canvas.toDataURL('image/jpeg', 0.7));
            };
            img.src = event.target.result;
        };
        reader.readAsDataURL(file);
    }

    function buildEditCategoryChips() {
        if (!editCatRow) return;
        // Reutiliza las categorías existentes del compositor (.cat-chip)
        editCatRow.innerHTML = '';
        document.querySelectorAll('.cat-chip').forEach(chip => {
            const clone = chip.cloneNode(true);
            clone.classList.toggle('active', clone.getAttribute('data-cat') === editSelectedCat);
            clone.addEventListener('click', () => {
                editCatRow.querySelectorAll('.cat-chip').forEach(c => c.classList.remove('active'));
                clone.classList.add('active');
                editSelectedCat = clone.getAttribute('data-cat') || 'general';
            });
            editCatRow.appendChild(clone);
        });
    }

    function disarmDelete() {
        clearTimeout(editDeleteTimer);
        editDeleteTimer = null;
        if (editBtnDelete) {
            editBtnDelete.dataset.arm = 'false';
            editBtnDelete.textContent = 'Eliminar';
        }
    }

    function syncRemoveImgVisibility() {
        if (editBtnRemoveImg) editBtnRemoveImg.classList.toggle('hidden', !editImgData);
    }

    function openNoteEditor(note) {
        if (!editorModal || !note) return;
        editingNoteId = note.id;
        editTitleInput.value = note.title || '';
        editContentInput.value = note.content || '';
        editSelectedCat = note.category || 'general';
        editImgData = note.image || null;
        editImgDirty = false;
        disarmDelete();
        syncRemoveImgVisibility();
        if (note.image) {
            editImgPreview.src = note.image;
            editImgPreview.classList.remove('hidden');
        } else {
            editImgPreview.src = '';
            editImgPreview.classList.add('hidden');
        }
        buildEditCategoryChips();
        editorModal.classList.remove('hidden');
    }

    function closeNoteEditor() {
        editorModal.classList.add('hidden');
        disarmDelete();
        editingNoteId = null;
    }

    if (editorModal && editBtnSave) {
        // Imagen: misma compresión que el compositor
        editImgInput.addEventListener('change', (e) => {
            const file = e.target.files[0];
            if (!file) return;
            compressImageFile(file, (base64) => {
                editImgData = base64;
                editImgDirty = true;
                editImgPreview.src = base64;
                editImgPreview.classList.remove('hidden');
                syncRemoveImgVisibility();
            });
            editImgInput.value = '';
        });

        editBtnRemoveImg.addEventListener('click', () => {
            editImgData = null;
            editImgDirty = true;
            editImgPreview.src = '';
            editImgPreview.classList.add('hidden');
            syncRemoveImgVisibility();
        });

        // Guardar → updateNoteFields (PUT completo en background) + refresco local
        editBtnSave.addEventListener('click', () => {
            if (!editingNoteId || editBtnSave.disabled) return;
            const fields = {
                title: editTitleInput.value.trim(),
                content: editContentInput.value,
                category: editSelectedCat
            };
            if (editImgDirty) fields.image = editImgData || '';
            editBtnSave.disabled = true;
            editBtnSave.textContent = 'Guardando...';
            chrome.runtime.sendMessage({ action: 'updateNoteFields', noteId: editingNoteId, fields }, () => {
                editBtnSave.disabled = false;
                editBtnSave.textContent = 'Guardar';
                const idx = notesCache.findIndex(n => n.id === editingNoteId);
                if (idx >= 0) notesCache[idx] = { ...notesCache[idx], ...fields };
                closeNoteEditor();
                fetchAndRenderNotes();
                showSaveStatus(true, 'Nota actualizada');
            });
        });

        // Eliminar: dos toques estilo Toss — quiet coral → relleno "¿Eliminar?" (3s)
        editBtnDelete.addEventListener('click', () => {
            if (!editingNoteId) return;
            if (editBtnDelete.dataset.arm !== 'true') {
                editBtnDelete.dataset.arm = 'true';
                editBtnDelete.textContent = '¿Eliminar?';
                clearTimeout(editDeleteTimer);
                editDeleteTimer = setTimeout(disarmDelete, 3000);
                return;
            }
            disarmDelete();
            const idToDelete = editingNoteId;
            chrome.runtime.sendMessage({ action: 'deleteNote', noteId: idToDelete }, () => {
                closeNoteEditor();
                fetchAndRenderNotes();
                showSaveStatus(false, 'Nota eliminada');
            });
        });

        // Escape cierra el editor
        document.addEventListener('keydown', (e) => {
            if (e.key === 'Escape' && !editorModal.classList.contains('hidden')) closeNoteEditor();
        });
    }

    function getCatLabel(cat) {
        switch(cat) {
            case 'tarea': return '<img src="emojis/pushpin_3d.png" class="emoji-3d-sm"> Tarea';
            case 'idea': return '<img src="emojis/rocket_3d.png" class="emoji-3d-sm"> Idea';
            case 'reflexion': return '<img src="emojis/brain_3d.png" class="emoji-3d-sm"> Reflexión';
            default: return '<img src="emojis/light_bulb_3d.png" class="emoji-3d-sm"> General';
        }
    }

    function escapeHtml(text) {
        return (text || '').replace(/[&<>"']/g, function(m) {
            return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#039;' }[m];
        });
    }

    // Rotador de Frases de Invitación a Anotar Ideas con Emojis 3D
    const reflectionPhrases = [
        '<img src="emojis/sparkles_3d.png" class="emoji-3d-sm"> Tu mente es para tener ideas, no para guardarlas. Anótalas aquí y libera tu concentración.',
        '<img src="emojis/light_bulb_3d.png" class="emoji-3d-sm"> Si una idea cruza tu mente, anótala en tus notas y continúa tu enfoque.',
        '<img src="emojis/brain_3d.png" class="emoji-3d-sm"> Pensar por ti mismo es el superpoder más valioso que tienes.',
        '<img src="emojis/rocket_3d.png" class="emoji-3d-sm"> Vaciando tu cabeza en notas le das espacio a nuevas ideas brillantes.',
        '<img src="emojis/memo_3d.png" class="emoji-3d-sm"> Una nota escrita vale más que mil intenciones olvidadas.',
        '<img src="emojis/sparkles_3d.png" class="emoji-3d-sm"> Escribir lo que piensas te aclara la mente y te devuelve la serenidad.',
        '<img src="emojis/pushpin_3d.png" class="emoji-3d-sm"> Descarga tus pendientes en notas para trabajar con absoluta paz mental.',
        '<img src="emojis/rocket_3d.png" class="emoji-3d-sm"> Apunta tus mejores ideas de inmediato antes de que el ruido las disipe.'
    ];

    const reflectionText = document.getElementById('reflection-text');
    let phraseIdx = 0;
    if (reflectionText) {
        setInterval(() => {
            reflectionText.style.opacity = '0';
            setTimeout(() => {
                phraseIdx = (phraseIdx + 1) % reflectionPhrases.length;
                reflectionText.innerHTML = reflectionPhrases[phraseIdx];
                reflectionText.style.opacity = '1';
            }, 400);
        }, 30000);
    }

    // Inicializar
    // V24: leer los ajustes persistidos directamente para no depender de la
    // memoria del service worker (evita volver al modo claro tras reiniciar).
    chrome.storage.local.get(['darkModeEnabled', 'crossDeviceLockEnabled'], (res) => {
        const dark = typeof res.darkModeEnabled === 'boolean' ? res.darkModeEnabled : false;
        const lock = typeof res.crossDeviceLockEnabled === 'boolean' ? res.crossDeviceLockEnabled : true;
        applyTheme(dark);
        if (darkModeSwitch) darkModeSwitch.checked = dark;
        if (crossLockSwitch) crossLockSwitch.checked = lock;
    });
    chrome.runtime.sendMessage({ action: 'getSettings' }, (res) => {
        if (res) {
            applyTheme(!!res.darkModeEnabled);
            if (darkModeSwitch) darkModeSwitch.checked = !!res.darkModeEnabled;
            if (crossLockSwitch) crossLockSwitch.checked = !!res.crossDeviceLockEnabled;
        }
    });
    fetchAndRenderNotes();
    setInterval(fetchAndRenderNotes, 10000); // Live poll sync (solo redibuja si cambia)
});
