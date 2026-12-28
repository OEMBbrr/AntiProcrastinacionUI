document.addEventListener('DOMContentLoaded', () => {
    const urlParams = new URLSearchParams(window.location.search);
    const targetDate = urlParams.get('date');
    const targetDates = urlParams.get('dates') ? urlParams.get('dates').split(',') : null;
    const isMultiDay = !!(targetDates && targetDates.length > 1);
    const effectiveDate = targetDate || (targetDates ? targetDates[0] : null);
    
    if (!effectiveDate) {
        window.location.href = 'calendar.html';
        return;
    }

    const pageTitle = document.getElementById('page-title');
    const btnBack = document.getElementById('btn-back');
    const btnAddWidget = document.getElementById('btn-add-widget');
    const widgetDropdown = document.getElementById('widget-dropdown');
    const viewModeBtn = document.getElementById('btn-toggle-mode');
    const widgetOptions = document.querySelectorAll('.widget-option');
    const boardContainer = document.getElementById('board-container');
    const widgetTemplate = document.getElementById('widget-template');
    const itemTemplate = document.getElementById('item-template');
    const syncStatus = document.getElementById('sync-status');
    
    let isListMode = localStorage.getItem('view_mode') === 'list';
    // Al abrir la página en modo Kanban, aplicar una vez el orden inicial por jerarquía
    let pendingKanbanOrder = isListMode;
    if (isListMode) {
        boardContainer.classList.add('list-mode');
        viewModeBtn.innerHTML = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="3" y="3" width="18" height="18" rx="2" ry="2"></rect><line x1="3" y1="9" x2="21" y2="9"></line><line x1="3" y1="15" x2="21" y2="15"></line></svg> Libre';
    }

    viewModeBtn.addEventListener('click', () => {
        isListMode = !isListMode;
        if (isListMode) {
            localStorage.setItem('view_mode', 'list');
            boardContainer.classList.add('list-mode');
            viewModeBtn.innerHTML = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="3" y="3" width="18" height="18" rx="2" ry="2"></rect><line x1="3" y1="9" x2="21" y2="9"></line><line x1="3" y1="15" x2="21" y2="15"></line></svg> Libre';
            // Orden inicial por jerarquía de flechas cada vez que se entra al modo
            pendingKanbanOrder = true;
        } else {
            localStorage.setItem('view_mode', 'freeform');
            boardContainer.classList.remove('list-mode');
            viewModeBtn.innerHTML = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="3" y="3" width="18" height="18" rx="2" ry="2"></rect><line x1="9" y1="3" x2="9" y2="21"></line></svg> Kanban';
        }
        renderBoard(); // Re-render everything with the new sorting and logic
        setZoom(zoomLevel); // Reaplica tamaños/transform según el modo
    });

    let widgets = [];
    let saveTimeout = null;
    let draggedItem = null;

    // Metadatos extendidos por cajón (color, prioridad, hora, conexiones).
    // Fuente de verdad separada del DOM; se fusiona al guardar.
    const PALETTE = ['#0366d6', '#28a745', '#f66a0a', '#d73a49', '#6f42c1', '#24292e'];
    const CONN_TYPES = ['DECOR', 'FLOW', 'DEPENDENCY', 'HIERARCHY'];
    const SVG_NS = 'http://www.w3.org/2000/svg';
    let widgetMeta = {};
    let svgLayer = null;
    let selectedConn = null;
    let connecting = null;
    let connToolbar = null;
    let propsPopover = null;
    let connUpdateScheduled = false;

    function getMeta(id) {
        if (!widgetMeta[id]) {
            widgetMeta[id] = { color: null, priority: 'none', time: '', connections: [], recurrence: 'once', recurrenceStart: null, recurrenceEnd: null };
        }
        return widgetMeta[id];
    }

    function canvasPoint(e) {
        const rect = boardContainer.getBoundingClientRect();
        return { x: (e.clientX - rect.left) / zoomLevel, y: (e.clientY - rect.top) / zoomLevel };
    }

    // Canvas panning (optional, future feature)
    
    // Dark Mode Support
    function applyTheme(dark) {
        document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
    }
    chrome.storage.local.get(['darkModeEnabled'], (res) => {
        applyTheme(!!res.darkModeEnabled);
    });
    chrome.storage.onChanged.addListener((changes) => {
        if (changes.darkModeEnabled) {
            applyTheme(changes.darkModeEnabled.newValue);
        }
        // V42: Detectar cambios en planner data (desde background.js vía Firebase).
        const plannerKey = `planner_${effectiveDate}`;
        if (changes[plannerKey]) {
            // El eco propio viaja CON el pseudo-bloque __lockmode__; quitarlo
            // antes de comparar, y comparar también contra el DOM actual.
            const raw = changes[plannerKey].newValue;
            const inc = Array.isArray(raw) ? raw.filter(b => b && b.id !== '__lockmode__') : raw;
            const incLock = Array.isArray(raw) ? raw.find(b => b && b.id === '__lockmode__') : null;
            const remoteLockBool = incLock ? incLock.title === '1' : null;
            const lockChanged = remoteLockBool !== null && remoteLockBool !== lockModeEnabled;
            const incJson = stableBlockJSON(inc);
            if (!lockChanged && (incJson === lastSavedJson || incJson === domJson())) return;
            const oldRaw = changes[plannerKey].oldValue;
            const oldInc = Array.isArray(oldRaw) ? oldRaw.filter(b => b && b.id !== '__lockmode__') : oldRaw;
            if (!lockChanged && stableBlockJSON(oldInc) === incJson) return;
            // Usuario ocupado: aplazar en vez de re-renderizar por debajo (salvo cambio de candado).
            if (isUserBusy() && !lockChanged) { pendingReload = true; unappliedRemote = true; return; }
            loadWidgets();
        }
    });

    // "Susurrito" instantáneo desde SSE vía background.js (sin esperar el poll)
    chrome.runtime.onMessage.addListener((msg) => {
        if (!msg || msg.action !== 'syncWhisper') return;
        if (msg.scope === 'apPlanner') {
            if (!msg.date || msg.date === effectiveDate || (isMultiDay && Array.isArray(targetDates) && targetDates.includes(msg.date))) {
                if (isUserBusy() || Date.now() < suppressRemoteUntil) {
                    pendingReload = true;
                    unappliedRemote = true;
                } else {
                    loadWidgets();
                }
            }
        }
    });

    btnBack.addEventListener('click', () => {
        window.location.href = 'calendar.html';
    });

    // Modal de ayuda del planificador
    const helpOverlay = document.getElementById('planner-help-overlay');
    const btnHelp = document.getElementById('btn-planner-help');
    const btnHelpClose = document.getElementById('btn-planner-help-close');
    if (btnHelp && helpOverlay) {
        btnHelp.addEventListener('click', (e) => {
            e.stopPropagation();
            helpOverlay.classList.remove('hidden');
        });
        btnHelpClose.addEventListener('click', () => helpOverlay.classList.add('hidden'));
        helpOverlay.addEventListener('click', (e) => {
            if (e.target === helpOverlay) helpOverlay.classList.add('hidden');
        });
    }

    // Zoom inicial "fit": el ancho de referencia de PC son 1920 unidades del canvas.
    // Así, en cualquier tamaño de ventana el lienzo se ve igual que en el teléfono.
    let zoomLevel = Math.max(0.2, Math.min(2.0, window.innerWidth / 1920));
    const btnZoomOut = document.getElementById('btn-zoom-out');
    const btnZoomIn = document.getElementById('btn-zoom-in');
    const zoomText = document.getElementById('zoom-level');
    const boardScroll = document.getElementById('board-scroll');

    btnZoomOut.addEventListener('click', () => setZoom(zoomLevel - 0.1));
    btnZoomIn.addEventListener('click', () => setZoom(zoomLevel + 0.1));

    function setZoom(level) {
        zoomLevel = Math.max(0.2, Math.min(2.0, level));
        zoomText.textContent = Math.round(zoomLevel * 100) + '%';
        if (boardContainer.classList.contains('list-mode')) {
            applyListModeZoom();
        } else {
            // El área scrolleable coincide con el tamaño visual del lienzo escalado
            // (3000 unidades * zoom), así no queda espacio vacío al alejar.
            boardContainer.style.minWidth = (3000 * zoomLevel) + 'px';
            boardContainer.style.minHeight = (3000 * zoomLevel) + 'px';
            boardContainer.style.transform = `scale(${zoomLevel})`;
        }
        if (selectedConn && connToolbar) {
            positionConnToolbar(getSelectedPath());
        }
    }

    // Escala la fila Kanban y ajusta el área scrolleable al tamaño visual real
    // del contenido (midiendo sin límites artificiales antes de escalar).
    function applyListModeZoom() {
        boardContainer.style.minWidth = '';
        boardContainer.style.minHeight = '';
        boardContainer.style.transform = `scale(${zoomLevel})`;
        const w = Math.max(boardContainer.scrollWidth, window.innerWidth);
        const h = Math.max(boardContainer.scrollHeight, window.innerHeight - 64);
        boardContainer.style.minWidth = Math.round(w * zoomLevel) + 'px';
        boardContainer.style.minHeight = Math.round(h * zoomLevel) + 'px';
    }
    setZoom(zoomLevel);

    // Dropdown Logic
    btnAddWidget.addEventListener('click', (e) => {
        e.stopPropagation();
        widgetDropdown.classList.toggle('hidden');
    });
    document.addEventListener('click', () => {
        widgetDropdown.classList.add('hidden');
    });

    // Crea un cajón del tipo dado en el punto preferido (o en el centro del
    // viewport). Busca el hueco libre MÁS CERCANO recorriendo la cuadrícula en
    // espiral usando los tamaños REALES de las tarjetas existentes, para que
    // nunca nazca superpuesto.
    const NEW_CARD_W = 300;
    const NEW_CARD_H = 120;

    function getOccupiedRects() {
        return Array.from(boardContainer.querySelectorAll('.widget-card')).map(el => ({
            x: parseInt(el.style.left) || 0,
            y: parseInt(el.style.top) || 0,
            w: el.offsetWidth || NEW_CARD_W,
            h: el.offsetHeight || NEW_CARD_H
        }));
    }

    function rectCollides(x, y, w, h, rects) {
        return rects.some(r => x < r.x + r.w && x + w > r.x && y < r.y + r.h && y + h > r.y);
    }

    function findFreeSpot(prefX, prefY) {
        const rects = getOccupiedRects();
        if (!rectCollides(prefX, prefY, NEW_CARD_W, NEW_CARD_H, rects)) {
            return { x: Math.round(prefX), y: Math.round(prefY) };
        }
        // Espiral determinística: anillos cuadrados crecientes alrededor del punto.
        const STEP = 40;
        for (let ring = 1; ring <= 60; ring++) {
            const span = ring * STEP;
            const candidates = [];
            for (let dx = -span; dx <= span; dx += STEP) {
                candidates.push([prefX + dx, prefY - span], [prefX + dx, prefY + span]);
            }
            for (let dy = -span + STEP; dy <= span - STEP; dy += STEP) {
                candidates.push([prefX - span, prefY + dy], [prefX + span, prefY + dy]);
            }
            // Ordenar por distancia al punto preferido para el hueco más cercano.
            candidates.sort((a, b) =>
                (Math.abs(a[0] - prefX) + Math.abs(a[1] - prefY)) -
                (Math.abs(b[0] - prefX) + Math.abs(b[1] - prefY))
            );
            for (const [cx, cy] of candidates) {
                if (cx < 0 || cy < 0) continue;
                if (!rectCollides(cx, cy, NEW_CARD_W, NEW_CARD_H, rects)) {
                    return { x: Math.round(cx), y: Math.round(cy) };
                }
            }
        }
        return { x: Math.round(prefX), y: Math.round(prefY) };
    }

    function createWidget(type, preferredX, preferredY) {
        let spot;
        if (isListMode) {
            // En modo Kanban la fila flex coloca solo; guardar coords neutras.
            spot = { x: 50, y: 50 };
        } else {
            const baseX = (preferredX !== undefined) ? preferredX : (boardScroll.scrollLeft / zoomLevel) + boardScroll.clientWidth / (2 * zoomLevel) - NEW_CARD_W / 2;
            const baseY = (preferredY !== undefined) ? preferredY : (boardScroll.scrollTop / zoomLevel) + boardScroll.clientHeight / (2 * zoomLevel) - NEW_CARD_H / 2;
            spot = findFreeSpot(Math.max(0, baseX), Math.max(0, baseY));
        }

        const newWidget = {
            id: 'w_' + Date.now(),
            title: 'Nuevo Cajón',
            type: type,
            x: spot.x,
            y: spot.y,
            width: 300,
            height: null,
            items: [],
            color: null,
            priority: 'none',
            time: '',
            connections: [],
            recurrence: 'once',
            recurrenceStart: null,
            recurrenceEnd: null
        };
        widgetMeta[newWidget.id] = { color: null, priority: 'none', time: '', connections: [], recurrence: 'once', recurrenceStart: null, recurrenceEnd: null };

        widgets.push(newWidget);
        appendWidgetToDOM(newWidget);

        if (!isListMode) {
            const el = boardContainer.querySelector(`[data-id="${newWidget.id}"]`);
            if (el) el.scrollIntoView({ behavior: 'smooth', block: 'nearest', inline: 'nearest' });
        }
        saveWidgets();
    }

    let clipboardWidgetId = null;
    let clipboardBlockData = null; // for cross-day copy/paste

    const btnPasteBlock = document.getElementById('btn-paste-block');
    function updatePasteBtn() {
        btnPasteBlock.classList.toggle('hidden', !clipboardBlockData);
    }
    btnPasteBlock.addEventListener('click', () => { pasteWidget(); });

    function copyWidgetData(sourceId) {
        const source = widgets.find(w => w.id === sourceId);
        if (!source) return;
        const meta = getMeta(sourceId);
        clipboardBlockData = JSON.parse(JSON.stringify({
            title: source.title,
            type: source.type,
            width: source.width || 300,
            height: source.height || null,
            items: (source.items || []).map(i => ({ content: i.content, checked: false })),
            color: meta.color || null,
            priority: meta.priority || 'none',
            time: meta.time || '',
            recurrence: meta.recurrence || 'once',
            recurrenceStart: meta.recurrenceStart || null,
            recurrenceEnd: meta.recurrenceEnd || null
        }));
        updatePasteBtn();
    }

    function pasteWidget() {
        if (!clipboardBlockData) return;
        const newId = 'w_' + Date.now();
        const spot = findFreeSpot(Math.max(0, (canvasWidth / 2) - 150), Math.max(0, (canvasHeight / 2) - 50));
        const newWidget = {
            id: newId,
            title: clipboardBlockData.title,
            type: clipboardBlockData.type,
            x: spot.x, y: spot.y,
            width: clipboardBlockData.width,
            height: clipboardBlockData.height,
            items: (clipboardBlockData.items || []).map(i => ({ content: i.content, checked: false })),
            color: null,
            priority: 'none',
            time: '',
            connections: [],
            recurrence: 'once',
            recurrenceStart: null,
            recurrenceEnd: null
        };
        widgetMeta[newId] = {
            color: clipboardBlockData.color || null,
            priority: clipboardBlockData.priority || 'none',
            time: clipboardBlockData.time || '',
            connections: [],
            recurrence: 'once',
            recurrenceStart: null,
            recurrenceEnd: null
        };
        widgets.push(newWidget);
        appendWidgetToDOM(newWidget);
        saveWidgets();
    }

    function duplicateWidget(sourceId) {
        const source = widgets.find(w => w.id === sourceId);
        if (!source) return;
        const newId = 'w_' + Date.now();
        const sourceMeta = getMeta(sourceId);
        const newWidget = {
            id: newId,
            title: source.title,
            type: source.type,
            x: (source.x || 0) + 30,
            y: (source.y || 0) + 30,
            width: source.width || 300,
            height: source.height || null,
            items: (source.items || []).map(i => ({ content: i.content, checked: false })),
            color: null,
            priority: 'none',
            time: '',
            connections: [],
            recurrence: sourceMeta.recurrence || 'once',
            recurrenceStart: sourceMeta.recurrenceStart || null,
            recurrenceEnd: sourceMeta.recurrenceEnd || null
        };
        widgetMeta[newId] = {
            color: sourceMeta.color || null,
            priority: sourceMeta.priority || 'none',
            time: sourceMeta.time || '',
            connections: [],
            recurrence: sourceMeta.recurrence || 'once',
            recurrenceStart: sourceMeta.recurrenceStart || null,
            recurrenceEnd: sourceMeta.recurrenceEnd || null
        };
        widgets.push(newWidget);
        appendWidgetToDOM(newWidget);
        if (!isListMode) {
            const el = boardContainer.querySelector(`[data-id="${newId}"]`);
            if (el) el.scrollIntoView({ behavior: 'smooth', block: 'nearest', inline: 'nearest' });
        }
        saveWidgets();
    }

    widgetOptions.forEach(opt => {
        opt.addEventListener('click', (e) => {
            createWidget(e.currentTarget.getAttribute('data-type'));
        });
    });

    // ================================================================
    // Menú contextual (click derecho) sobre el lienzo
    // ================================================================
    const ctxMenu = document.createElement('div');
    ctxMenu.className = 'widget-dropdown context-menu hidden';
    ctxMenu.id = 'canvas-context-menu';
    // Iconos minimalistas de trazo (mismo estilo que el resto de la UI), en
    // sustitución de los emojis del sistema.
    const WIDGET_TYPE_ICONS = {
        checklist: '<svg width="14" height="14" viewBox="0 0 14 14" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"><rect x="1.5" y="1.5" width="11" height="11" rx="2"/><path d="M4.5 7l2 2 3.5-4"/></svg>',
        numbered: '<svg width="14" height="14" viewBox="0 0 14 14" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"><path d="M6 3.5h6.5M6 7h6.5M6 10.5h6.5"/><text x="1" y="10.2" font-size="7.5" fill="currentColor" stroke="none" font-family="inherit">1</text></svg>',
        bullets: '<svg width="14" height="14" viewBox="0 0 14 14" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"><path d="M5.5 3.5h7M5.5 7h7M5.5 10.5h7"/><circle cx="2.4" cy="3.5" r="1" fill="currentColor" stroke="none"/><circle cx="2.4" cy="7" r="1" fill="currentColor" stroke="none"/><circle cx="2.4" cy="10.5" r="1" fill="currentColor" stroke="none"/></svg>',
        text: '<svg width="14" height="14" viewBox="0 0 14 14" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="1.5" width="10" height="11" rx="1.5"/><path d="M4.5 4.5h5M4.5 7h5M4.5 9.5h3"/></svg>'
    };
    [
        ['checklist', 'Checklist'],
        ['numbered', 'Lista Numerada'],
        ['bullets', 'Viñetas'],
        ['text', 'Texto Libre']
    ].forEach(([type, label]) => {
        const b = document.createElement('button');
        b.className = 'widget-option';
        b.setAttribute('data-type', type);
        b.innerHTML = `${WIDGET_TYPE_ICONS[type] || ''}<span>${label}</span>`;
        b.addEventListener('click', (e) => {
            e.stopPropagation();
            const x = parseInt(ctxMenu.getAttribute('data-cx')) || 0;
            const y = parseInt(ctxMenu.getAttribute('data-cy')) || 0;
            hideCtxMenu();
            createWidget(type, x, y);
        });
        ctxMenu.appendChild(b);
    });
    document.body.appendChild(ctxMenu);

    function hideCtxMenu() {
        ctxMenu.classList.add('hidden');
    }

    boardScroll.addEventListener('contextmenu', (e) => {
        if (e.target.closest('.widget-card') && e.target.closest('input, [contenteditable]')) return;
        e.preventDefault();
        widgetDropdown.classList.add('hidden');
        closePropsPopover();
        const pt = canvasPoint(e);
        ctxMenu.setAttribute('data-cx', Math.max(0, Math.round(pt.x)));
        ctxMenu.setAttribute('data-cy', Math.max(0, Math.round(pt.y)));
        ctxMenu.style.left = e.clientX + 'px';
        ctxMenu.style.top = e.clientY + 'px';
        ctxMenu.classList.remove('hidden');
    });
    document.addEventListener('click', hideCtxMenu);
    document.addEventListener('keydown', (e) => {
        if (e.key === 'Escape') hideCtxMenu();
        if (e.ctrlKey && e.key === 'c' && !e.target.closest('input, textarea, [contenteditable]')) {
            const focused = document.activeElement;
            if (focused) {
                const card = focused.closest('.widget-card');
                if (card) {
                    clipboardWidgetId = card.getAttribute('data-id');
                    copyWidgetData(clipboardWidgetId); // also store data for cross-day paste
                }
            }
        }
        if (e.ctrlKey && e.key === 'v' && !e.target.closest('input, textarea, [contenteditable]')) {
            if (e.shiftKey) {
                // Ctrl+Shift+V = paste block from clipboard
                pasteWidget();
            } else if (clipboardWidgetId) {
                duplicateWidget(clipboardWidgetId);
            }
        }
    });
    boardScroll.addEventListener('scroll', hideCtxMenu);

    function init() {
        if (isMultiDay && targetDates) {
            const first = new Date(targetDates[0] + 'T12:00:00');
            const last = new Date(targetDates[targetDates.length - 1] + 'T12:00:00');
            const monthNames = ["Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic"];
            if (first.getMonth() === last.getMonth()) {
                pageTitle.innerHTML = `<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" style="margin-right: 8px; vertical-align: middle; margin-top: -4px;"><rect x="3" y="4" width="18" height="18" rx="2" ry="2"></rect><line x1="16" y1="2" x2="16" y2="6"></line><line x1="8" y1="2" x2="8" y2="6"></line><line x1="3" y1="10" x2="21" y2="10"></line></svg> ${first.getDate()}-${last.getDate()} ${monthNames[first.getMonth()]} · ${targetDates.length} días`;
            } else {
                pageTitle.innerHTML = `<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" style="margin-right: 8px; vertical-align: middle; margin-top: -4px;"><rect x="3" y="4" width="18" height="18" rx="2" ry="2"></rect><line x1="16" y1="2" x2="16" y2="6"></line><line x1="8" y1="2" x2="8" y2="6"></line><line x1="3" y1="10" x2="21" y2="10"></line></svg> ${first.getDate()} ${monthNames[first.getMonth()]} - ${last.getDate()} ${monthNames[last.getMonth()]} · ${targetDates.length} días`;
            }
        } else {
            const parts = effectiveDate.split('-');
            if (parts.length === 3) {
                const dateObj = new Date(parts[0], parts[1] - 1, parts[2]);
                const monthNames = ["Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"];
                pageTitle.innerHTML = `<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" style="margin-right: 8px; vertical-align: middle; margin-top: -4px;"><rect x="3" y="4" width="18" height="18" rx="2" ry="2"></rect><line x1="16" y1="2" x2="16" y2="6"></line><line x1="8" y1="2" x2="8" y2="6"></line><line x1="3" y1="10" x2="21" y2="10"></line></svg> ${parts[2]} de ${monthNames[dateObj.getMonth()]}, ${parts[0]}`;
            } else {
                pageTitle.textContent = 'Planificador';
            }
        }

        loadWidgets();
    }

    function normalizeWidgetType(raw) {
        const t = String(raw || '').toLowerCase().trim();
        if (t === 'bullet' || t === 'bullets' || t === 'list' || t === 'viñetas' || t === 'vinetas') return 'bullets';
        if (t === 'number' || t === 'numbered' || t === 'numerada') return 'numbered';
        if (t === 'text' || t === 'texto' || t === 'note') return 'text';
        return 'checklist';
    }

    // Serialización canónica: orden de claves FIJO para que dos estados con
    // los mismos datos produzcan exactamente el mismo string, vengan del DOM
    // o de Firebase (que reordena claves alfabéticamente).
    function stableBlockJSON(blocks) {
        return JSON.stringify((blocks || []).map(b => ({
            id: b.id,
            title: b.title || '',
            type: normalizeWidgetType(b.type),
            x: b.x || 0,
            y: b.y || 0,
            width: b.width || null,
            height: (b.height === undefined || b.height === 0) ? null : b.height,
            items: (b.items || []).map(i => ({ content: i.content || '', checked: !!i.checked })),
            color: b.color || null,
            priority: b.priority || 'none',
            time: b.time || '',
            connections: (b.connections || []).map(c => {
                const out = { targetId: c.targetId, type: c.type };
                if (c.from) out.from = c.from;
                if (c.to) out.to = c.to;
                return out;
            }),
            recurrence: b.recurrence || 'once',
            recurrenceStart: b.recurrenceStart || null,
            recurrenceEnd: b.recurrenceEnd || null
        })));
    }

    let lastSavedJson = '';
    // Si la última carga vino del fallback local (Firebase no respondió),
    // se bloquean los guardados: escribiría un snapshot viejo encima de la
    // nube y destruiría cambios recientes (conexiones/tipos incluidos).
    let cloudSyncHealthy = true;

    // ===== GUARDO AUTOMÁTICO ESTILO CAPCUT =====
    // Guarda siempre en silencio, pero JAMÁS arranca el lienzo de las manos:
    // - Si hay edición activa, guardado en vuelo o cambios sin guardar, el
    //   remoto se APLAZA (pendingReload) hasta que el usuario suelta.
    // - Los ecos propios (storage + lag de lectura de Firebase) no re-renderizan.
    let isDirty = false;          // hay ediciones locales aún sin confirmar
    let saveInFlight = false;     // hay un saveDayPlanner esperando respuesta
    let saveQueuedAfter = false;  // llegó otra edición durante el vuelo
    let pendingReload = false;    // remoto aplazado por usuario ocupado
    let suppressRemoteUntil = 0;  // ventana anti-lag tras guardar nosotros
    let unappliedRemote = false;  // un snapshot remoto aún no se aplicó al lienzo

    function isUserBusy() {
        const ae = document.activeElement;
        const editing = !!(ae && (ae.tagName === 'INPUT' ||
            ae.tagName === 'TEXTAREA' ||
            (ae.classList && (ae.classList.contains('item-content') || ae.classList.contains('widget-title')))));
        return editing || isDirty || saveInFlight;
    }

    // Lee el estado actual desde el DOM (misma colección que usa saveWidgets).
    function collectWidgetsFromDom() {
        const out = [];
        boardContainer.querySelectorAll('.widget-card').forEach(widgetEl => {
            const id = widgetEl.getAttribute('data-id');
            const title = widgetEl.querySelector('.widget-title').value;
            const type = normalizeWidgetType(widgetEl.getAttribute('data-type'));
            const x = parseInt(widgetEl.style.left) || 0;
            const y = parseInt(widgetEl.style.top) || 0;
            const width = parseInt(widgetEl.style.width) || 300;
            const heightStr = widgetEl.style.height;
            const height = heightStr ? parseInt(heightStr) : null;
            const items = [];
            const itemEls = widgetEl.querySelectorAll('.widget-item');
            itemEls.forEach(itemEl => {
                const content = itemEl.querySelector('.item-content').textContent;
                const isChecked = itemEl.querySelector('input[type="checkbox"]')?.checked || false;
                if (content.trim() !== '') items.push({ content, checked: isChecked });
            });
            // Preservar fila vacía si el usuario aún no escribe (evita que un cajón de
            // viñetas/numerada/checklist pierda sus punticos/casillas en Android al moverlo)
            if (items.length === 0 && itemEls.length > 0) {
                items.push({ content: '', checked: false });
            }
            const meta = widgetMeta[id];
            out.push({
                id, title, type, x, y, width, height,
                items,
                color: (meta && meta.color) || null,
                priority: (meta && meta.priority) || 'none',
                time: (meta && meta.time) || '',
                connections: (meta && Array.isArray(meta.connections)) ? meta.connections : [],
                recurrence: (meta && meta.recurrence) || 'once',
                recurrenceStart: (meta && meta.recurrenceStart) || null,
                recurrenceEnd: (meta && meta.recurrenceEnd) || null
            });
        });
        return out;
    }
    function domJson() { return stableBlockJSON(collectWidgetsFromDom()); }

    // Aplica un snapshot remoto al lienzo (widgets + metadatos + render).
    function adoptRemoteBlocks(blocks, newJson) {
        unappliedRemote = false;
        clearTimeout(saveTimeout);
        isDirty = false;
        widgets = blocks;
        widgetMeta = {};
        widgets.forEach(w => {
            widgetMeta[w.id] = {
                color: w.color || null,
                priority: w.priority || 'none',
                time: w.time || '',
                connections: Array.isArray(w.connections) ? w.connections.slice() : [],
                recurrence: w.recurrence || 'once',
                recurrenceStart: w.recurrenceStart || null,
                recurrenceEnd: w.recurrenceEnd || null
            };
        });
        lastSavedJson = newJson;
        renderBoard();
    }

    function loadWidgets() {
        chrome.runtime.sendMessage({ action: 'getDayPlanner', date: effectiveDate, dates: isMultiDay ? targetDates : null }, (res) => {
            if (res && res.success && res.blocks) {
                cloudSyncHealthy = !res.stale;
                if (typeof res.lockMode === 'boolean' && res.lockMode !== lockModeEnabled) {
                    applyLockMode(res.lockMode, false);
                }
                const newJson = stableBlockJSON(res.blocks);
                if (newJson === lastSavedJson) return;
                // Eco de nosotros mismos: el remoto ya coincide con lo que hay
                // en pantalla (aunque el marcador esté desalineado). Solo alinear.
                if (newJson === domJson()) { lastSavedJson = newJson; unappliedRemote = false; return; }
                // Usuario ocupado: aplazar, nunca arrancar el lienzo de las manos.
                if (isUserBusy() || Date.now() < suppressRemoteUntil) { pendingReload = true; unappliedRemote = true; return; }
                adoptRemoteBlocks(res.blocks, newJson);
            } else if (res && res.success && !res.blocks) {
                if (lastSavedJson !== '[]' && !isUserBusy()) {
                    unappliedRemote = false;
                    widgets = [];
                    widgetMeta = {};
                    lastSavedJson = '[]';
                    renderBoard();
                }
            }
        });
    }

    // V42 eliminó el polling confiando en chrome.storage.onChanged, pero background
    // solo escribe storage cuando esta página pide datos: los cambios hechos en el
    // TELÉFONO nunca disparaban nada del lado PC. Sondeo ligero cada 3s (loadWidgets
    // ya protege contra ecos propios vía lastSavedJson y redibuja solo si hay cambios).
    setInterval(() => {
        if (!document.hidden) loadWidgets();
    }, 10000);

    // ===== MODO BLOQUEO POR DÍA =====
    // OFF = modo construcción (creas flujos sin candados). ON = bloqueos activos;
    // solo se apaga automáticamente al completar TODO el día.
    let lockModeEnabled = false;
    const btnLockMode = document.getElementById('btn-lock-mode');
    const SVG_LOCK = '<svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="vertical-align:-2px;"><rect x="4" y="11" width="16" height="10" rx="2"></rect><path d="M8 11V7a4 4 0 0 1 8 0v4"></path></svg>';
    const SVG_UNLOCK = '<svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="vertical-align:-2px;"><rect x="4" y="11" width="16" height="10" rx="2"></rect><path d="M8 11V7a4 4 0 0 1 7-4"></path></svg>';
    function updateLockBtn() {
        if (!btnLockMode) return;
        btnLockMode.innerHTML = (lockModeEnabled ? SVG_LOCK + ' Bloqueos ON' : SVG_UNLOCK + ' Libre');
        btnLockMode.title = lockModeEnabled
            ? 'Bloqueos activos: se desactivan solos al completar TODO el día'
            : 'Modo construcción: arma tus flujos sin bloqueos';
        btnLockMode.style.background = lockModeEnabled ? '#d73a49' : '';
        btnLockMode.style.color = lockModeEnabled ? '#fff' : '';
    }
    function applyLockMode(v, persist) {
        const changed = lockModeEnabled !== !!v;
        lockModeEnabled = !!v;
        updateLockBtn();
        refreshBlockedStates();
        if (typeof renderConnections === 'function') renderConnections();
        // El flag viaja DENTRO del planner (pseudo-bloque __lockmode__) vía saveDayPlanner
        if (persist && changed) saveWidgets(true);
    }
    if (btnLockMode) {
        btnLockMode.addEventListener('click', () => {
            if (lockModeEnabled) {
                syncStatus.innerHTML = 'Bloqueos ON: se desactivan solos al completar TODO';
                setTimeout(() => { if (syncStatus.innerHTML.startsWith('Bloqueos ON')) syncStatus.innerHTML = ''; }, 2500);
                return;
            }
            applyLockMode(true, true);
        });
        updateLockBtn();
    }
    function dayFullyComplete() {
        if (!Array.isArray(widgets)) return false;
        const checklists = widgets.filter(w => isBlockingWidgetType(w.type) && Array.isArray(w.items) && w.items.length > 0);
        if (!checklists.length) return false;
        return checklists.every(w => w.items.every(i => i.checked));
    }
    function maybeAutoUnlockDay() {
        if (lockModeEnabled && dayFullyComplete()) {
            applyLockMode(false, true);
            syncStatus.innerHTML = '¡Día completo! Bloqueos desactivados';
            setTimeout(() => { if (syncStatus.innerHTML.startsWith('¡Día completo')) syncStatus.innerHTML = ''; }, 3000);
        }
    }

    function queueSave() {
        isDirty = true;
        clearTimeout(saveTimeout);
        saveTimeout = setTimeout(saveWidgets, 300);
        refreshBlockedStates(); // cualquier edición puede abrir/bloquear pasos
    }

    function saveWidgets(force) {
        if (!cloudSyncHealthy) return; // sin nube confirmada: no pisar datos remotos
        // Anti-revert: si hay un snapshot remoto sin aplicar (usuario ocupado o
        // ventana anti-lag), el DOM local puede estar OBSOLETO respecto al
        // servidor. No empujarlo: sobrescribiría cambios más nuevos del teléfono.
        if (unappliedRemote) return;
        // Coalescing: si ya hay un guardado viajando, encadenar otro al aterrizar.
        if (saveInFlight) { saveQueuedAfter = true; return; }
        const newWidgets = collectWidgetsFromDom();

        // Dirty-check: solo guardar si el estado del DOM difiere de lo último
        // guardado. Evita escrituras fantasma por ResizeObserver, clics sin
        // arrastre, o saves en cadena sin cambios reales.
        const newJson = stableBlockJSON(newWidgets);
        if (!force && newJson === lastSavedJson) {
            isDirty = false;
            return;
        }

        // Set optimista ANTES de enviar: garantiza que el eco de nuestro propio
        // storage.set quede suprimido aunque onChanged llegue antes que la
        // respuesta. Si el guardado falla, se revierte para permitir reintento.
        const previousJson = lastSavedJson;
        lastSavedJson = newJson;
        isDirty = false;
        saveInFlight = true;

        syncStatus.innerHTML = 'Guardando...';
        chrome.runtime.sendMessage({ action: 'saveDayPlanner', date: effectiveDate, dates: isMultiDay ? targetDates : null, blocks: newWidgets, lockMode: lockModeEnabled }, (res) => {
            saveInFlight = false;
            if (res && res.success) {
                syncStatus.innerHTML = 'Guardado';
                setTimeout(() => { if(syncStatus.innerHTML === 'Guardado') syncStatus.innerHTML = ''; }, 2000);
                // Ventana anti-lag: ignorar snapshots remotos viejos mientras
                // Firebase propaga nuestra propia escritura.
                suppressRemoteUntil = Date.now() + 1500;
            } else {
                lastSavedJson = previousJson;
                isDirty = true; // seguirá sucio hasta que aterrice bien
                syncStatus.innerHTML = 'Error';
                setTimeout(() => { if (syncStatus.innerHTML === 'Error') syncStatus.innerHTML = ''; }, 2500);
                setTimeout(() => { if (isDirty && !saveInFlight) saveWidgets(); }, 2000); // reintento silencioso
            }
            // Encadenar ediciones que llegaron durante el vuelo / remotos aplazados.
            if (saveQueuedAfter) {
                saveQueuedAfter = false;
                saveWidgets();
            } else if (pendingReload && !isUserBusy()) {
                pendingReload = false;
                loadWidgets();
            }
        });
    }

    // Al soltar el foco (blur de título/ítem), aplicar lo que se haya aplazado.
    boardContainer.addEventListener('focusout', () => {
        setTimeout(() => {
            if (pendingReload && !isUserBusy()) {
                pendingReload = false;
                loadWidgets();
            }
        }, 120);
    });

    // Resuelve cajones superpuestos empujándolos hacia abajo (cascada).
    // Estimador determinístico compartido con server.js y DayPlannerScreen.kt
    // para evitar solapamientos en cajones auto-height (height: null/0).
    function estimateWidgetHeight(p) {
        if (p && p.height && p.height > 0) return p.height;
        const w = (p && p.width && p.width > 0) ? p.width : 300;
        const charsPerLine = Math.max(16, Math.floor((w - 76) / 7.5));
        const items = (p && Array.isArray(p.items) && p.items.length) ? p.items : [{ content: '' }];
        const bodyH = items.reduce((sum, it) => {
            const len = String((it && it.content) || '').length;
            const lines = Math.max(1, Math.ceil(len / charsPerLine));
            return sum + Math.max(34, lines * 22 + 12);
        }, 0);
        return Math.max(170, 118 + bodyH);
    }

    function resolveOverlaps(list) {
        const effW = p => (p.width && p.width > 0) ? p.width : 300;
        const effH = p => estimateWidgetHeight(p);
        const GAP = 24;
        const sorted = list.slice().sort((a, b) => (a.y || 0) - (b.y || 0) || (a.x || 0) - (b.x || 0));
        const placed = [];
        const resolvedMap = {};
        for (const w of sorted) {
            let newY = w.y || 0;
            let guard = 0;
            while (guard++ < 100) {
                let collider = null;
                let maxBottom = -Infinity;
                for (const p of placed) {
                    if (w.x < p.x + effW(p) && w.x + effW(w) > p.x &&
                        newY < p.y + effH(p) && newY + effH(w) > p.y) {
                        const bottom = p.y + effH(p);
                        if (bottom > maxBottom) { maxBottom = bottom; collider = p; }
                    }
                }
                if (!collider) break;
                newY = collider.y + effH(collider) + GAP;
            }
            const resolved = Object.assign({}, w, { y: newY });
            placed.push(resolved);
            resolvedMap[w.id] = resolved;
        }
        return list.map(w => resolvedMap[w.id] || w);
    }

    // ================================================================
    // Orden inicial del modo Kanban según las flechas (jerarquía):
    // orden topológico estable — un cajón va antes si otro apunta hacia él
    // (padre→hijo, origen→destino, cualquier tipo de conexión).
    // Desempate por la X actual; los ciclos caen al final conservando su X.
    // IMPORTANTE: solo devuelve una lista nueva — NUNCA muta w.x ni dispara
    // guardado. El layout Kanban es flex (ignora left/top), así que con
    // reordenar el array basta y las posiciones del lienzo quedan intactas.
    // ================================================================
    function computeHierarchyOrder(list) {
        const ids = list.map(w => w.id);
        const idSet = new Set(ids);
        const indeg = {};
        const adj = {};
        ids.forEach(id => { indeg[id] = 0; adj[id] = []; });
        list.forEach(w => {
            const conns = (widgetMeta[w.id] && widgetMeta[w.id].connections) || [];
            conns.forEach(c => {
                if (!c || !idSet.has(c.targetId) || c.targetId === w.id) return;
                adj[w.id].push(c.targetId);
                indeg[c.targetId] += 1;
            });
        });
        const posById = {};
        [...list].sort((a, b) => (a.x || 0) - (b.x || 0)).forEach((w, i) => { posById[w.id] = i; });
        const ready = ids.filter(id => indeg[id] === 0).sort((a, b) => posById[a] - posById[b]);
        const result = [];
        const done = new Set();
        while (ready.length) {
            const id = ready.shift();
            if (done.has(id)) continue;
            done.add(id);
            result.push(list.find(w => w.id === id));
            adj[id].forEach(t => {
                indeg[t] -= 1;
                if (indeg[t] === 0 && !done.has(t)) ready.push(t);
            });
            ready.sort((a, b) => posById[a] - posById[b]);
        }
        list.forEach(w => { if (!done.has(w.id)) result.push(w); });
        return result;
    }

    // Confirmación estilizada dentro de la página (nada de alerts nativos)
    function showConfirmDialog(message, onOk) {
        const ov = document.getElementById('confirm-overlay');
        const msg = document.getElementById('confirm-message');
        const ok = document.getElementById('btn-confirm-ok');
        const cancel = document.getElementById('btn-confirm-cancel');
        if (!ov || !msg || !ok || !cancel) { if (confirm(message)) onOk(); return; }
        msg.textContent = message;
        ov.classList.remove('hidden');
        const close = () => {
            ov.classList.add('hidden');
            ok.onclick = null; cancel.onclick = null; ov.onclick = null;
        };
        ok.onclick = () => { close(); onOk(); };
        cancel.onclick = close;
        ov.onclick = (e) => { if (e.target === ov) close(); };
    }

    // ================================================================
    // LÍNEAS FUNCIONALES — mismas reglas que la app Android:
    // - SOLO los cajones checklist participan del bloqueo.
    // - FLOW: flujo estricto. El checklist destino se bloquea hasta que el
    //   checklist anterior esté 100% completo.
    // - DEPENDENCY: se bloquea hasta que el anterior tenga al menos UNA casilla.
    // - HIERARCHY: no bloquea; al completar 100% el padre, auto-marca hijos.
    // - Cajones NO-checklist (numerado/viñetas/texto) son TRANSPARENTES en la
    //   cadena: nunca se bloquean y el bloqueo "salta" a través de ellos hasta
    //   el checklist previo (checklist → numerado → checklist = el último
    //   depende del primero, el numerado queda libre).
    // - Un origen SIN ítems nunca bloquea (evita flujos trabados).
    // El estado se lee EN VIVO del DOM (fuente de verdad durante la edición),
    // así agregar/borrar ítems o marcar casillas actualiza candados al instante.
    // ================================================================
    function isBlockingWidgetType(t) {
        return t === 'checklist';
    }

    function getWidgetRuntimeState(id) {
        const el = boardContainer.querySelector(`.widget-card[data-id="${id}"]`);
        if (el) {
            const items = [];
            el.querySelectorAll('.widget-item').forEach(itemEl => {
                const content = itemEl.querySelector('.item-content').textContent;
                const checked = itemEl.querySelector('input[type="checkbox"]')?.checked || false;
                if (content.trim() !== '') items.push({ content, checked });
            });
            return { type: el.getAttribute('data-type'), items };
        }
        const w = Array.isArray(widgets) ? widgets.find(x => x.id === id) : null;
        if (!w) return null;
        return { type: w.type, items: Array.isArray(w.items) ? w.items : [] };
    }

    function computeBlockedState(targetId) {
        if (!lockModeEnabled) return false; // modo construcción: sin candados
        const target = getWidgetRuntimeState(targetId);
        if (!target || !isBlockingWidgetType(target.type)) return false;
        return upstreamBlocks(targetId, new Set());
    }

    function upstreamBlocks(targetId, seen) {
        if (seen.has(targetId)) return false; // ciclo
        seen.add(targetId);
        if (!Array.isArray(widgets)) return false;
        return widgets.some(src => {
            if (!src.id || src.id === targetId) return false;
            const conns = (widgetMeta[src.id] && widgetMeta[src.id].connections) || [];
            return conns.some(c => {
                if (!c || c.targetId !== targetId || c.type === 'DECOR') return false;
                const srcState = getWidgetRuntimeState(src.id);
                if (!srcState) return false;
                // Origen cable (no-checklist): subir hasta el checklist que gobierna
                if (!isBlockingWidgetType(srcState.type)) {
                    return upstreamBlocks(src.id, seen);
                }
                // Umbral fijado por el PRIMER checklist aguas arriba y el tipo de ESA arista
                if (c.type !== 'FLOW' && c.type !== 'DEPENDENCY') return false;
                const total = srcState.items.length;
                if (total === 0) return false;
                const done = srcState.items.filter(i => i.checked).length;
                return c.type === 'FLOW' ? done < total : done === 0;
            });
        });
    }

    function refreshBlockedStates() {
        boardContainer.querySelectorAll('.widget-card').forEach(el => {
            const blocked = computeBlockedState(el.getAttribute('data-id'));
            el.classList.toggle('widget-blocked', blocked);
            el.querySelectorAll('input[type="checkbox"], .add-item-btn, .widget-title').forEach(ctrl => {
                ctrl.disabled = blocked;
            });
            el.querySelectorAll('.item-content').forEach(ce => {
                ce.setAttribute('contenteditable', blocked ? 'false' : 'true');
            });
            let ov = el.querySelector('.widget-lock-overlay');
            if (blocked && !ov) {
                ov = document.createElement('div');
                ov.className = 'widget-lock-overlay';
                ov.innerHTML =
                    '<svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="4" y="11" width="16" height="10" rx="2"></rect><path d="M8 11V7a4 4 0 0 1 8 0v4"></path></svg>' +
                    '<span>Completa la tarea anterior</span>';
                el.appendChild(ov);
            } else if (!blocked && ov) {
                ov.remove();
            }
        });
    }

    // Sincroniza los ítems del modelo con el DOM vivo (el DOM manda durante
    // la edición: ítems nuevos por Enter, borrados, texto, checks)
    function syncItemsFromDom(widgetId) {
        const el = boardContainer.querySelector(`.widget-card[data-id="${widgetId}"]`);
        const w = Array.isArray(widgets) ? widgets.find(x => x.id === widgetId) : null;
        if (!el || !w) return;
        const domItems = [];
        el.querySelectorAll('.widget-item').forEach(itemEl => {
            const content = itemEl.querySelector('.item-content').textContent;
            const checked = itemEl.querySelector('input[type="checkbox"]')?.checked || false;
            if (content.trim() !== '') domItems.push({ content, checked });
        });
        w.items = domItems;
    }

    function handleHierarchyAutoCheck(startId) {
        // Señal BIDIRECCIONAL por HIERARCHY: al 100% marca a los hijos en cascada;
        // si el padre baja del 100%, DESMARCA a los hijos completos (y así recursivo).
        // Los NO-checklist son CABLES que la señal cruza; DECOR corta.
        let dirty = false;
        const seen = new Set();
        function signalFrom(id, complete) {
            if (seen.has(id)) return; // ciclo
            seen.add(id);
            const w = widgets.find(x => x.id === id);
            if (!w) return;
            const meta = widgetMeta[id];
            if (!meta || !Array.isArray(meta.connections)) return;
            meta.connections.forEach(c => {
                if (!c || c.targetId === id || c.type === 'DECOR') return;
                const t = widgets.find(x => x.id === c.targetId);
                if (!t) return;
                if (isBlockingWidgetType(t.type)) {
                    if (c.type !== 'HIERARCHY') return; // gate, no propaga auto-marcado
                    syncItemsFromDom(c.targetId);
                    if (!Array.isArray(t.items) || !t.items.length) return;
                    const tComplete = t.items.every(i => i.checked);
                    if (complete && !tComplete) {
                        t.items.forEach(i => { i.checked = true; });
                        dirty = true;
                    } else if (!complete && tComplete) {
                        t.items.forEach(i => { i.checked = false; });
                        dirty = true;
                    }
                    signalFrom(c.targetId, complete); // cascada con el estado del padre
                } else {
                    signalFrom(c.targetId, complete); // cable: la señal lo cruza
                }
            });
        }
        const startW = widgets.find(x => x.id === startId);
        if (!startW || !isBlockingWidgetType(startW.type)) return;
        syncItemsFromDom(startId);
        if (!Array.isArray(startW.items) || !startW.items.length) return;
        signalFrom(startId, startW.items.every(i => i.checked));
        if (dirty) {
            renderBoard();
            queueSave();
            maybeAutoUnlockDay();
        }
    }

    function renderBoard() {
        boardContainer.innerHTML = '';
        if (!Array.isArray(widgets)) {
            widgets = Object.values(widgets || {});
        }

        // Auto-resolución de solapamientos sobre los datos compartidos y
        // persistencia del resultado (cura la data heredada con overlap).
        const before = widgets.map(w => [w.id, w.x || 0, w.y || 0]);
        widgets = resolveOverlaps(widgets);
        const after = widgets.map(w => [w.id, w.x || 0, w.y || 0]);
        if (JSON.stringify(before) !== JSON.stringify(after)) {
            queueSave();
        }

        ensureSvgLayer();
        // El innerHTML anterior eliminó popover/toolbar del DOM: invalidar referencias
        propsPopover = null;
        connToolbar = null;
        hideConnToolbar();
        closePropsPopover();

        if (isListMode) {
            // Orden inicial por jerarquía (solo al entrar al modo / cargar página):
            // reordena el array para el flex del Kanban, sin tocar coordenadas.
            if (pendingKanbanOrder) {
                pendingKanbanOrder = false;
                widgets = computeHierarchyOrder(widgets);
            } else {
                // Sort by X coordinate for Kanban mode
                widgets.sort((a, b) => (a.x || 0) - (b.x || 0));
            }
        }

        widgets.forEach(widgetData => {
            appendWidgetToDOM(widgetData);
        });

        if (isListMode) applyListModeZoom();
        renderConnections();
        refreshBlockedStates();
    }

    function appendWidgetToDOM(widgetData) {
        const clone = widgetTemplate.content.cloneNode(true);
        const widgetEl = clone.querySelector('.widget-card');
        const titleEl = clone.querySelector('.widget-title');
        const deleteBtn = clone.querySelector('.widget-delete');
        const duplicateBtn = clone.querySelector('.widget-duplicate');
        const copyBtn = clone.querySelector('.widget-copy-block');
        const bodyEl = clone.querySelector('.widget-body');
        const addItemBtn = clone.querySelector('.add-item-btn');
        const dragHandle = clone.querySelector('.widget-drag-handle');
        const propsBtn = clone.querySelector('.widget-props-btn');

        const wType = normalizeWidgetType(widgetData.type);
        widgetEl.setAttribute('data-id', widgetData.id || 'w_' + Date.now());
        widgetEl.setAttribute('data-type', wType);
        widgetEl.style.left = (widgetData.x || 50) + 'px';
        widgetEl.style.top = (widgetData.y || 50) + 'px';
        if (widgetData.width) widgetEl.style.width = widgetData.width + 'px';
        if (widgetData.height) widgetEl.style.height = widgetData.height + 'px';

        titleEl.value = widgetData.title || '';
        applyWidgetVisuals(widgetEl, getMeta(widgetData.id));

        // Popover de propiedades (color, prioridad, hora)
        propsBtn.addEventListener('click', (e) => {
            e.stopPropagation();
            openPropsPopover(widgetEl, widgetData.id);
        });

        // Puertos de conexión: arrastrar para conectar con otro cajón,
        // respetando el lado exacto de origen y destino.
        widgetEl.querySelectorAll('.widget-port').forEach(port => {
            port.addEventListener('mousedown', (e) => {
                if (boardContainer.classList.contains('list-mode')) return;
                e.stopPropagation();
                e.preventDefault();
                const side = ['top', 'right', 'bottom', 'left'].find(s => port.classList.contains('port-' + s)) || 'right';
                startConnect(widgetData.id, e, side);
            });
        });

        // Trigger save when user resizes the widget (ignore initial render)
        let initialResize = true;
        const ro = new ResizeObserver(() => {
            if (initialResize) {
                initialResize = false;
                return;
            }
            scheduleConnectionsUpdate();
            queueSave();
        });
        ro.observe(widgetEl);

        // Freeform 2D Dragging Logic with Sliding Collision Detection
        let isDraggingWidget = false;
        let startX, startY, currentLeft, currentTop;
        let dragStartsOverlapping = false;

        dragHandle.addEventListener('mousedown', (e) => {
            if (boardContainer.classList.contains('list-mode')) return; // Disabled in Kanban mode
            isDraggingWidget = true;
            widgetEl.classList.add('dragging');
            startX = e.clientX;
            startY = e.clientY;
            currentLeft = parseInt(widgetEl.style.left) || 0;
            currentTop = parseInt(widgetEl.style.top) || 0;
            // Si la tarjeta YA nace superpuesta con otra, permitir movimiento
            // libre durante este arrastre para que pueda escapar del atasco.
            const myRect = { left: currentLeft, top: currentTop, right: currentLeft + widgetEl.offsetWidth, bottom: currentTop + widgetEl.offsetHeight };
            dragStartsOverlapping = Array.from(boardContainer.querySelectorAll('.widget-card')).some(other => {
                if (other === widgetEl) return false;
                const oRect = {
                    left: parseInt(other.style.left) || 0,
                    top: parseInt(other.style.top) || 0,
                    right: (parseInt(other.style.left) || 0) + other.offsetWidth,
                    bottom: (parseInt(other.style.top) || 0) + other.offsetHeight
                };
                return !(myRect.right <= oRect.left || myRect.left >= oRect.right || myRect.bottom <= oRect.top || myRect.top >= oRect.bottom);
            });
            e.preventDefault();
        });

        document.addEventListener('mousemove', (e) => {
            if (!isDraggingWidget) return;
            // Convertir delta de pantalla a unidades de lienzo (zoom-aware)
            const dx = (e.clientX - startX) / zoomLevel;
            const dy = (e.clientY - startY) / zoomLevel;
            
            startX = e.clientX;
            startY = e.clientY;
            
            let newLeft = currentLeft + dx;
            let newTop = currentTop + dy;
            
            if (newLeft < 0) newLeft = 0;
            if (newTop < 0) newTop = 0;

            if (dragStartsOverlapping) {
                // Escape de atasco: sin restricciones hasta separarla.
                currentLeft = Math.max(0, newLeft);
                currentTop = Math.max(0, newTop);
                widgetEl.style.left = currentLeft + 'px';
                widgetEl.style.top = currentTop + 'px';
                scheduleConnectionsUpdate();
                return;
            }

            const others = Array.from(boardContainer.querySelectorAll('.widget-card')).filter(w => w !== widgetEl);
            
            let canMoveX = true;
            let canMoveY = true;

            const rectX = { left: newLeft, top: currentTop, right: newLeft + widgetEl.offsetWidth, bottom: currentTop + widgetEl.offsetHeight };
            const rectY = { left: currentLeft, top: newTop, right: currentLeft + widgetEl.offsetWidth, bottom: newTop + widgetEl.offsetHeight };

            for (let other of others) {
                const oRect = {
                    left: parseInt(other.style.left) || 0,
                    top: parseInt(other.style.top) || 0,
                    right: (parseInt(other.style.left) || 0) + other.offsetWidth,
                    bottom: (parseInt(other.style.top) || 0) + other.offsetHeight
                };
                
                if (!(rectX.right <= oRect.left || rectX.left >= oRect.right || rectX.bottom <= oRect.top || rectX.top >= oRect.bottom)) {
                    canMoveX = false;
                }
                if (!(rectY.right <= oRect.left || rectY.left >= oRect.right || rectY.bottom <= oRect.top || rectY.top >= oRect.bottom)) {
                    canMoveY = false;
                }
            }

            if (canMoveX) currentLeft = newLeft;
            if (canMoveY) currentTop = newTop;
            
            widgetEl.style.left = currentLeft + 'px';
            widgetEl.style.top = currentTop + 'px';
            scheduleConnectionsUpdate();
        });

        document.addEventListener('mouseup', () => {
            if (isDraggingWidget) {
                isDraggingWidget = false;
                widgetEl.classList.remove('dragging');
                queueSave();
            }
        });

        // Kanban Controls
        const btnLeft = clone.querySelector('.kanban-left');
        const btnRight = clone.querySelector('.kanban-right');

        btnLeft.addEventListener('click', () => {
            const prev = widgetEl.previousElementSibling;
            if (prev && prev.classList.contains('widget-card')) {
                // Swap x coordinates so the order is saved properly
                const tempX = widgetEl.style.left;
                widgetEl.style.left = prev.style.left;
                prev.style.left = tempX;
                boardContainer.insertBefore(widgetEl, prev);
                queueSave();
            }
        });

        btnRight.addEventListener('click', () => {
            const next = widgetEl.nextElementSibling;
            if (next && next.classList.contains('widget-card')) {
                const tempX = widgetEl.style.left;
                widgetEl.style.left = next.style.left;
                next.style.left = tempX;
                boardContainer.insertBefore(next, widgetEl);
                queueSave();
            }
        });

        // Other Widget Events
        titleEl.addEventListener('input', queueSave);
        deleteBtn.addEventListener('click', () => {
            showConfirmDialog('¿Eliminar este cajón completo?', () => {
                purgeWidgetReferences(widgetData.id);
                widgetEl.remove();
                scheduleConnectionsUpdate();
                queueSave();
            });
        });
        duplicateBtn.addEventListener('click', () => {
            duplicateWidget(widgetData.id);
        });
        copyBtn.addEventListener('click', () => {
            copyWidgetData(widgetData.id);
        });
        
        addItemBtn.addEventListener('click', () => {
            const curType = normalizeWidgetType(widgetEl.getAttribute('data-type') || widgetData.type);
            appendItemToWidget(bodyEl, { content: '', checked: false }, curType);
            reindexItems(bodyEl, curType); // numerado: seguir la secuencia, no reiniciar en 1
            const lastContent = bodyEl.lastElementChild.querySelector('.item-content');
            lastContent.focus();
            queueSave();
        });

        // Render existing items
        renderWidgetItems(bodyEl, widgetData.items || [], wType);

        boardContainer.appendChild(widgetEl);
    }

    function renderWidgetItems(bodyEl, items, type) {
        bodyEl.innerHTML = '';
        items.forEach((item, index) => {
            appendItemToWidget(bodyEl, item, type, index + 1);
        });
    }

    // Decodifica contenido legado guardado como HTML (entidades, <br>, etc.)
    // a texto plano. Una sola vez por carga; de ahí en adelante todo es texto.
    function decodeLegacyText(str) {
        if (!str) return '';
        if (!/[&<]/.test(str)) return str;
        const tmp = document.createElement('div');
        tmp.innerHTML = str;
        return tmp.textContent;
    }

    function appendItemToWidget(bodyEl, itemData, type, index = 1) {
        const clone = itemTemplate.content.cloneNode(true);
        const itemEl = clone.querySelector('.widget-item');
        const prefixEl = clone.querySelector('.item-prefix');
        const contentEl = clone.querySelector('.item-content');
        const deleteBtn = clone.querySelector('.item-delete');
        const upBtn = clone.querySelector('.item-up');
        const downBtn = clone.querySelector('.item-down');

        contentEl.textContent = decodeLegacyText(itemData.content);
        
        if (type === 'checklist') {
            const cb = document.createElement('input');
            cb.type = 'checkbox';
            cb.checked = itemData.checked || false;
            cb.addEventListener('change', () => {
                // Sincronizar también los DATOS (la lógica de bloqueos/jerarquía
                // lee del modelo, no del DOM)
                itemData.checked = cb.checked;
                if (cb.checked) contentEl.classList.add('checked');
                else contentEl.classList.remove('checked');
                const cardEl = cb.closest('.widget-card');
                if (cardEl) {
                    // Bidireccional: marca hijos al 100%, los desmarca al bajar
                    handleHierarchyAutoCheck(cardEl.getAttribute('data-id'));
                }
                refreshBlockedStates();
                queueSave();
                maybeAutoUnlockDay();
            });
            if (cb.checked) contentEl.classList.add('checked');
            prefixEl.appendChild(cb);
        } else if (type === 'numbered') {
            prefixEl.textContent = `${index}.`;
            prefixEl.style.fontWeight = 'bold';
            prefixEl.style.marginRight = '4px';
        } else if (type === 'bullets') {
            prefixEl.innerHTML = '&bull;';
            prefixEl.style.fontSize = '1.2rem';
            prefixEl.style.marginRight = '4px';
        } else {
            prefixEl.innerHTML = '';
        }

        contentEl.addEventListener('input', queueSave);
        contentEl.addEventListener('keydown', (e) => {
            if (e.key === 'Enter' && !e.shiftKey) {
                e.preventDefault();
                appendItemToWidget(bodyEl, { content: '', checked: false }, type);
                const nextItem = itemEl.nextElementSibling;
                if (nextItem) {
                    bodyEl.insertBefore(nextItem, itemEl.nextSibling);
                    nextItem.querySelector('.item-content').focus();
                    reindexItems(bodyEl, type);
                }
                queueSave();
            } else if (e.key === 'Backspace' && contentEl.textContent === '') {
                e.preventDefault();
                const prev = itemEl.previousElementSibling;
                itemEl.remove();
                if (prev) {
                    const prevContent = prev.querySelector('.item-content');
                    prevContent.focus();
                    const range = document.createRange();
                    const sel = window.getSelection();
                    range.selectNodeContents(prevContent);
                    range.collapse(false);
                    sel.removeAllRanges();
                    sel.addRange(range);
                }
                reindexItems(bodyEl, type);
                queueSave();
            }
        });

        deleteBtn.addEventListener('click', () => {
            itemEl.remove();
            reindexItems(bodyEl, type);
            queueSave();
        });

        upBtn.addEventListener('click', () => {
            const prev = itemEl.previousElementSibling;
            if (prev) {
                bodyEl.insertBefore(itemEl, prev);
                reindexItems(bodyEl, type);
                queueSave();
            }
        });

        downBtn.addEventListener('click', () => {
            const next = itemEl.nextElementSibling;
            if (next) {
                bodyEl.insertBefore(next, itemEl);
                reindexItems(bodyEl, type);
                queueSave();
            }
        });

        // Item Vertical HTML5 Drag & Drop within Widget
        itemEl.addEventListener('dragstart', (e) => {
            e.stopPropagation();
            draggedItem = itemEl;
            itemEl.classList.add('dragging');
            e.dataTransfer.effectAllowed = 'move';
        });

        itemEl.addEventListener('dragend', (e) => {
            e.stopPropagation();
            if(draggedItem) draggedItem.classList.remove('dragging');
            draggedItem = null;
            reindexItems(bodyEl, type);
            queueSave();
        });

        itemEl.addEventListener('dragover', (e) => {
            e.preventDefault();
            e.stopPropagation();
            if (!draggedItem || draggedItem === itemEl) return;
            if (itemEl.parentElement !== draggedItem.parentElement) return;

            const rect = itemEl.getBoundingClientRect();
            const midpoint = rect.top + rect.height / 2;
            if (e.clientY < midpoint) {
                bodyEl.insertBefore(draggedItem, itemEl);
            } else {
                bodyEl.insertBefore(draggedItem, itemEl.nextSibling);
            }
        });

        bodyEl.appendChild(itemEl);
    }

    function reindexItems(bodyEl, type) {
        if (type !== 'numbered') return;
        const items = bodyEl.querySelectorAll('.widget-item');
        items.forEach((item, i) => {
            const prefix = item.querySelector('.item-prefix');
            if (prefix) prefix.textContent = `${i + 1}.`;
        });
    }

    // ================================================================
    // Visuales del cajón según metadatos (color, prioridad, hora)
    // ================================================================
    function applyWidgetVisuals(widgetEl, meta) {
        if (!meta) return;
        if (meta.color) {
            widgetEl.classList.add('has-color');
            widgetEl.style.setProperty('--widget-color', meta.color);
        } else {
            widgetEl.classList.remove('has-color');
            widgetEl.style.removeProperty('--widget-color');
        }
        const badge = widgetEl.querySelector('.priority-badge');
        if (badge) {
            badge.classList.toggle('visible', !!meta.priority && meta.priority !== 'none');
            badge.classList.remove('low', 'medium', 'high');
            if (meta.priority && meta.priority !== 'none') badge.classList.add(meta.priority);
        }
        const recurrenceBadge = widgetEl.querySelector('.recurrence-badge');
        if (recurrenceBadge) {
            const isRecurring = meta.recurrence && meta.recurrence !== 'once';
            recurrenceBadge.classList.toggle('visible', isRecurring);
            recurrenceBadge.classList.remove('badge-daily', 'badge-weekly');
            if (isRecurring) {
                recurrenceBadge.classList.add('badge-' + meta.recurrence);
                recurrenceBadge.innerHTML = meta.recurrence === 'daily'
                    ? '<svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><polyline points="23 4 23 10 17 10"></polyline><path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10"></path></svg> Diario'
                    : '<svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><polyline points="23 4 23 10 17 10"></polyline><path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10"></path></svg> Semanal';
                recurrenceBadge.title = meta.recurrence === 'daily'
                    ? `Diario: ${meta.recurrenceStart || ''} → ${meta.recurrenceEnd || 'sin fin'}`
                    : `Semanal: ${meta.recurrenceStart || ''} → ${meta.recurrenceEnd || 'sin fin'}`;
            }
        }
        const chip = widgetEl.querySelector('.widget-time-chip');
        if (chip) {
            chip.classList.toggle('visible', !!meta.time);
            chip.textContent = meta.time || '';
        }
    }

    function purgeWidgetReferences(id) {
        delete widgetMeta[id];
        Object.keys(widgetMeta).forEach(k => {
            widgetMeta[k].connections = widgetMeta[k].connections.filter(c => c.targetId !== id);
        });
        if (selectedConn && (selectedConn.source === id || selectedConn.target === id)) {
            selectedConn = null;
            hideConnToolbar();
        }
    }

    // ================================================================
    // Popover de propiedades (instancia única, anclada al lienzo)
    // ================================================================
    let propsTargetId = null;
    let propsTargetEl = null;

    function buildPropsPopover() {
        propsPopover = document.createElement('div');
        propsPopover.className = 'widget-props-popover hidden';
        propsPopover.addEventListener('click', e => e.stopPropagation());

        const colorLabel = document.createElement('div');
        colorLabel.className = 'props-label';
        colorLabel.textContent = 'Color';
        const colorRow = document.createElement('div');
        colorRow.className = 'props-row';
        const noneSwatch = document.createElement('div');
        noneSwatch.className = 'color-swatch swatch-none';
        noneSwatch.title = 'Sin color';
        noneSwatch.setAttribute('data-color', '');
        colorRow.appendChild(noneSwatch);
        PALETTE.forEach(c => {
            const s = document.createElement('div');
            s.className = 'color-swatch';
            s.style.background = c;
            s.setAttribute('data-color', c);
            colorRow.appendChild(s);
        });
        colorRow.addEventListener('click', (e) => {
            const sw = e.target.closest('.color-swatch');
            if (!sw) return;
            e.stopPropagation();
            getMeta(propsTargetId).color = sw.getAttribute('data-color') || null;
            applyWidgetVisuals(propsTargetEl, getMeta(propsTargetId));
            refreshPropsActive();
            queueSave();
        });

        const prioLabel = document.createElement('div');
        prioLabel.className = 'props-label';
        prioLabel.textContent = 'Prioridad';
        const prioSelect = document.createElement('select');
        [['none', 'Normal'], ['low', 'Baja'], ['medium', 'Media'], ['high', 'Alta']].forEach(([v, t]) => {
            const o = document.createElement('option');
            o.value = v;
            o.textContent = t;
            prioSelect.appendChild(o);
        });
        prioSelect.addEventListener('click', e => e.stopPropagation());
        prioSelect.addEventListener('change', () => {
            getMeta(propsTargetId).priority = prioSelect.value;
            applyWidgetVisuals(propsTargetEl, getMeta(propsTargetId));
            queueSave();
        });

        const timeLabel = document.createElement('div');
        timeLabel.className = 'props-label';
        timeLabel.textContent = 'Hora';
        const timeInput = document.createElement('input');
        timeInput.type = 'time';
        timeInput.addEventListener('click', e => e.stopPropagation());
        timeInput.addEventListener('change', () => {
            getMeta(propsTargetId).time = timeInput.value || '';
            applyWidgetVisuals(propsTargetEl, getMeta(propsTargetId));
            queueSave();
        });

        const recLabel = document.createElement('div');
        recLabel.className = 'props-label';
        recLabel.textContent = 'Recurrencia';
        const recSelect = document.createElement('select');
        [['once', 'Una vez'], ['daily', 'Diario'], ['weekly', 'Semanal']].forEach(([v, t]) => {
            const o = document.createElement('option');
            o.value = v;
            o.textContent = t;
            recSelect.appendChild(o);
        });
        recSelect.addEventListener('click', e => e.stopPropagation());
        recSelect.addEventListener('change', () => {
            const meta = getMeta(propsTargetId);
            meta.recurrence = recSelect.value;
            if (recSelect.value === 'weekly') {
                const d = new Date(effectiveDate);
                const day = d.getDay();
                const monday = new Date(d);
                monday.setDate(d.getDate() - ((day + 6) % 7));
                const sunday = new Date(monday);
                sunday.setDate(monday.getDate() + 6);
                meta.recurrenceStart = formatDate(monday);
                meta.recurrenceEnd = formatDate(sunday);
            } else if (recSelect.value === 'daily') {
                meta.recurrenceStart = meta.recurrenceStart || effectiveDate;
                if (!meta.recurrenceEnd) {
                    const end = new Date(effectiveDate);
                    end.setDate(end.getDate() + 6);
                    meta.recurrenceEnd = formatDate(end);
                }
            } else {
                meta.recurrenceStart = null;
                meta.recurrenceEnd = null;
            }
            refreshPropsRecurrence();
            queueSave();
        });

        const recDatesRow = document.createElement('div');
        recDatesRow.className = 'props-row rec-dates-row';
        recDatesRow.style.display = 'none';
        const recStartInput = document.createElement('input');
        recStartInput.type = 'date';
        recStartInput.addEventListener('click', e => e.stopPropagation());
        recStartInput.addEventListener('change', () => {
            getMeta(propsTargetId).recurrenceStart = recStartInput.value || null;
            queueSave();
        });
        const recEndInput = document.createElement('input');
        recEndInput.type = 'date';
        recEndInput.addEventListener('click', e => e.stopPropagation());
        recEndInput.addEventListener('change', () => {
            getMeta(propsTargetId).recurrenceEnd = recEndInput.value || null;
            queueSave();
        });
        recDatesRow.appendChild(recStartInput);
        recDatesRow.appendChild(document.createTextNode(' a '));
        recDatesRow.appendChild(recEndInput);

        propsPopover.appendChild(colorLabel);
        propsPopover.appendChild(colorRow);
        propsPopover.appendChild(prioLabel);
        propsPopover.appendChild(prioSelect);
        propsPopover.appendChild(timeLabel);
        propsPopover.appendChild(timeInput);
        propsPopover.appendChild(recLabel);
        propsPopover.appendChild(recSelect);
        propsPopover.appendChild(recDatesRow);
        propsPopover._prio = prioSelect;
        propsPopover._time = timeInput;
        propsPopover._recSelect = recSelect;
        propsPopover._recDatesRow = recDatesRow;
        propsPopover._recStart = recStartInput;
        propsPopover._recEnd = recEndInput;
        boardContainer.appendChild(propsPopover);
    }

    function refreshPropsActive() {
        if (!propsPopover || !propsTargetId) return;
        const current = getMeta(propsTargetId).color || '';
        propsPopover.querySelectorAll('.color-swatch').forEach(sw => {
            sw.classList.toggle('active', sw.getAttribute('data-color') === current);
        });
    }

    function formatDate(d) {
        const y = d.getFullYear();
        const m = String(d.getMonth() + 1).padStart(2, '0');
        const day = String(d.getDate()).padStart(2, '0');
        return `${y}-${m}-${day}`;
    }

    function refreshPropsRecurrence() {
        if (!propsPopover || !propsTargetId) return;
        const meta = getMeta(propsTargetId);
        propsPopover._recSelect.value = meta.recurrence || 'once';
        const showDates = meta.recurrence === 'daily' || meta.recurrence === 'weekly';
        propsPopover._recDatesRow.style.display = showDates ? 'flex' : 'none';
        propsPopover._recStart.value = meta.recurrenceStart || effectiveDate;
        propsPopover._recEnd.value = meta.recurrenceEnd || '';
    }

    function openPropsPopover(widgetEl, id) {
        if (!propsPopover) buildPropsPopover();
        propsTargetId = id;
        propsTargetEl = widgetEl;
        if (selectedConn) { selectedConn = null; hideConnToolbar(); renderConnections(); }
        const meta = getMeta(id);
        propsPopover._prio.value = meta.priority || 'none';
        propsPopover._time.value = meta.time || '';
        refreshPropsActive();
        refreshPropsRecurrence();
        const x = parseInt(widgetEl.style.left) || 0;
        const y = (parseInt(widgetEl.style.top) || 0) + 48;
        // Alinear el borde derecho del popover con el borde derecho del cajón
        // (ahí está el botón de propiedades), no en el lado contrario.
        const w = widgetEl.offsetWidth || 280;
        propsPopover.style.left = (x + w) + 'px';
        propsPopover.style.top = y + 'px';
        propsPopover.style.transform = 'translateX(-100%)';
        propsPopover.classList.remove('hidden');
    }

    function closePropsPopover() {
        if (propsPopover) propsPopover.classList.add('hidden');
        propsTargetId = null;
        propsTargetEl = null;
    }

    // ================================================================
    // Sistema de conexiones (estilo node-editor)
    // ================================================================
    function ensureSvgLayer() {
        svgLayer = document.createElementNS(SVG_NS, 'svg');
        svgLayer.id = 'connections-layer';
        svgLayer.setAttribute('width', '3000');
        svgLayer.setAttribute('height', '3000');
        const defs = document.createElementNS(SVG_NS, 'defs');
        [['arrow-FLOW', '#0366d6'], ['arrow-DEPENDENCY', '#f66a0a']].forEach(([mid, color]) => {
            const marker = document.createElementNS(SVG_NS, 'marker');
            marker.setAttribute('id', mid);
            marker.setAttribute('viewBox', '0 0 10 10');
            marker.setAttribute('refX', '9');
            marker.setAttribute('refY', '5');
            marker.setAttribute('markerWidth', '7');
            marker.setAttribute('markerHeight', '7');
            marker.setAttribute('orient', 'auto-start-reverse');
            const p = document.createElementNS(SVG_NS, 'path');
            p.setAttribute('d', 'M 0 1 L 9 5 L 0 9 z');
            p.setAttribute('fill', color);
            marker.appendChild(p);
            defs.appendChild(marker);
        });
        svgLayer.appendChild(defs);
        boardContainer.insertBefore(svgLayer, boardContainer.firstChild);
    }

    function anchorPointsFor(el) {
        const x = parseInt(el.style.left) || 0;
        const y = parseInt(el.style.top) || 0;
        const w = el.offsetWidth;
        const h = el.offsetHeight;
        return {
            left:   { x: x,         y: y + h / 2, dir: 'h' },
            right:  { x: x + w,     y: y + h / 2, dir: 'h' },
            top:    { x: x + w / 2, y: y,         dir: 'v' },
            bottom: { x: x + w / 2, y: y + h,     dir: 'v' }
        };
    }

    function pickAnchors(srcEl, dstEl) {
        const a = anchorPointsFor(srcEl);
        const b = anchorPointsFor(dstEl);
        const acx = (parseInt(srcEl.style.left) || 0) + srcEl.offsetWidth / 2;
        const acy = (parseInt(srcEl.style.top) || 0) + srcEl.offsetHeight / 2;
        const bcx = (parseInt(dstEl.style.left) || 0) + dstEl.offsetWidth / 2;
        const bcy = (parseInt(dstEl.style.top) || 0) + dstEl.offsetHeight / 2;
        const dx = bcx - acx;
        const dy = bcy - acy;
        if (Math.abs(dx) >= Math.abs(dy)) {
            return dx >= 0 ? [a.right, b.left] : [a.left, b.right];
        }
        return dy >= 0 ? [a.bottom, b.top] : [a.top, b.bottom];
    }

    function pathD(p1, p2) {
        const axisDist = p1.dir === 'h' ? Math.abs(p2.x - p1.x) : Math.abs(p2.y - p1.y);
        const off = Math.max(40, Math.min(180, axisDist * 0.45));
        const sx = Math.sign(p2.x - p1.x) || 1;
        const sy = Math.sign(p2.y - p1.y) || 1;
        const c1 = p1.dir === 'h' ? { x: p1.x + sx * off, y: p1.y } : { x: p1.x, y: p1.y + sy * off };
        const c2 = p2.dir === 'h' ? { x: p2.x - sx * off, y: p2.y } : { x: p2.x, y: p2.y - sy * off };
        return `M ${p1.x} ${p1.y} C ${c1.x} ${c1.y}, ${c2.x} ${c2.y}, ${p2.x} ${p2.y}`;
    }

    function renderConnections() {
        if (!svgLayer || !svgLayer.isConnected) return;
        svgLayer.querySelectorAll('path.connection-line, path.connection-hit').forEach(p => p.remove());
        if (isListMode) return;
        const byId = {};
        boardContainer.querySelectorAll('.widget-card').forEach(el => {
            byId[el.getAttribute('data-id')] = el;
        });
        widgets.forEach(w => {
            const meta = widgetMeta[w.id];
            if (!meta || !Array.isArray(meta.connections)) return;
            meta.connections.forEach(conn => {
                const sourceEl = byId[w.id];
                const targetEl = byId[conn.targetId];
                if (!sourceEl || !targetEl) return;
                // Anclas manuales (from/to) si existen; si no, automático.
                let p1, p2;
                if (conn.from && conn.to && anchorPointsFor(sourceEl)[conn.from] && anchorPointsFor(targetEl)[conn.to]) {
                    p1 = anchorPointsFor(sourceEl)[conn.from];
                    p2 = anchorPointsFor(targetEl)[conn.to];
                } else {
                    [p1, p2] = pickAnchors(sourceEl, targetEl);
                }
                // Gancho de clic ancho e invisible: facilita seleccionar la línea
                // (la visible se dibuja encima; esta solo amplía la zona táctil).
                const hit = document.createElementNS(SVG_NS, 'path');
                hit.setAttribute('d', pathD(p1, p2));
                hit.setAttribute('class', 'connection-hit');
                hit.setAttribute('data-source', w.id);
                hit.setAttribute('data-target', conn.targetId);
                hit.addEventListener('click', (e) => {
                    e.stopPropagation();
                    selectConnection(w.id, conn.targetId);
                });
                svgLayer.appendChild(hit);
                const path = document.createElementNS(SVG_NS, 'path');
                path.setAttribute('d', pathD(p1, p2));
                path.setAttribute('class', `connection-line type-${conn.type}`);
                // HIERARCHY y DECOR van sin punta de flecha
                if (conn.type !== 'HIERARCHY' && conn.type !== 'DECOR') {
                    path.setAttribute('marker-end', `url(#arrow-${conn.type})`);
                }
                path.setAttribute('data-source', w.id);
                path.setAttribute('data-target', conn.targetId);
                if (selectedConn && selectedConn.source === w.id && selectedConn.target === conn.targetId) {
                    path.classList.add('selected');
                }
                path.addEventListener('click', (e) => {
                    e.stopPropagation();
                    selectConnection(w.id, conn.targetId);
                });
                svgLayer.appendChild(path);
            });
        });
        if (selectedConn) positionConnToolbar(getSelectedPath());
    }

    function scheduleConnectionsUpdate() {
        if (connUpdateScheduled) return;
        connUpdateScheduled = true;
        requestAnimationFrame(() => {
            connUpdateScheduled = false;
            renderConnections();
        });
    }

    function addConnection(sourceId, targetId, type, fromSide, toSide) {
        const meta = getMeta(sourceId);
        meta.connections = meta.connections.filter(c => c.targetId !== targetId);
        const conn = { targetId, type };
        if (fromSide) conn.from = fromSide;
        if (toSide) conn.to = toSide;
        meta.connections.push(conn);
        queueSave();
        renderConnections();
    }

    // --- Arrastre desde puerto ---
    function startConnect(sourceId, e, fromSide) {
        if (!svgLayer || !svgLayer.isConnected) ensureSvgLayer();
        closePropsPopover();
        if (selectedConn) { selectedConn = null; hideConnToolbar(); renderConnections(); }
        const temp = document.createElementNS(SVG_NS, 'path');
        temp.setAttribute('class', 'connection-temp');
        svgLayer.appendChild(temp);
        connecting = { sourceId, fromSide: fromSide || null, tempPath: temp, hoverEl: null };
        updateTempPath(e);
    }

    function updateTempPath(e) {
        if (!connecting) return;
        const srcEl = boardContainer.querySelector(`[data-id="${connecting.sourceId}"]`);
        if (!srcEl) return;
        const cur = canvasPoint(e);
        let startAnchor;
        if (connecting.fromSide) {
            startAnchor = anchorPointsFor(srcEl)[connecting.fromSide];
        } else {
            const anchors = anchorPointsFor(srcEl);
            let bestDist = Infinity;
            ['left', 'right', 'top', 'bottom'].forEach(k => {
                const a = anchors[k];
                const d = (a.x - cur.x) ** 2 + (a.y - cur.y) ** 2;
                if (d < bestDist) { bestDist = d; startAnchor = a; }
            });
        }
        // El extremo temporal usa el lado del cursor respecto al lienzo para
        // anticipar el anclaje final.
        connecting.tempPath.setAttribute('d', pathD(startAnchor, { x: cur.x, y: cur.y, dir: startAnchor.dir }));
        const elUnder = document.elementFromPoint(e.clientX, e.clientY);
        const card = elUnder ? elUnder.closest('.widget-card') : null;
        if (connecting.hoverEl && connecting.hoverEl !== card) {
            connecting.hoverEl.classList.remove('connect-target');
            connecting.hoverEl = null;
        }
        if (card && card.getAttribute('data-id') !== connecting.sourceId) {
            card.classList.add('connect-target');
            connecting.hoverEl = card;
        }
    }

    function nearestSideOfCard(card, pt) {
        const anchors = anchorPointsFor(card);
        let best = 'right';
        let bestDist = Infinity;
        ['left', 'right', 'top', 'bottom'].forEach(k => {
            const a = anchors[k];
            const d = (a.x - pt.x) ** 2 + (a.y - pt.y) ** 2;
            if (d < bestDist) { bestDist = d; best = k; }
        });
        return best;
    }

    function finishConnect(e) {
        if (!connecting) return;
        const elUnder = document.elementFromPoint(e.clientX, e.clientY);
        const card = elUnder ? elUnder.closest('.widget-card') : null;
        if (card) {
            const targetId = card.getAttribute('data-id');
            if (targetId !== connecting.sourceId) {
                // Toda línea nace DECORATIVA (neutra): el usuario elige después
                // su función en la barra de la línea. Al fijar un tipo funcional,
                // la línea queda INMUTABLE (solo se elimina borrando el cajón).
                const toSide = nearestSideOfCard(card, canvasPoint(e));
                addConnection(connecting.sourceId, targetId, 'DECOR', connecting.fromSide, toSide);
            }
        }
        if (connecting.hoverEl) connecting.hoverEl.classList.remove('connect-target');
        connecting.tempPath.remove();
        connecting = null;
    }

    document.addEventListener('mousemove', (e) => {
        if (connecting) updateTempPath(e);
    });
    document.addEventListener('mouseup', (e) => {
        if (connecting) finishConnect(e);
    });

    // --- Selección y toolbar de conexión ---
    function getSelectedPath() {
        if (!selectedConn || !svgLayer) return null;
        return svgLayer.querySelector(
            `path.connection-line[data-source="${selectedConn.source}"][data-target="${selectedConn.target}"]`
        );
    }

    function selectConnection(sourceId, targetId) {
        selectedConn = { source: sourceId, target: targetId };
        closePropsPopover();
        renderConnections();
        showConnToolbar();
    }

    function showConnToolbar() {
        const path = getSelectedPath();
        if (!path) return;
        if (!connToolbar) {
            connToolbar = document.createElement('div');
            connToolbar.className = 'connection-toolbar';
            connToolbar.addEventListener('click', e => e.stopPropagation());
            const labels = { FLOW: 'Flujo', DEPENDENCY: 'Depende', HIERARCHY: 'Jerarquía', DECOR: 'Decorativa' };
            CONN_TYPES.forEach(t => {
                const b = document.createElement('button');
                b.className = `tt-${t}`;
                b.textContent = labels[t];
                b.title = `Tipo: ${labels[t]}`;
                b.addEventListener('click', (e) => {
                    e.stopPropagation();
                    setConnectionType(t);
                });
                connToolbar.appendChild(b);
            });
            const del = document.createElement('button');
            del.className = 'conn-delete';
            del.title = 'Eliminar conexión';
            del.innerHTML = '<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><line x1="18" y1="6" x2="6" y2="18"></line><line x1="6" y1="6" x2="18" y2="18"></line></svg>';
            del.addEventListener('click', (e) => {
                e.stopPropagation();
                deleteSelectedConnection();
            });
            connToolbar.appendChild(del);
            boardContainer.appendChild(connToolbar);
        }
        const meta = getMeta(selectedConn.source);
        const conn = meta.connections.find(c => c.targetId === selectedConn.target);
        // CONGELADA únicamente si algún extremo tiene candado
        const locked = !conn || computeBlockedState(selectedConn.source) ||
            computeBlockedState(selectedConn.target);
        const delBtn = connToolbar.querySelector('.conn-delete');
        // RESET SIEMPRE: la barra se reutiliza entre líneas; sin esto, los
        // estilos de "congelada" persistían aunque el cajón ya se desbloqueara.
        if (delBtn) {
            delBtn.style.opacity = '';
            delBtn.style.pointerEvents = '';
            delBtn.title = 'Eliminar conexión';
        }
        connToolbar.querySelectorAll('button:not(.conn-delete)').forEach(b => {
            b.classList.remove('locked-type');
            b.title = `Tipo: ${b.textContent}`;
        });
        if (locked) {
            if (delBtn) {
                delBtn.title = 'No editable: hay un cajón bloqueado en esta línea';
                delBtn.style.opacity = '0.35';
                delBtn.style.pointerEvents = 'none';
            }
            connToolbar.querySelectorAll('button:not(.conn-delete)').forEach(b => {
                b.title = 'No editable: hay un cajón bloqueado en esta línea';
                b.classList.add('locked-type');
            });
        }
        connToolbar.querySelectorAll('button').forEach(b => b.classList.remove('active-type'));
        if (conn) {
            const activeBtn = connToolbar.querySelector(`.tt-${conn.type}`);
            if (activeBtn) activeBtn.classList.add('active-type');
        }
        positionConnToolbar(path);
    }

    function positionConnToolbar(path) {
        if (!connToolbar || !path) return;
        try {
            const len = path.getTotalLength();
            const pt = path.getPointAtLength(len / 2);
            connToolbar.style.left = pt.x + 'px';
            connToolbar.style.top = pt.y + 'px';
            connToolbar.style.transform = `translate(-50%, -140%) scale(${1 / zoomLevel})`;
        } catch (err) { /* path aún no renderizado */ }
    }

    function hideConnToolbar() {
        if (connToolbar) {
            connToolbar.remove();
            connToolbar = null;
        }
    }

    // ¿La línea está congelada? SOLO cuando algún extremo está bloqueado
    // por candado. Sin candados, cualquier línea se puede cambiar o borrar.
    function isLineLocked(sourceId, targetId, conn) {
        if (!conn) return true;
        return !!(computeBlockedState(sourceId) || computeBlockedState(targetId));
    }

    function setConnectionType(type) {
        if (!selectedConn) return;
        const meta = getMeta(selectedConn.source);
        const conn = meta.connections.find(c => c.targetId === selectedConn.target);
        if (!conn) return;
        // REGLA DE INMUTABILIDAD: una línea funcional ya asignada no cambia ni
        // vuelve a decorativa; decorativa con extremo bloqueado tampoco se toca.
        if (isLineLocked(selectedConn.source, selectedConn.target, conn)) return;
        conn.type = type;
        queueSave();
        renderConnections();
        showConnToolbar();
    }

    function deleteSelectedConnection() {
        if (!selectedConn) return;
        const meta = getMeta(selectedConn.source);
        const conn = meta.connections.find(c => c.targetId === selectedConn.target);
        if (isLineLocked(selectedConn.source, selectedConn.target, conn)) return;
        meta.connections = meta.connections.filter(c => c.targetId !== selectedConn.target);
        selectedConn = null;
        hideConnToolbar();
        queueSave();
        renderConnections();
    }

    // --- Listeners globales de selección/cierre ---
    document.addEventListener('click', () => {
        closePropsPopover();
        if (selectedConn) {
            selectedConn = null;
            hideConnToolbar();
            renderConnections();
        }
    });

    document.addEventListener('keydown', (e) => {
        if (e.key === 'Escape') {
            closePropsPopover();
            if (selectedConn) {
                selectedConn = null;
                hideConnToolbar();
                renderConnections();
            }
        }
        if (e.key === 'Delete' && selectedConn) {
            const ae = document.activeElement;
            const editing = ae && (ae.tagName === 'INPUT' || ae.tagName === 'TEXTAREA' || ae.isContentEditable);
            if (!editing) {
                e.preventDefault();
                deleteSelectedConnection();
            }
        }
    });

    init();
});
