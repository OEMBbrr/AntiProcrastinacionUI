// Configuración Global de Firebase para la Extensión (Claves Encriptadas en Runtime)
const FIREBASE_API_KEY = atob("QUl6YVN5Qk53MTJWN21NQ3Q3NlpkUDg5TkVZUXdnX0UydnNoUnRv");
const FIREBASE_DB_URL = "https://antiprocrastinacion-26975-default-rtdb.firebaseio.com";
const WEB_CLIENT_ID = atob("OTI3MTM0MTMwMDUyLTNsbWVsdnZuZnVrMWRnOG83MXZvc2pka2Y4czhrM3A1LmFwcHMuZ29vZ2xldXNlcmNvbnRlbnQuY29t");

let isLocked = false;
let remainingSeconds = 0;
let lockInterval = null;
let parentalEnabled = false;

// V20: Bloqueo cruzado (el teléfono publica esta preferencia en /config)
let crossDeviceLockEnabled = true;

// V20: Modo oscuro (compartido con el teléfono vía /config)
let darkModeEnabled = false;

// V24 (Propuesta 1): Pomodoro sincronizado (compartido con el teléfono vía /config)
let pomodoroEnabled = false;
let pomodoroWorkMinutes = 25;
let pomodoroRestMinutes = 5;
let pomodoroRestCount = 1;
// V24: fases del Pomodoro del enfoque en curso (trabajo/descanso con tiempos absolutos)
let pomodoroPhases = [];
const POMODORO_MAX_WORK_MINUTES = 60;
const POMODORO_MAX_REST_MINUTES = 30;

// V24.1: verificación de dos pasos del Bloqueo Cruzado desde el PC.
// La extensión SOLO solicita el código (status:'requesting'); el TELÉFONO lo genera,
// lo muestra por notificación y lo publica de vuelta (status:'pending' + code).
// La extensión lo lee por polling para compararlo con el que escribe el usuario en el PC,
// pero nunca lo muestra en pantalla: quien lo ve es el usuario en el teléfono.
let pendingAuth = null; // { requestId, code, expiresAt }

// Estado de sesión
let firebaseUid = null;
let firebaseIdToken = null;
let firebaseRefreshToken = null;
let userEmail = null;
let syncKey = null;
// V24.1: nodo del dispositivo adoptado desde el teléfono (target_key publicado
// en device_info/LAN). Garantiza que la extensión escriba EXACTAMENTE en el nodo
// que el teléfono escucha, de modo que el código 2FA siempre llegue.
let pairedTargetKey = null;

// V24: Firebase Anonymous Auth como respaldo (Bug 4 de la auditoría).
// Cuando no hay sesión de Google, se obtiene un token anónimo válido para que
// las operaciones de RTDB cumplan con auth != null. Se guarda en claves propias
// para no contaminar la sesión de Google ni cambiar el targetKey del usuario.
let anonIdToken = null;
let anonRefreshToken = null;
let anonymousAuthInProgress = false;

function ensureAnonymousAuth() {
    if (firebaseIdToken || anonIdToken || anonymousAuthInProgress) return;
    anonymousAuthInProgress = true;
    fetch(`https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=${FIREBASE_API_KEY}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ returnSecureToken: true })
    })
        .then(res => res.json())
        .then(data => {
            anonymousAuthInProgress = false;
            if (data && data.idToken) {
                anonIdToken = data.idToken;
                anonRefreshToken = data.refreshToken || null;
                chrome.storage.local.set({ anonIdToken, anonRefreshToken });
                console.log("ZEN_AUTH: Sesión anónima de Firebase creada como respaldo");
            }
        })
        .catch(() => { anonymousAuthInProgress = false; });
}

async function refreshAnonymousToken() {
    if (!anonRefreshToken) return null;
    try {
        const url = `https://securetoken.googleapis.com/v1/token?key=${FIREBASE_API_KEY}`;
        const res = await fetch(url, {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body: `grant_type=refresh_token&refresh_token=${encodeURIComponent(anonRefreshToken)}`
        });
        const data = await res.json();
        if (data.id_token) {
            anonIdToken = data.id_token;
            if (data.refresh_token) anonRefreshToken = data.refresh_token;
            chrome.storage.local.set({ anonIdToken, anonRefreshToken });
            return anonIdToken;
        }
    } catch (e) {
        console.error("ZEN_AUTH: Error renovando token anónimo:", e);
    }
    return null;
}

function cleanKey(key) {
    if (!key) return "USER_DEFAULT_12345";
    return key.toLowerCase().trim().replace(/[^a-z0-9_]/g, '_');
}

// V24.1: normaliza cualquier categoría a la clave canónica compartida con Android
// ('general' | 'tarea' | 'idea' | 'reflexion'). Tolera mayúsculas y acentos.
function normalizeCategory(raw) {
    const key = String(raw || '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').trim();
    switch (key) {
        case 'tarea': return 'tarea';
        case 'idea': return 'idea';
        case 'reflexion': return 'reflexion';
        default: return 'general';
    }
}

function getTargetKey() {
    if (pairedTargetKey) return cleanKey(pairedTargetKey);
    if (userEmail && userEmail.includes('@')) return cleanKey(userEmail);
    if (syncKey) return cleanKey(syncKey);
    if (firebaseUid) return cleanKey(firebaseUid);
    return "USER_DEFAULT_12345";
}

// V24.1: adopta la clave de nodo que publica el teléfono (device_info o LAN).
function adoptPairedTargetKey(rawKey) {
    if (!rawKey) return false;
    const clean = cleanKey(String(rawKey));
    if (!clean || clean === "USER_DEFAULT_12345") return false;
    if (pairedTargetKey !== clean) {
        pairedTargetKey = clean;
        chrome.storage.local.set({ pairedTargetKey: clean });
        console.log("ZEN_2FA: nodo adoptado del teléfono -> /users/" + clean);
        return true;
    }
    return false;
}

function formatDateStr(d) {
    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    return `${y}-${m}-${day}`;
}

function getMondayOfWeek(dateStr) {
    const d = new Date(dateStr + 'T12:00:00');
    const day = d.getDay();
    const monday = new Date(d);
    monday.setDate(d.getDate() - ((day + 6) % 7));
    return formatDateStr(monday);
}

// V24.1: espera a que el teléfono genere el código y lo publique en /auth_request.
// Lee el nodo repetidamente; cuando aparece status:'pending' + code, lo guarda en
// memoria (la extensión lo conoce pero NO lo muestra; el usuario lo lee del teléfono).
function pollForAuthCode(requestId, expiresAt) {
    let tries = 0;
    const maxTries = 30; // ~30 segundos (1s por intento)
    const timer = setInterval(() => {
        tries++;
        if (tries > maxTries || Date.now() > expiresAt) {
            clearInterval(timer);
            if (pendingAuth && pendingAuth.requestId === requestId && !pendingAuth.code) {
                // Caducó sin que el teléfono respondiera
                pendingAuth = null;
                chrome.storage.local.set({ pendingAuth: null });
            }
            return;
        }
        const target = getTargetKey();
        fetchDb(`/users/${target}/auth_request.json`)
            .then(res => res ? res.json() : null)
            .then(data => {
                if (!data || data.id !== requestId) return;
                if (data.status === 'pending' && data.code) {
                    clearInterval(timer);
                    pendingAuth = { requestId, code: String(data.code).trim(), expiresAt };
                    chrome.storage.local.set({ pendingAuth });
                    console.log("ZEN_2FA: código recibido del teléfono (no se muestra en el PC)");
                } else if (data.status === 'approved') {
                    clearInterval(timer);
                    pendingAuth = null;
                    chrome.storage.local.set({ pendingAuth: null });
                }
            })
            .catch(() => {});
    }, 1000);
}

// Cargar sesión guardada
chrome.storage.local.get(['firebaseUid', 'firebaseIdToken', 'firebaseRefreshToken', 'userEmail', 'syncKey', 'darkModeEnabled', 'crossDeviceLockEnabled', 'anonIdToken', 'anonRefreshToken', 'pomodoroEnabled', 'pomodoroWorkMinutes', 'pomodoroRestMinutes', 'pomodoroRestCount', 'pomodoroPhases', 'pendingAuth', 'pairedTargetKey'], (res) => {
    if (res.firebaseUid) firebaseUid = res.firebaseUid;
    if (res.firebaseIdToken) firebaseIdToken = res.firebaseIdToken;
    if (res.firebaseRefreshToken) firebaseRefreshToken = res.firebaseRefreshToken;
    if (res.userEmail) userEmail = res.userEmail;
    if (res.syncKey) syncKey = res.syncKey;
    if (res.pairedTargetKey) pairedTargetKey = res.pairedTargetKey;
    if (res.anonIdToken) anonIdToken = res.anonIdToken;
    if (res.anonRefreshToken) anonRefreshToken = res.anonRefreshToken;
    if (typeof res.darkModeEnabled === 'boolean') darkModeEnabled = res.darkModeEnabled;
    if (typeof res.crossDeviceLockEnabled === 'boolean') crossDeviceLockEnabled = res.crossDeviceLockEnabled;
    // V24 (Propuesta 1): restaurar ajustes Pomodoro guardados localmente
    if (typeof res.pomodoroEnabled === 'boolean') pomodoroEnabled = res.pomodoroEnabled;
    if (typeof res.pomodoroWorkMinutes === 'number') pomodoroWorkMinutes = res.pomodoroWorkMinutes;
    if (typeof res.pomodoroRestMinutes === 'number') pomodoroRestMinutes = res.pomodoroRestMinutes;
    if (typeof res.pomodoroRestCount === 'number') pomodoroRestCount = res.pomodoroRestCount;
    if (Array.isArray(res.pomodoroPhases)) pomodoroPhases = res.pomodoroPhases;
    if (res.pendingAuth && res.pendingAuth.code && res.pendingAuth.expiresAt > Date.now()) pendingAuth = res.pendingAuth;
    // V24 (Bug 4): si no hay sesión de Google ni token anónimo, crearlo como respaldo.
    if (!firebaseIdToken && !anonIdToken) ensureAnonymousAuth();
    pollFirebaseSync();
});

async function refreshFirebaseToken() {
    if (!firebaseRefreshToken) return null;
    try {
        const url = `https://securetoken.googleapis.com/v1/token?key=${FIREBASE_API_KEY}`;
        const res = await fetch(url, {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body: `grant_type=refresh_token&refresh_token=${encodeURIComponent(firebaseRefreshToken)}`
        });
        const data = await res.json();
        if (data.id_token) {
            firebaseIdToken = data.id_token;
            if (data.refresh_token) firebaseRefreshToken = data.refresh_token;
            if (data.user_id) firebaseUid = data.user_id;
            chrome.storage.local.set({
                firebaseIdToken: firebaseIdToken,
                firebaseRefreshToken: firebaseRefreshToken,
                firebaseUid: firebaseUid
            });
            console.log("ZEN_AUTH: Token de Firebase renovado exitosamente!");
            return firebaseIdToken;
        }
    } catch (e) {
        console.error("ZEN_AUTH: Error renovando token de Firebase:", e);
    }
    return null;
}

/**
 * Traduce una ruta legacy de Firebase RTDB a la Neon API y devuelve una
 * Response con la forma que la extensión espera (objetos keyed por id,
 * pseudo-bloque __lockmode__ en planner, etc.).
 */
const NEON_API_BASE = "https://br-floral-moon-aehdhdsb-api.compute.c-2.us-east-2.aws.neon.tech";

function neonResponse(data, status = 200, statusText = "OK") {
    const isObj = data !== null && typeof data === "object";
    const body = isObj ? JSON.stringify(data) : String(data);
    return new Response(body, {
        status,
        statusText,
        headers: { "Content-Type": isObj ? "application/json" : "text/plain" },
    });
}

async function neonFetch(path, options = {}) {
    const seg = path.replace(/^\/+/, "").replace(/\.json$/, "").split("/").filter(Boolean);
    if (seg[0] !== "users" || seg.length < 3) {
        return neonResponse({ error: "Ruta no soportada" }, 400, "Bad Request");
    }
    const key = encodeURIComponent(seg[1]);
    const res = seg[2];
    const sub = seg[3] ? encodeURIComponent(seg[3]) : null;
    const method = (options.method || "GET").toUpperCase();
    const base = NEON_API_BASE;
    let url = null;
    let body = null;
    let headers = null;

    if (res === "notes") {
        if (!sub && method === "GET") url = `${base}/api/users/${key}/notes`;
        else if (sub && method === "PUT") {
            url = `${base}/api/users/${key}/notes/${sub}`;
            body = options.body;
            headers = { "Content-Type": "application/json" };
        } else if (sub && method === "DELETE") url = `${base}/api/users/${key}/notes/${sub}`;
        else return neonResponse({ error: "notes: método/ruta no soportado" }, 400, "Bad Request");
    } else if (res === "calendar") {
        if (!sub && method === "GET") url = `${base}/api/users/${key}/calendar`;
        else if (sub && method === "PUT") {
            url = `${base}/api/users/${key}/calendar/${sub}`;
            body = options.body;
            headers = { "Content-Type": "application/json" };
        } else if (sub && method === "DELETE") url = `${base}/api/users/${key}/calendar/${sub}`;
        else return neonResponse({ error: "calendar: método/ruta no soportado" }, 400, "Bad Request");
    } else if (res === "planner") {
        if (!sub || !/^\d{4}-\d{2}-\d{2}$/.test(sub)) {
            return neonResponse({ error: "planner: fecha inválida" }, 400, "Bad Request");
        }
        if (method === "GET") {
            url = `${base}/api/users/${key}/planner/${sub}`;
        } else if (method === "PUT") {
            let blocks = [];
            try { blocks = JSON.parse(options.body || "[]"); } catch (e) { blocks = []; }
            if (!Array.isArray(blocks)) blocks = Object.values(blocks).filter(b => b && typeof b === "object");
            const lk = blocks.find(b => b && b.id === "__lockmode__");
            const lockMode = !!(lk && lk.title === "1");
            const widgets = blocks.filter(b => b && typeof b === "object" && b.id && b.id !== "__lockmode__");
            url = `${base}/api/users/${key}/planner/${sub}`;
            body = JSON.stringify({ widgets, lockMode });
            headers = { "Content-Type": "application/json" };
        } else return neonResponse({ error: "planner: método no soportado" }, 400, "Bad Request");
    } else if (res === "config") {
        if (method === "GET") url = `${base}/api/users/${key}/config`;
        else if (sub && method === "PUT") {
            let value = null;
            try { value = JSON.parse(options.body || "null"); } catch (e) { value = null; }
            url = `${base}/api/users/${key}/config/${sub}`;
            body = JSON.stringify({ value });
            headers = { "Content-Type": "application/json" };
        } else return neonResponse({ error: "config: método/ruta no soportado" }, 400, "Bad Request");
    } else if (res === "lock_state") {
        if (method === "GET") url = `${base}/api/users/${key}/lock_state`;
        else if (method === "PUT") {
            url = `${base}/api/users/${key}/lock_state`;
            body = options.body;
            headers = { "Content-Type": "application/json" };
        } else return neonResponse({ error: "lock_state: método no soportado" }, 400, "Bad Request");
    } else if (res === "device_info") {
        if (!sub && method === "GET") url = `${base}/api/users/${key}/device_info`;
        else if (sub === "extension_last_ping" && method === "PUT") {
            url = `${base}/api/users/${key}/device_info/extension_last_ping`;
            body = options.body;
            headers = { "Content-Type": "application/json" };
        } else if (sub === "challenge_code" && method === "PUT") {
            url = `${base}/api/users/${key}/device_info/challenge_code`;
            body = options.body;
            headers = { "Content-Type": "application/json" };
        } else if (sub === "challenge_code" && method === "DELETE") {
            url = `${base}/api/users/${key}/device_info/challenge_code`;
        } else return neonResponse({ error: "device_info: método/ruta no soportado" }, 400, "Bad Request");
    } else if (res === "auth_request") {
        if (method === "GET") url = `${base}/api/users/${key}/auth_request`;
        else if (method === "PUT") {
            url = `${base}/api/users/${key}/auth_request`;
            body = options.body;
            headers = { "Content-Type": "application/json" };
        } else if (method === "POST") url = `${base}/api/users/${key}/auth_request`;
        else return neonResponse({ error: "auth_request: método no soportado" }, 400, "Bad Request");
    } else if (res === "tregua_request") {
        if (method === "GET") url = `${base}/api/users/${key}/tregua_request`;
        else if (method === "PUT") {
            url = `${base}/api/users/${key}/tregua_request`;
            body = options.body;
            headers = { "Content-Type": "application/json" };
        } else if (method === "DELETE") url = `${base}/api/users/${key}/tregua_request`;
        else return neonResponse({ error: "tregua_request: método no soportado" }, 400, "Bad Request");
    } else {
        return neonResponse({ error: `Recurso desconocido: ${res}` }, 400, "Bad Request");
    }

    let resp;
    try {
        const init = { method, cache: "no-store" };
        if (headers) init.headers = headers;
        if (body !== null && body !== undefined) init.body = body;
        resp = await fetch(url, init);
    } catch (e) {
        throw new Error("Sin conexión con Neon: " + ((e && e.message) || String(e)));
    }

    let data = null;
    const text = await resp.text().catch(() => "");
    if (text) { try { data = JSON.parse(text); } catch (e) { data = text; } }

    if (!resp.ok) {
        const msg = (data && data.error) || `HTTP ${resp.status}`;
        return neonResponse({ error: msg }, resp.status, resp.statusText);
    }

    // Transforma las respuestas a la forma RTDB que la extensión espera.
    if (res === "notes" && !sub && data && Array.isArray(data.notes)) {
        const obj = {};
        data.notes.forEach(n => { obj[n.id] = n; });
        return neonResponse(obj);
    }
    if (res === "calendar" && !sub && data && Array.isArray(data.tasks)) {
        const obj = {};
        data.tasks.forEach(t => { obj[t.id] = t; });
        return neonResponse(obj);
    }
    if (res === "planner" && method === "GET" && data && Array.isArray(data.widgets)) {
        const obj = {};
        data.widgets.forEach((w, i) => { obj[String(i)] = w; });
        obj.__lockmode__ = { id: "__lockmode__", type: "meta", title: data.lockMode ? "1" : "0" };
        return neonResponse(obj);
    }
    if (res === "config" && sub && method === "GET") {
        const setting = seg[3];
        return neonResponse(data && typeof data === "object" && data[setting] !== undefined ? data[setting] : null);
    }
    return neonResponse(data);
}

// ================================================================================
// AUTO-FAILOVER: OEMB Cloud LAN -> OEMB Cloud Tailscale -> Neon (último recurso)
// Si vuelve LAN o Tailscale, regresa automáticamente (0 MB en Neon en casa o VPN).
// ================================================================================
const OEMB_LAN_URL = "http://192.168.1.14:8080";
const OEMB_TS_URL = "http://100.125.169.25:8080";
const OEMB_PRESETS = [OEMB_LAN_URL, OEMB_TS_URL];
let activeBackend = "oemb_lan"; // "oemb_lan" | "oemb_ts" | "neon"
let syncBackend = "oemb"; // "oemb" | "neon" (efectivo actual)
let oembServerUrl = "";
let customOembUrl = "";
let oembNoteFolders = {}; // noteId -> folderId (C:\Servidor\Notas\<folderId>)
let oembLastVersionEtag = "";
let oembLastPingSent = 0;
let oembLastProbeAt = 0;
let oembSessionReady = false;
let oembEventSource = null;
let oembStreamUrl = "";

function closeOembStream() {
    if (oembEventSource) {
        try { oembEventSource.close(); } catch (e) {}
        oembEventSource = null;
        oembStreamUrl = "";
    }
}

function connectOembStream(base) {
    if (typeof EventSource === "undefined" || !base) return;
    const url = `${base}/api/sync/stream`;
    if (oembEventSource && oembStreamUrl === url && oembEventSource.readyState !== 2) return;
    closeOembStream();
    try {
        const es = new EventSource(url, { withCredentials: true });
        oembEventSource = es;
        oembStreamUrl = url;
        es.onmessage = (ev) => {
            let msg = null;
            try { msg = JSON.parse(ev.data); } catch (e) { return; }
            if (!msg || !msg.scope) return;
            oembLastVersionEtag = "";
            try {
                chrome.runtime.sendMessage({ action: "syncWhisper", scope: msg.scope, date: msg.date || null, v: msg.v || 0 }, () => {
                    void chrome.runtime.lastError;
                });
            } catch (e) {}
            if (msg.scope === "apState" || msg.scope === "notes" || msg.scope === "apCalendar") {
                pollFirebaseSync(true);
            }
        };
        es.onerror = () => {
            closeOembStream(); // reintentará en el siguiente ciclo de respaldo
        };
    } catch (e) {
        closeOembStream();
    }
}

try {
    chrome.storage.local.get(["oembServerUrl", "customOembUrl"], (r) => {
        if (r && typeof r.customOembUrl === "string" && r.customOembUrl.trim()) {
            customOembUrl = r.customOembUrl.trim().replace(/\/+$/, "");
        }
        if (r && typeof r.oembServerUrl === "string" && r.oembServerUrl.trim()) {
            oembServerUrl = r.oembServerUrl.trim().replace(/\/+$/, "");
        }
    });
    chrome.storage.onChanged.addListener((changes, area) => {
        if (area !== "local") return;
        if (changes.customOembUrl) {
            customOembUrl = (changes.customOembUrl.newValue || "").trim().replace(/\/+$/, "");
            oembLastProbeAt = 0;
            oembLastVersionEtag = "";
        }
        if (changes.oembServerUrl && typeof changes.oembServerUrl.newValue === "string") {
            oembServerUrl = changes.oembServerUrl.newValue.trim().replace(/\/+$/, "");
            oembLastVersionEtag = "";
        }
    });
} catch (e) {}

async function probeHealth(baseUrl, timeoutMs) {
    try {
        const ctrl = new AbortController();
        const t = setTimeout(() => ctrl.abort(), timeoutMs);
        const r = await fetch(`${baseUrl}/health`, { signal: ctrl.signal, cache: "no-store" });
        clearTimeout(t);
        return r.ok;
    } catch (e) {
        return false;
    }
}

async function resolveActiveBackend(force = false) {
    const now = Date.now();
    if (!force && oembLastProbeAt > 0 && (now - oembLastProbeAt) < 30000) {
        return activeBackend;
    }
    oembLastProbeAt = now;

    // 1. OEMB Cloud local (LAN)
    if (customOembUrl && await probeHealth(customOembUrl, 1600)) {
        oembServerUrl = customOembUrl;
        activeBackend = customOembUrl.includes("100.") || customOembUrl.includes(".ts.net") ? "oemb_ts" : "oemb_lan";
        syncBackend = "oemb";
        try { chrome.storage.local.set({ oembServerUrl, activeBackend, syncBackend: "oemb" }); } catch (e) {}
        return activeBackend;
    }
    if (await probeHealth(OEMB_LAN_URL, 1400)) {
        oembServerUrl = OEMB_LAN_URL;
        activeBackend = "oemb_lan";
        syncBackend = "oemb";
        try { chrome.storage.local.set({ oembServerUrl, activeBackend, syncBackend: "oemb" }); } catch (e) {}
        return activeBackend;
    }
    // 2. OEMB Cloud Tailscale
    if (await probeHealth(OEMB_TS_URL, 2000)) {
        oembServerUrl = OEMB_TS_URL;
        activeBackend = "oemb_ts";
        syncBackend = "oemb";
        try { chrome.storage.local.set({ oembServerUrl, activeBackend, syncBackend: "oemb" }); } catch (e) {}
        return activeBackend;
    }
    // 3. Fallback final: Neon (solo si ni LAN ni Tailscale responden)
    activeBackend = "neon";
    syncBackend = "neon";
    try { chrome.storage.local.set({ activeBackend, syncBackend: "neon" }); } catch (e) {}
    return activeBackend;
}

async function resolveOembBase() {
    if (oembServerUrl && (activeBackend === "oemb_lan" || activeBackend === "oemb_ts")) return oembServerUrl;
    await resolveActiveBackend(true);
    return oembServerUrl || OEMB_LAN_URL;
}

function oembDataUrlToBlob(dataUrl) {
    const m = /^data:image\/(jpeg|jpg|png|webp);base64,([\s\S]+)$/.exec(String(dataUrl || "").trim());
    if (!m) return null;
    const ext = m[1] === "jpeg" ? "jpg" : m[1];
    const bin = atob(m[2].replace(/\s+/g, ""));
    const bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    return { blob: new Blob([bytes], { type: `image/${m[1] === "jpg" ? "jpeg" : m[1]}` }), filename: `imagen-1.${ext}` };
}

async function oembApi(base, path, init = {}) {
    const resp = await fetch(`${base}${path}`, {
        credentials: "include",
        cache: "no-store",
        ...init
    });
    const text = await resp.text().catch(() => "");
    let data = null;
    if (text) { try { data = JSON.parse(text); } catch (e) { data = text; } }
    return { resp, data };
}

async function oembFetch(path, options = {}) {
    const seg = path.replace(/^\/+/, "").replace(/\.json$/, "").split("/").filter(Boolean);
    if (seg[0] !== "users" || seg.length < 3) {
        return neonResponse({ error: "Ruta no soportada" }, 400, "Bad Request");
    }
    const res = seg[2];
    const sub = seg[3] || null;
    const method = (options.method || "GET").toUpperCase();
    const base = await resolveOembBase();

    try {
        if (res === "notes") {
            if (!sub && method === "GET") {
                const { resp, data } = await oembApi(base, "/api/notes/sync");
                if (!resp.ok) return neonResponse(data || { error: `HTTP ${resp.status}` }, resp.status, resp.statusText);
                const obj = {};
                oembNoteFolders = {};
                (data && Array.isArray(data.notes) ? data.notes : []).forEach((n) => {
                    oembNoteFolders[n.id] = n.folderId || n.id;
                    obj[n.id] = {
                        id: n.id,
                        title: n.title || "",
                        content: n.content || "",
                        image: n.imageUrl ? `${base}${n.imageUrl}` : "",
                        category: n.category || "general",
                        timestamp: n.timestamp || Date.now(),
                        deviceSource: n.deviceSource || "oemb",
                        plannedDates: Array.isArray(n.plannedDates) ? n.plannedDates : []
                    };
                });
                return neonResponse(obj);
            }
            if (sub && method === "PUT") {
                let p = {};
                try { p = JSON.parse(options.body || "{}"); } catch (e) {}
                const existingFolder = oembNoteFolders[sub] || undefined;
                const payload = {
                    id: existingFolder,
                    noteId: sub,
                    title: p.title || String(p.content || "").split(/\r?\n/)[0].slice(0, 60) || sub,
                    rawTitle: p.title || "",
                    content: p.content || "",
                    category: p.category || "general",
                    deviceSource: p.deviceSource || "chrome_extension",
                    timestamp: p.timestamp || Date.now(),
                    plannedDates: Array.isArray(p.plannedDates) ? p.plannedDates : []
                };
                const { resp, data } = await oembApi(base, "/api/notes/save", {
                    method: "POST",
                    headers: { "Content-Type": "application/json" },
                    body: JSON.stringify(payload)
                });
                if (!resp.ok) return neonResponse(data || { error: `HTTP ${resp.status}` }, resp.status, resp.statusText);
                const folderId = data && data.note && data.note.id;
                if (folderId) {
                    oembNoteFolders[sub] = folderId;
                    if (typeof p.image === "string" && p.image.startsWith("data:image/")) {
                        const conv = oembDataUrlToBlob(p.image);
                        if (conv) {
                            const up = await oembApi(base, `/api/notes/upload?id=${encodeURIComponent(folderId)}&name=${encodeURIComponent(conv.filename)}`, {
                                method: "POST",
                                body: conv.blob
                            });
                            if (up.resp.ok && up.data && up.data.filename) {
                                await oembApi(base, "/api/notes/meta", {
                                    method: "POST",
                                    headers: { "Content-Type": "application/json" },
                                    body: JSON.stringify({ folderId, imageFile: up.data.filename })
                                });
                            }
                        }
                    }
                }
                return neonResponse({ ok: true, id: sub });
            }
            if (sub && method === "DELETE") {
                const folderId = oembNoteFolders[sub] || sub;
                const { resp, data } = await oembApi(base, `/api/notes/delete?id=${encodeURIComponent(folderId)}`, { method: "DELETE" });
                delete oembNoteFolders[sub];
                return neonResponse(data || { ok: resp.ok }, resp.status, resp.statusText);
            }
        }

        if (res === "calendar") {
            if (!sub && method === "GET") {
                const { resp, data } = await oembApi(base, "/api/ap/calendar");
                if (!resp.ok) return neonResponse(data || { error: `HTTP ${resp.status}` }, resp.status, resp.statusText);
                const obj = {};
                (data && Array.isArray(data.tasks) ? data.tasks : []).forEach((t) => { obj[t.id] = t; });
                return neonResponse(obj);
            }
            if (sub && method === "PUT") {
                let task = {};
                try { task = JSON.parse(options.body || "{}"); } catch (e) {}
                task.id = task.id || decodeURIComponent(sub);
                const { resp, data } = await oembApi(base, "/api/ap/calendar", {
                    method: "POST",
                    headers: { "Content-Type": "application/json" },
                    body: JSON.stringify({ task })
                });
                return neonResponse(data || { ok: resp.ok }, resp.status, resp.statusText);
            }
            if (sub && method === "DELETE") {
                const { resp, data } = await oembApi(base, `/api/ap/calendar?id=${encodeURIComponent(decodeURIComponent(sub))}`, { method: "DELETE" });
                return neonResponse(data || { ok: resp.ok }, resp.status, resp.statusText);
            }
        }

        if (res === "planner" && sub && /^\d{4}-\d{2}-\d{2}$/.test(sub)) {
            if (method === "GET") {
                const { resp, data } = await oembApi(base, `/api/ap/planner?date=${sub}`);
                if (!resp.ok) return neonResponse(data || { error: `HTTP ${resp.status}` }, resp.status, resp.statusText);
                const obj = {};
                (data && Array.isArray(data.widgets) ? data.widgets : []).forEach((w, i) => { obj[String(i)] = w; });
                obj.__lockmode__ = { id: "__lockmode__", type: "meta", title: data && data.lockMode ? "1" : "0" };
                return neonResponse(obj);
            }
            if (method === "PUT") {
                let blocks = [];
                try { blocks = JSON.parse(options.body || "[]"); } catch (e) { blocks = []; }
                if (!Array.isArray(blocks)) blocks = Object.values(blocks).filter((b) => b && typeof b === "object");
                const lk = blocks.find((b) => b && b.id === "__lockmode__");
                const lockMode = !!(lk && lk.title === "1");
                const widgets = blocks.filter((b) => b && typeof b === "object" && b.id && b.id !== "__lockmode__");
                const { resp, data } = await oembApi(base, "/api/ap/planner", {
                    method: "POST",
                    headers: { "Content-Type": "application/json" },
                    body: JSON.stringify({ date: sub, lockMode, widgets })
                });
                return neonResponse(data || { ok: resp.ok }, resp.status, resp.statusText);
            }
        }

        if (["config", "lock_state", "device_info", "auth_request", "tregua_request"].includes(res)) {
            const { resp, data } = await oembApi(base, "/api/ap/state");
            if (!resp.ok) return neonResponse(data || { error: `HTTP ${resp.status}` }, resp.status, resp.statusText);
            const state = (data && data.state) || {};
            const section = (state[res] && typeof state[res] === "object") ? { ...state[res] } : {};
            if (method === "GET") {
                if (sub) return neonResponse(section[sub] !== undefined ? section[sub] : null);
                return neonResponse(section);
            }
            if (method === "PUT" || method === "POST") {
                let val = null;
                try { val = JSON.parse(options.body || "null"); } catch (e) {}
                const next = sub ? { ...section, [sub]: val } : ((val && typeof val === "object") ? val : {});
                const save = await oembApi(base, "/api/ap/state", {
                    method: "POST",
                    headers: { "Content-Type": "application/json" },
                    body: JSON.stringify({ [res]: next })
                });
                return neonResponse(save.data || { ok: save.resp.ok }, save.resp.status, save.resp.statusText);
            }
            if (method === "DELETE") {
                const next = sub ? { ...section } : {};
                if (sub) delete next[sub];
                const save = await oembApi(base, "/api/ap/state", {
                    method: "POST",
                    headers: { "Content-Type": "application/json" },
                    body: JSON.stringify({ [res]: next })
                });
                return neonResponse(save.data || { ok: save.resp.ok }, save.resp.status, save.resp.statusText);
            }
        }

        return neonResponse({ error: `Recurso OEMB no soportado: ${res}` }, 400, "Bad Request");
    } catch (e) {
        oembServerUrl = "";
        throw new Error("Sin conexión con OEMB Cloud: " + ((e && e.message) || String(e)));
    }
}

/**
 * Prioridad automática: OEMB Cloud LAN -> OEMB Cloud Tailscale -> Neon (último recurso).
 */
async function fetchDb(path, options = {}) {
    const mode = await resolveActiveBackend(false);
    if (mode === "oemb_lan" || mode === "oemb_ts") {
        try {
            const r = await oembFetch(path, options);
            if (r && r.status === 401) oembSessionReady = false;
            else if (r && r.ok) oembSessionReady = true;
            return r;
        } catch (e) {
            // Si LAN/Tailscale se cayó justo ahora, re-sondear inmediatamente (puede saltar a TS o Neon)
            const next = await resolveActiveBackend(true);
            if (next === "oemb_lan" || next === "oemb_ts") return oembFetch(path, options);
            return neonFetch(path, options);
        }
    }
    return neonFetch(path, options);
}

/**
 * Notifica a todas las páginas de la extensión el estado real de la sincronización en la nube.
 */
function notifyCloudStatus(ok, noteId, error) {
    const msg = { action: 'noteCloudStatus', ok: !!ok, noteId: noteId || null, error: error || null };
    try {
        chrome.runtime.sendMessage(msg, () => {});
    } catch (e) {}
    try {
        chrome.tabs.query({}, (tabs) => {
            for (const t of tabs) {
                try { chrome.tabs.sendMessage(t.id, msg).catch(() => {}); } catch (e2) {}
            }
        });
    } catch (e) {}
}

/**
 * Escribe una nota en Firebase RTDB y notifica el resultado real (éxito o error) a la UI.
 */
async function cloudWriteNote(target, noteId, payload) {
    let errorMsg = null;
    try {
        const res = await fetchDb(`/users/${target}/notes/${noteId}.json`, {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
        });
        if (res && res.ok) {
            notifyCloudStatus(true, noteId);
            return;
        }
        errorMsg = res ? `HTTP ${res.status}` : 'Sin respuesta de Firebase';
    } catch (e) {
        errorMsg = (e && e.message) || String(e);
    }
    if (!firebaseIdToken) {
        errorMsg = 'Inicia sesión con Google para sincronizar tus notas';
    }
    notifyCloudStatus(false, noteId, errorMsg);
}

/**
 * Elimina una nota en Firebase RTDB y notifica el resultado real.
 */
async function cloudDeleteNote(target, noteId) {
    let errorMsg = null;
    try {
        const res = await fetchDb(`/users/${target}/notes/${noteId}.json`, { method: 'DELETE' });
        if (res && res.ok) {
            notifyCloudStatus(true, noteId);
            return;
        }
        errorMsg = res ? `HTTP ${res.status}` : 'Sin respuesta de Firebase';
    } catch (e) {
        errorMsg = (e && e.message) || String(e);
    }
    notifyCloudStatus(false, noteId, errorMsg);
}

// ================================================================================
// DOMINIOS Y BLOQUEO
// ================================================================================
let defaultDomains = [
    "facebook.com",
    "instagram.com",
    "tiktok.com",
    "youtube.com",
    "x.com",
    "twitter.com",
    "reddit.com"
];

const adultDomains = [
    "pornhub.com", "pornhub.net", "pornhub.org", "pornhub.club",
    "pornhubselect.com", "pornhubpremium.com", "pornhublive.com",
    "pornhub.es", "pornhub.fr", "pornhub.de", "pornhub.it",
    "phncdn.com", "phprcdn.com", "phncdn.net",
    "thumbzilla.com", "youporn.com", "redtube.com", "tube8.com",
    "spankwire.com", "gaytube.com", "extremetube.com",
    "xvideos.com", "xnxx.com", "xhamster.com",
    "onlyfans.com", "chaturbate.com", "stripchat.com"
];

let customDomains = [...defaultDomains];

// Cargar configuración guardada
chrome.storage.local.get(['customDomains', 'parentalEnabled'], (res) => {
    if (res.customDomains && Array.isArray(res.customDomains)) {
        customDomains = res.customDomains;
    }
    if (res.parentalEnabled !== undefined) {
        parentalEnabled = res.parentalEnabled;
    }
    updateNetRules();
});

let treguaUntil = 0;
let treguaCooldownUntil = 0;

function getActiveRulesList() {
    let active = [];
    if (isLocked && Date.now() >= treguaUntil) {
        active = [...customDomains];
    }
    if (parentalEnabled) {
        active = [...new Set([...active, ...adultDomains])];
    }
    return active;
}

function extractKeywords(domainList) {
    const keywords = new Set();
    domainList.forEach(item => {
        const lower = item.toLowerCase().trim();
        keywords.add(lower);
        const brandKey = lower.replace(/^https?:\/\//, '').replace(/^www\./, '').split('.')[0];
        if (brandKey && brandKey.length >= 3) {
            keywords.add(brandKey);
        }
    });
    return Array.from(keywords);
}

function getActiveKeywords() {
    return extractKeywords(getActiveRulesList());
}

function updateNetRules() {
    chrome.declarativeNetRequest.getDynamicRules((existingRules) => {
        const removeIds = existingRules.map(r => r.id);
        const activeKeywords = getActiveKeywords();

        if (activeKeywords.length > 0) {
            const rules = activeKeywords.map((kw, index) => ({
                id: index + 1,
                priority: 1,
                action: { type: 'redirect', redirect: { extensionPath: '/blocked.html' } },
                condition: { urlFilter: `*${kw}*`, resourceTypes: ['main_frame', 'sub_frame'] }
            }));

            chrome.declarativeNetRequest.updateDynamicRules({
                removeRuleIds: removeIds,
                addRules: rules
            });
        } else {
            chrome.declarativeNetRequest.updateDynamicRules({
                removeRuleIds: removeIds
            });
        }
    });
}

function isUrlBlocked(url) {
    if (!url || url.includes('/blocked.html') || url.startsWith('chrome://') || url.startsWith('chrome-extension://')) {
        return false;
    }
    
    // Si la tregua está activa, desbloquear todo el contenido del Modo Enfoque
    if (Date.now() < treguaUntil) {
        return false;
    }

    const lowerUrl = url.toLowerCase();

    if (isLocked) {
        const focusKeywords = extractKeywords(customDomains);
        if (focusKeywords.some(kw => lowerUrl.includes(kw))) return true;
    }

    if (parentalEnabled) {
        const parentalKeywords = extractKeywords(adultDomains);
        if (parentalKeywords.some(kw => lowerUrl.includes(kw))) return true;
    }

    return false;
}

chrome.webNavigation.onBeforeNavigate.addListener((details) => {
    if (details.frameId !== 0) return;
    if (isUrlBlocked(details.url)) {
        chrome.tabs.update(details.tabId, { url: chrome.runtime.getURL('/blocked.html') });
    }
});

chrome.tabs.onUpdated.addListener((tabId, changeInfo, tab) => {
    const targetUrl = changeInfo.url || (tab && tab.url);
    if (isUrlBlocked(targetUrl)) {
        chrome.tabs.update(tabId, { url: chrome.runtime.getURL('/blocked.html') });
    }
});

// ================================================================================
// MENSAJES DEL POPUP
// ================================================================================
let connectedDeviceInfo = null;

chrome.runtime.onMessage.addListener((request, sender, sendResponse) => {
    if (request.action === 'getState') {
        // V24: leer la sesión desde storage para evitar el estado vacío al despertar
        // el service worker (MV3): las variables en memoria se reinician en frío.
        chrome.storage.local.get(['firebaseUid', 'userEmail', 'syncKey', 'pairedTargetKey'], (res) => {
            if (res.firebaseUid) firebaseUid = res.firebaseUid;
            if (res.userEmail) userEmail = res.userEmail;
            if (res.syncKey) syncKey = res.syncKey;
            if (res.pairedTargetKey) pairedTargetKey = res.pairedTargetKey;
            const now = Date.now();
            const phase = currentPomodoroPhase(now);
            sendResponse({
                isLocked, remainingSeconds, customDomains, parentalEnabled,
                connectedDeviceInfo, firebaseUid, userEmail, syncKey,
                // V24: estado Pomodoro para que el popup muestre la fase de descanso
                pomodoroPhases,
                currentPhase: phase,
                phaseType: phase ? phase.type : 'none',
                phaseEnd: phase ? phase.end_ms : 0,
                pendingAuthActive: !!(pendingAuth && pendingAuth.expiresAt > now),
                treguaUntil: treguaUntil || 0,
                treguaCooldownUntil: treguaCooldownUntil || 0
            });
        });
        return true;
    } else if (request.action === 'getSettings') {
        // V24: leer los ajustes persistidos en lugar de devolver los valores
        // por defecto en memoria (evita que el popup/notas vuelvan al modo claro).
        chrome.storage.local.get(['darkModeEnabled', 'crossDeviceLockEnabled', 'pomodoroEnabled', 'pomodoroWorkMinutes', 'pomodoroRestMinutes', 'pomodoroRestCount'], (res) => {
            if (typeof res.darkModeEnabled === 'boolean') darkModeEnabled = res.darkModeEnabled;
            if (typeof res.crossDeviceLockEnabled === 'boolean') crossDeviceLockEnabled = res.crossDeviceLockEnabled;
            if (typeof res.pomodoroEnabled === 'boolean') pomodoroEnabled = res.pomodoroEnabled;
            if (typeof res.pomodoroWorkMinutes === 'number') pomodoroWorkMinutes = res.pomodoroWorkMinutes;
            if (typeof res.pomodoroRestMinutes === 'number') pomodoroRestMinutes = res.pomodoroRestMinutes;
            if (typeof res.pomodoroRestCount === 'number') pomodoroRestCount = res.pomodoroRestCount;
            sendResponse({
                crossDeviceLockEnabled,
                darkModeEnabled,
                pomodoroEnabled,
                pomodoroWorkMinutes,
                pomodoroRestMinutes,
                pomodoroRestCount
            });
        });
        return true;
    } else if (request.action === 'setSetting') {
        setSetting(request.setting, request.value, () => {
            sendResponse({
                success: true,
                crossDeviceLockEnabled,
                darkModeEnabled,
                pomodoroEnabled,
                pomodoroWorkMinutes,
                pomodoroRestMinutes,
                pomodoroRestCount
            });
        });
        return true;
    } else if (request.action === 'startTimer') {
        isLocked = true;
        remainingSeconds = request.minutes * 60;
        // V24: construir las fases Pomodoro (trabajo/descanso) y persistirlas
        pomodoroPhases = (pomodoroEnabled && request.minutes >= 10)
            ? buildPomodoroSchedule(request.minutes, pomodoroRestCount, pomodoroRestMinutes)
            : [];
        chrome.storage.local.set({ pomodoroPhases });
        updateNetRules();
        startBackgroundTimer();
        pushLockStateToFirebase(true, request.minutes);
        sendResponse({ success: true });
    } else if (request.action === 'stopTimer') {
        isLocked = false;
        remainingSeconds = 0;
        clearInterval(lockInterval);
        pomodoroPhases = [];
        chrome.storage.local.set({ pomodoroPhases });
        updateNetRules();
        pushLockStateToFirebase(false, 0);
        broadcastPhase('none', null);
        sendResponse({ success: true });
    } else if (request.action === 'grantTregua') {
        if (Date.now() < treguaCooldownUntil) {
            sendResponse({ success: false, error: 'Cooldown activo' });
            return true;
        }
        treguaUntil = Date.now() + (request.minutes * 60 * 1000);
        updateNetRules();
        sendResponse({ success: true });
    } else if (request.action === 'requestAuthCode') {
        // V24.1: la extensión SOLO SOLICITA el código; el TELÉFONO lo genera,
        // lo muestra en su notificación y lo publica de vuelta en /auth_request.
        // La extensión lo lee por polling (sin mostrarlo) para poder verificarlo.
        const target = getTargetKey();
        const requestId = `auth_${Date.now()}`;
        const expiresAt = Date.now() + 3 * 60 * 1000; // válido 3 minutos
        pendingAuth = { requestId, code: null, expiresAt };
        chrome.storage.local.set({ pendingAuth });
        fetchDb(`/users/${target}/auth_request.json`, {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                id: requestId,
                requester: 'chrome_extension',
                status: 'requesting', // el teléfono responderá con status:'pending' + code
                requested_at: Date.now(),
                expires_at: expiresAt
            })
        }).then((res) => {
            if (res && res.ok) {
                // Empezar a esperar la respuesta del teléfono
                pollForAuthCode(requestId, expiresAt);
                sendResponse({ success: true, requestId, expiresAt });
            } else {
                pendingAuth = null;
                chrome.storage.local.set({ pendingAuth: null });
                sendResponse({ success: false, error: res ? `HTTP ${res.status}` : 'Sin respuesta' });
            }
        }).catch(() => {
            pendingAuth = null;
            chrome.storage.local.set({ pendingAuth: null });
            sendResponse({ success: false, error: 'Sin conexión con Firebase' });
        });
        return true;
    } else if (request.action === 'verifyAuthCode') {
        // V24.1: verifica el código que el TELÉFONO publicó. Además compara con
        // la respuesta viva en Firebase para no depender solo de memoria local.
        const input = String(request.code || '').trim();
        const target = getTargetKey();
        fetchDb(`/users/${target}/auth_request.json`)
            .then(res => res ? res.json() : null)
            .then(data => {
                const phoneCode = (data && data.code) ? String(data.code).trim() : (pendingAuth && pendingAuth.code ? pendingAuth.code : null);
                const expiresAt = (data && data.expires_at) || (pendingAuth ? pendingAuth.expiresAt : 0);
                if (data && data.status === 'approved') {
                    // Ya aprobada en otro intento; aceptar si coincide con un código previo
                    if (phoneCode && phoneCode === input) {
                        pendingAuth = null;
                        chrome.storage.local.set({ pendingAuth: null });
                        sendResponse({ success: true });
                    } else {
                        sendResponse({ success: false, error: 'Código incorrecto' });
                    }
                    return;
                }
                if (!phoneCode) {
                    sendResponse({ success: false, error: 'El teléfono aún no ha generado el código. Revisa la notificación.' });
                    return;
                }
                if (Date.now() > expiresAt) {
                    pendingAuth = null;
                    chrome.storage.local.set({ pendingAuth: null });
                    sendResponse({ success: false, error: 'Código expirado' });
                    return;
                }
                if (phoneCode === input) {
                    const id = (data && data.id) || (pendingAuth ? pendingAuth.requestId : null);
                    pendingAuth = null;
                    chrome.storage.local.set({ pendingAuth: null });
                    if (id) {
                        fetchDb(`/users/${target}/auth_request.json`, {
                            method: 'PUT',
                            headers: { 'Content-Type': 'application/json' },
                            body: JSON.stringify({ id, status: 'approved', responded_at: Date.now() })
                        }).catch(() => {});
                    }
                    sendResponse({ success: true });
                } else {
                    sendResponse({ success: false, error: 'Código incorrecto' });
                }
            })
            .catch(() => {
                // Fallback a memoria local si falla la lectura
                const localCode = pendingAuth && pendingAuth.code;
                if (localCode && localCode === input && Date.now() <= pendingAuth.expiresAt) {
                    const id = pendingAuth.requestId;
                    pendingAuth = null;
                    chrome.storage.local.set({ pendingAuth: null });
                    if (id) {
                        fetchDb(`/users/${target}/auth_request.json`, {
                            method: 'PUT',
                            headers: { 'Content-Type': 'application/json' },
                            body: JSON.stringify({ id, status: 'approved', responded_at: Date.now() })
                        }).catch(() => {});
                    }
                    sendResponse({ success: true });
                } else {
                    sendResponse({ success: false, error: 'Sin conexión con Firebase' });
                }
            });
        return true;
    } else if (request.action === 'requestTregua') {
        if (Date.now() < treguaCooldownUntil) {
            sendResponse({ success: false, error: 'Cooldown activo' });
            return true;
        }
        // V24 (Propuesta 2): la tregua de la PC se verifica en el teléfono.
        // Se escribe una solicitud en Firebase y el teléfono la aprueba/deniega.
        const target = getTargetKey();
        const reqId = `tregua_${Date.now()}`;
        fetchDb(`/users/${target}/tregua_request.json`, {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                id: reqId,
                requested_at: Date.now(),
                requester: 'chrome_extension',
                approved: false,
                responded: false
            })
        }).then((res) => {
            if (res && res.ok) {
                sendResponse({ success: true, pending: true, requestId: reqId });
            } else {
                sendResponse({ success: false, pending: false, error: res ? `HTTP ${res.status}` : 'Sin respuesta' });
            }
        }).catch(() => {
            sendResponse({ success: false, pending: false, error: 'Sin conexión con Firebase' });
        });
        return true;
    } else if (request.action === 'addDomain') {
        const cleanDomain = request.domain.trim().toLowerCase().replace(/^https?:\/\//, '').replace(/\/.*$/, '');
        if (cleanDomain && !customDomains.includes(cleanDomain)) {
            customDomains.push(cleanDomain);
            chrome.storage.local.set({ customDomains });
            updateNetRules();
        }
        sendResponse({ success: true, customDomains });
    } else if (request.action === 'removeDomain') {
        customDomains = customDomains.filter(d => d !== request.domain);
        chrome.storage.local.set({ customDomains });
        updateNetRules();
        sendResponse({ success: true, customDomains });
    } else if (request.action === 'toggleParental') {
        parentalEnabled = request.enabled;
        chrome.storage.local.set({ parentalEnabled });
        updateNetRules();
        sendResponse({ success: true, parentalEnabled });
    } else if (request.action === 'openLogin') {
        chrome.tabs.create({ url: chrome.runtime.getURL('login.html') });
        sendResponse({ success: true });
    } else if (request.action === 'sessionUpdated') {
        chrome.storage.local.get(['firebaseUid', 'firebaseIdToken', 'firebaseRefreshToken', 'userEmail', 'syncKey', 'pairedTargetKey'], (res) => {
            if (res.firebaseUid) firebaseUid = res.firebaseUid;
            if (res.firebaseIdToken) firebaseIdToken = res.firebaseIdToken;
            if (res.firebaseRefreshToken) firebaseRefreshToken = res.firebaseRefreshToken;
            if (res.userEmail) userEmail = res.userEmail;
            if (res.syncKey) syncKey = res.syncKey;
            if (res.pairedTargetKey) pairedTargetKey = res.pairedTargetKey;
            pollFirebaseSync();
        });
        sendResponse({ success: true });
    } else if (request.action === 'getNotes') {
        const target = getTargetKey();
        chrome.storage.local.get(['localNotes'], (localRes) => {
            const localList = Array.isArray(localRes.localNotes) ? localRes.localNotes : [];
            
            fetchDb(`/users/${target}/notes.json`)
                .then(res => res ? res.json() : null)
                .then(data => {
                    let list = [];
                    if (data) {
                        Object.keys(data).forEach(key => {
                            const item = data[key];
                            if (item && (item.content || item.title || item.image)) {
                                list.push({
                                    id: item.id || key,
                                    title: item.title || null,
                                    content: item.content || '',
                                    image: item.image || null,
                                    category: normalizeCategory(item.category),
                                    timestamp: item.timestamp || 0,
                                    deviceSource: item.deviceSource || 'chrome_extension',
                                    plannedDates: Array.isArray(item.plannedDates) ? item.plannedDates : []
                                });
                            }
                        });
                    }
                    const mergedMap = new Map();
                    localList.forEach(n => mergedMap.set(n.id, n));
                    list.forEach(n => mergedMap.set(n.id, n));
                    
                    const mergedList = Array.from(mergedMap.values());
                    mergedList.sort((a, b) => b.timestamp - a.timestamp);

                    // V25: backfill idempotente. Sube a la nube las notas locales que
                    // no existen en el snapshot (p.ej. creadas durante cortes de red).
                    const cloudIds = new Set(Object.keys(data || {}));
                    mergedList.forEach(n => {
                        if (n && !cloudIds.has(n.id) && (n.content || n.title || n.image)) {
                            cloudWriteNote(target, n.id, {
                                id: n.id,
                                title: n.title || null,
                                content: n.content || '',
                                image: n.image || null,
                                category: normalizeCategory(n.category),
                                timestamp: n.timestamp || Date.now(),
                                deviceSource: n.deviceSource || 'chrome_extension',
                                plannedDates: Array.isArray(n.plannedDates) ? n.plannedDates : []
                            });
                        }
                    });

                    chrome.storage.local.set({ localNotes: mergedList });
                    sendResponse({ success: true, notes: mergedList, cloudSynced: true });
                })
                .catch((err) => {
                    localList.sort((a, b) => b.timestamp - a.timestamp);
                    sendResponse({ success: true, notes: localList, cloudSynced: false, cloudError: (err && err.message) || String(err) });
                });
        });
        return true;
    } else if (request.action === 'addNote') {
        const target = getTargetKey();
        const noteId = `note_${Date.now()}_${Math.floor(Math.random()*1000)}`;
        const payload = {
            id: noteId,
            title: request.title || null,
            content: request.content || '',
            image: request.image || null,
            category: normalizeCategory(request.category),
            timestamp: Date.now(),
            deviceSource: 'chrome_extension'
        };

        // Guardado INSTANTÁNEO local (responde al instante aunque la nube tarde)
        chrome.storage.local.get(['localNotes'], (localRes) => {
            const stored = localRes.localNotes;
            const localList = Array.isArray(stored) ? stored : [];
            localList.unshift(payload);
            chrome.storage.local.set({ localNotes: localList }, () => {
                sendResponse({ success: true, note: payload, cloudSynced: false });
            });
        });

        // Sincronización a la Nube con feedback real (no silenciado)
        cloudWriteNote(target, noteId, payload);
        return true;
    } else if (request.action === 'deleteNote') {
        const target = getTargetKey();
        const noteId = request.noteId;

        // Eliminación INSTANTÁNEA local
        chrome.storage.local.get(['localNotes'], (localRes) => {
            const stored = localRes.localNotes;
            const list = Array.isArray(stored) ? stored : [];
            const filtered = list.filter(n => n.id !== noteId);
            chrome.storage.local.set({ localNotes: filtered }, () => {
                sendResponse({ success: true });
            });
        });

        // Sincronización de borrado a la Nube con feedback
        cloudDeleteNote(target, noteId);
        return true;
    } else if (request.action === 'updateNoteFields') {
        // Actualización parcial de una nota (ej: plannedDates para dedupe cruzado).
        // Se escribe el OBJETO COMPLETO (PUT): las reglas pueden rechazar PATCH a sub-rutas.
        const target = getTargetKey();
        const noteIdU = request.noteId;
        const fields = request.fields || {};
        chrome.storage.local.get(['localNotes'], (localRes) => {
            const list = Array.isArray(localRes.localNotes) ? localRes.localNotes : [];
            const updatedList = list.map(n => n.id === noteIdU ? Object.assign({}, n, fields) : n);
            chrome.storage.local.set({ localNotes: updatedList }, () => {
                sendResponse({ success: true });
            });
            const merged = updatedList.find(n => n.id === noteIdU);
            if (merged) {
                const payload = {
                    id: merged.id || noteIdU,
                    title: merged.title || null,
                    content: merged.content || '',
                    image: merged.image || null,
                    category: merged.category || 'general',
                    timestamp: merged.timestamp || Date.now(),
                    deviceSource: merged.deviceSource || 'chrome_extension',
                    plannedDates: Array.isArray(merged.plannedDates) ? merged.plannedDates : []
                };
                fetchDb(`/users/${target}/notes/${noteIdU}.json`, {
                    method: 'PUT',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(payload)
                }).catch(e => console.error('[Notes] updateNoteFields error', e));
            }
        });
        return true;
    } else if (request.action === 'getCalendar') {
        const target = getTargetKey();
        chrome.storage.local.get(['localCalendar'], (localRes) => {
            const localList = Array.isArray(localRes.localCalendar) ? localRes.localCalendar : [];
            fetchDb(`/users/${target}/calendar.json`)
                .then(res => res ? res.json() : null)
                .then(data => {
                    let list = [];
                    if (data) {
                        Object.keys(data).forEach(key => {
                            if (data[key]) list.push(data[key]);
                        });
                    }
                    const mergedMap = new Map();
                    localList.forEach(t => mergedMap.set(t.id, t));
                    list.forEach(t => mergedMap.set(t.id, t));
                    const mergedList = Array.from(mergedMap.values());

                    // V25: backfill idempotente de tareas locales que no están en la nube.
                    const cloudTaskIds = new Set(Object.keys(data || {}));
                    mergedList.forEach(t => {
                        if (t && !cloudTaskIds.has(t.id)) {
                            fetchDb(`/users/${target}/calendar/${encodeURIComponent(t.id)}.json`, {
                                method: 'PUT',
                                headers: { 'Content-Type': 'application/json' },
                                body: JSON.stringify(t)
                            }).catch(() => {});
                        }
                    });

                    chrome.storage.local.set({ localCalendar: mergedList });
                    sendResponse({ success: true, tasks: mergedList });
                })
                .catch(() => sendResponse({ success: true, tasks: localList }));
        });
        return true;
    } else if (request.action === 'addCalendarTask') {
        const target = getTargetKey();
        const taskId = `cal_${Date.now()}_${Math.floor(Math.random()*1000)}`;
        const payload = {
            id: taskId,
            date: request.date,
            time: request.time || '',
            desc: request.desc || '',
            priority: request.priority || 'none',
            text: request.text || '',
            color: request.color || 'blue',
            timestamp: Date.now()
        };
        chrome.storage.local.get(['localCalendar'], (localRes) => {
            const list = Array.isArray(localRes.localCalendar) ? localRes.localCalendar : [];
            list.push(payload);
            chrome.storage.local.set({ localCalendar: list }, () => {
                sendResponse({ success: true, task: payload });
                fetchDb(`/users/${target}/calendar/${taskId}.json`, {
                    method: 'PUT',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(payload)
                }).catch(() => {});
            });
        });
        return true;
    } else if (request.action === 'deleteCalendarTask') {
        const target = getTargetKey();
        const taskId = request.taskId;
        chrome.storage.local.get(['localCalendar'], (localRes) => {
            const list = Array.isArray(localRes.localCalendar) ? localRes.localCalendar : [];
            const filtered = list.filter(t => t.id !== taskId);
            chrome.storage.local.set({ localCalendar: filtered }, () => {
                sendResponse({ success: true });
                fetchDb(`/users/${target}/calendar/${taskId}.json`, { method: 'DELETE' }).catch(() => {});
            });
        });
        return true;
    } else if (request.action === 'getDayPlanner') {
        const target = getTargetKey();
        const date = request.date;
        const dates = request.dates || null;
        chrome.storage.local.get([`planner_${date}`], async (localRes) => {
            const localBlocks = localRes[`planner_${date}`];
            try {
                // Fetch primary date
                const primaryRes = await fetchDb(`/users/${target}/planner/${date}.json`);
                const primaryText = primaryRes ? await primaryRes.text() : 'null';
                const primaryData = primaryText && primaryText !== 'null' ? JSON.parse(primaryText) : null;
                let blocks = [];
                let pendingLocal = null;
                if (primaryData !== null) {
                    blocks = Array.isArray(primaryData) ? primaryData : Object.values(primaryData);
                } else if (Array.isArray(localBlocks)) {
                    // V25: el servidor está vacío para esta fecha pero hay bloques
                    // editados sin conexión guardados en cache -> conservarlos y backfill.
                    const localRegular = localBlocks.filter(b => b && b.id !== '__lockmode__' && (!b.recurrence || b.recurrence === 'once'));
                    if (localRegular.length > 0) {
                        pendingLocal = localRegular;
                        blocks = localRegular.slice();
                    }
                }

                // Multi-day: merge blocks from ALL selected dates
                const extraDates = (dates && dates.length > 1)
                    ? dates.filter(d => d !== date)
                    : [];
                if (extraDates.length > 0) {
                    const extraResults = await Promise.all(extraDates.map(async (ed) => {
                        try {
                            const r = await fetchDb(`/users/${target}/planner/${ed}.json`);
                            const t = r ? await r.text() : 'null';
                            const data = t && t !== 'null' ? JSON.parse(t) : null;
                            if (!data) return [];
                            return Array.isArray(data) ? data : Object.values(data);
                        } catch { return []; }
                    }));
                    const existingIds = new Set(blocks.map(b => b && b.id));
                    extraResults.forEach(dayBlocks => {
                        dayBlocks.forEach(b => {
                            if (!b || !b.id || b.id === '__lockmode__' || existingIds.has(b.id)) return;
                            blocks.push(b);
                            existingIds.add(b.id);
                        });
                    });
                }

                // Recurrence injection: collect dates to scan for recurring blocks
                const datesToScan = new Set();
                const d = new Date(date + 'T12:00:00');
                const dayOfWeek = d.getDay();
                const monday = new Date(d);
                monday.setDate(d.getDate() - ((dayOfWeek + 6) % 7));
                const mondayStr = formatDateStr(monday);
                if (mondayStr !== date) datesToScan.add(mondayStr);

                // Scan nearby dates for daily recurrence (±8 days covers most ranges)
                for (let i = -8; i <= 8; i++) {
                    const scan = new Date(d);
                    scan.setDate(d.getDate() + i);
                    const scanStr = formatDateStr(scan);
                    if (scanStr !== date) datesToScan.add(scanStr);
                }

                // Fetch all scan dates in parallel
                const scanEntries = Array.from(datesToScan);
                const scanResults = await Promise.all(scanEntries.map(async (sd) => {
                    try {
                        const r = await fetchDb(`/users/${target}/planner/${sd}.json`);
                        const t = r ? await r.text() : 'null';
                        const data = t && t !== 'null' ? JSON.parse(t) : null;
                        if (!data) return [];
                        return Array.isArray(data) ? data : Object.values(data);
                    } catch { return []; }
                }));

                // Inject recurring blocks that apply to this date
                const recurringIds = new Set(blocks.map(b => b && b.id));
                scanResults.forEach(dayBlocks => {
                    dayBlocks.forEach(b => {
                        if (!b || !b.id || b.id === '__lockmode__' || recurringIds.has(b.id)) return;
                        if (b.recurrence === 'weekly') {
                            const bMonday = getMondayOfWeek(b.recurrenceStart);
                            if (bMonday === mondayStr) {
                                blocks.push(b);
                                recurringIds.add(b.id);
                            }
                        } else if (b.recurrence === 'daily') {
                            if (b.recurrenceStart && b.recurrenceEnd && date >= b.recurrenceStart && date <= b.recurrenceEnd) {
                                blocks.push(b);
                                recurringIds.add(b.id);
                            }
                        }
                    });
                });

                // Extract lockMode
                let lockMode = false;
                const mi = blocks.findIndex(b => b && b.id === '__lockmode__');
                if (mi >= 0) {
                    lockMode = blocks[mi].title === '1';
                    blocks.splice(mi, 1);
                }
                if (pendingLocal) {
                    fetchDb(`/users/${target}/planner/${date}.json`, {
                        method: 'PUT',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify(pendingLocal)
                    }).catch(() => {});
                }
                chrome.storage.local.set({ [`planner_${date}`]: blocks });
                sendResponse({ success: true, blocks: blocks, lockMode: lockMode });
            } catch (e) {
                sendResponse({ success: true, blocks: localBlocks || [], stale: true });
            }
        });
        return true;
    } else if (request.action === 'saveDayPlanner') {
        const target = getTargetKey();
        const date = request.date;
        const dates = request.dates || null;
        // El modo bloqueo viaja como pseudo-bloque __lockmode__ dentro del planner
        let blocks = Array.isArray(request.blocks) ? request.blocks.slice() : [];
        if (typeof request.lockMode === 'boolean') {
            blocks = blocks.filter(b => !(b && b.id === '__lockmode__'));
            blocks.push({ id: '__lockmode__', type: 'meta', title: request.lockMode ? '1' : '0' });
        }

        // Separate regular blocks from recurring blocks, keeping those anchored to `date`
        // inside the primary PUT so saving daily/weekly repeat never wipes other nodes or __lockmode__.
        const recurringByDate = {};
        const regularBlocks = [];
        blocks.forEach(b => {
            if (!b || b.id === '__lockmode__' || !b.recurrence || b.recurrence === 'once') {
                regularBlocks.push(b);
            } else {
                const destDate = b.recurrenceStart || date;
                if (destDate === date) {
                    regularBlocks.push(b);
                } else {
                    if (!recurringByDate[destDate]) recurringByDate[destDate] = [];
                    recurringByDate[destDate].push(b);
                }
            }
        });

        // Save primary date (regular + recurring blocks whose recurrenceStart === date)
        chrome.storage.local.set({ [`planner_${date}`]: regularBlocks }, () => {
            sendResponse({ success: true });
            fetchDb(`/users/${target}/planner/${date}.json`, {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(regularBlocks)
            }).catch(() => {});

            // Merge recurring blocks anchored to other dates without wiping existing nodes or __lockmode__
            Object.entries(recurringByDate).forEach(([destDate, recBlocks]) => {
                fetchDb(`/users/${target}/planner/${destDate}.json`).then(async (res) => {
                    const text = res ? await res.text() : 'null';
                    const data = text && text !== 'null' ? JSON.parse(text) : null;
                    const existing = Array.isArray(data) ? data : (data ? Object.values(data) : []);
                    const recIds = new Set(recBlocks.map(b => b && b.id).filter(Boolean));
                    const kept = existing.filter(b => b && b.id && !recIds.has(b.id));
                    const merged = [...kept, ...recBlocks];
                    chrome.storage.local.set({ [`planner_${destDate}`]: merged });
                    fetchDb(`/users/${target}/planner/${destDate}.json`, {
                        method: 'PUT',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify(merged)
                    }).catch(() => {});
                }).catch(() => {});
            });

            // Multi-day: clone new blocks independently into each other selected date
            if (dates && dates.length > 1) {
                const newBlockIds = new Set(
                    regularBlocks.filter(b => b && b.id !== '__lockmode__').map(b => b.id)
                );
                dates.filter(d => d !== date).forEach(otherDate => {
                    // Fetch existing blocks on the other date, then merge
                    fetchDb(`/users/${target}/planner/${otherDate}.json`).then(async (res) => {
                        const text = res ? await res.text() : 'null';
                        const data = text && text !== 'null' ? JSON.parse(text) : null;
                        const existing = Array.isArray(data) ? data : (data ? Object.values(data) : []);
                        // Keep existing blocks that weren't part of this save session
                        const kept = existing.filter(b => b && b.id && b.id !== '__lockmode__' && !newBlockIds.has(b.id));
                        // Clone each new block with a fresh ID for this day
                        const cloned = regularBlocks
                            .filter(b => b && b.id !== '__lockmode__')
                            .map(b => {
                                const c = JSON.parse(JSON.stringify(b));
                                c.id = 'w_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7);
                                return c;
                            });
                        const merged = [...kept, ...cloned];
                        chrome.storage.local.set({ [`planner_${otherDate}`]: merged });
                        fetchDb(`/users/${target}/planner/${otherDate}.json`, {
                            method: 'PUT',
                            headers: { 'Content-Type': 'application/json' },
                            body: JSON.stringify(merged)
                        }).catch(() => {});
                    }).catch(() => {});
                });
            }
            
            // Sync dot to calendar (conteo de cajones + color del primer cajón coloreado)
            const realBlocks = blocks.filter(b => !(b && b.id === '__lockmode__'));
            if (realBlocks.length > 0) {
                const colored = realBlocks.find(b => b && b.color);
                const count = realBlocks.length;
                const dummyTask = {
                    id: `planner_${date}`,
                    date: date,
                    text: `${count} cajón${count === 1 ? '' : 'es'}`,
                    desc: "Planificador",
                    color: (colored && colored.color) || "#0366d6",
                    timestamp: Date.now()
                };
                chrome.storage.local.get(['localCalendar'], (calRes) => {
                    let list = calRes.localCalendar || [];
                    list = list.filter(t => t.id !== dummyTask.id);
                    list.push(dummyTask);
                    chrome.storage.local.set({ localCalendar: list });
                });
                fetchDb(`/users/${target}/calendar/planner_${date}.json`, {
                    method: 'PUT',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(dummyTask)
                }).catch(() => {});
            } else {
                chrome.storage.local.get(['localCalendar'], (calRes) => {
                    let list = calRes.localCalendar || [];
                    list = list.filter(t => t.id !== `planner_${date}`);
                    chrome.storage.local.set({ localCalendar: list });
                });
                fetchDb(`/users/${target}/calendar/planner_${date}.json`, {
                    method: 'DELETE'
                }).catch(() => {});
            }
        });
        return true;
    }
    return true;
});

// ================================================================================
// CONFIGURACIÓN COMPARTIDA (Modo Oscuro + Bloqueo Cruzado) sincronizada con la app
// ================================================================================

/**
 * Notifica a todas las páginas de la extensión que la configuración cambió,
 * para que el popup y el bloc de notas apliquen el modo oscuro en vivo.
 */
function broadcastSettingsChanged() {
    const msg = {
        action: 'settingsChanged',
        settings: {
            crossDeviceLockEnabled,
            darkModeEnabled,
            pomodoroEnabled,
            pomodoroWorkMinutes,
            pomodoroRestMinutes,
            pomodoroRestCount
        }
    };
    try {
        chrome.runtime.sendMessage(msg, () => {});
    } catch (e) {}
    try {
        chrome.tabs.query({}, (tabs) => {
            for (const t of tabs) {
                try { chrome.tabs.sendMessage(t.id, msg).catch(() => {}); } catch (e2) {}
            }
        });
    } catch (e) {}
}

/**
 * V24 (Bug 1 de la auditoría): notifica a todas las páginas de la extensión que
 * el estado de bloqueo cambió (por ejemplo un bloqueo iniciado desde el teléfono),
 * para que el popup y las subpáginas actualicen su UI al instante.
 */
function broadcastLockState(locked, remainingSeconds) {
    const msg = { action: 'lockStateChanged', isLocked: locked, remainingSeconds: remainingSeconds };
    try {
        chrome.runtime.sendMessage(msg, () => {});
    } catch (e) {}
    try {
        chrome.tabs.query({}, (tabs) => {
            for (const t of tabs) {
                try { chrome.tabs.sendMessage(t.id, msg).catch(() => {}); } catch (e2) {}
            }
        });
    } catch (e) {}
}

/**
 * Actualiza una configuración en memoria + storage local y la publica en
 * Firebase /users/<target>/config/ para que la app Android la respete.
 */
function setSetting(setting, value, callback) {
    const target = getTargetKey();
    if (setting === 'darkMode') {
        // V24: el modo oscuro es independiente por dispositivo. Solo se guarda
        // localmente (storage + memoria) y se difunde dentro de la extensión;
        // ya NO se publica en /config para no forzar el tema de la app Android.
        darkModeEnabled = !!value;
        chrome.storage.local.set({ darkModeEnabled }, () => {
            broadcastSettingsChanged();
            if (typeof callback === 'function') callback();
        });
    } else if (setting === 'crossDeviceLock') {
        crossDeviceLockEnabled = !!value;
        chrome.storage.local.set({ crossDeviceLockEnabled }, () => {
            fetchDb(`/users/${target}/config/cross_device_lock_enabled.json`, {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(crossDeviceLockEnabled)
            }).catch(() => {});
            broadcastSettingsChanged();
            if (typeof callback === 'function') callback();
        });
    } else if (setting === 'pomodoroEnabled') {
        pomodoroEnabled = !!value;
        chrome.storage.local.set({ pomodoroEnabled }, () => {
            fetchDb(`/users/${target}/config/pomodoro_enabled.json`, {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(pomodoroEnabled)
            }).catch(() => {});
            broadcastSettingsChanged();
            if (typeof callback === 'function') callback();
        });
    } else if (setting === 'pomodoroWork') {
        const clamped = Math.min(Math.max(parseInt(value, 10) || 25, 1), POMODORO_MAX_WORK_MINUTES);
        pomodoroWorkMinutes = clamped;
        chrome.storage.local.set({ pomodoroWorkMinutes: clamped }, () => {
            fetchDb(`/users/${target}/config/pomodoro_work_minutes.json`, {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(clamped)
            }).catch(() => {});
            broadcastSettingsChanged();
            if (typeof callback === 'function') callback();
        });
    } else if (setting === 'pomodoroRest') {
        const clamped = Math.min(Math.max(parseInt(value, 10) || 5, 1), POMODORO_MAX_REST_MINUTES);
        pomodoroRestMinutes = clamped;
        chrome.storage.local.set({ pomodoroRestMinutes: clamped }, () => {
            fetchDb(`/users/${target}/config/pomodoro_rest_minutes.json`, {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(clamped)
            }).catch(() => {});
            broadcastSettingsChanged();
            if (typeof callback === 'function') callback();
        });
    } else if (setting === 'pomodoroRestCount') {
        const clamped = Math.min(Math.max(parseInt(value, 10) || 1, 1), 6);
        pomodoroRestCount = clamped;
        chrome.storage.local.set({ pomodoroRestCount: clamped }, () => {
            fetchDb(`/users/${target}/config/pomodoro_rest_count.json`, {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(clamped)
            }).catch(() => {});
            broadcastSettingsChanged();
            if (typeof callback === 'function') callback();
        });
    } else {
        if (typeof callback === 'function') callback();
    }
}

// V24: límites (maxRest, maxRestCount) según la duración total del enfoque (espejo Android)
function computePomodoroLimits(totalMinutes) {
    if (totalMinutes < 10) return { maxRest: 0, maxRestCount: 0 };
    if (totalMinutes <= 30) return { maxRest: 5, maxRestCount: 1 };
    if (totalMinutes <= 60) return { maxRest: 10, maxRestCount: 2 };
    if (totalMinutes <= 120) return { maxRest: 15, maxRestCount: 3 };
    if (totalMinutes <= 180) return { maxRest: 20, maxRestCount: 4 };
    return { maxRest: 20, maxRestCount: 6 };
}

// V24: genera las fases (work/rest) de un enfoque Pomodoro. Empieza y termina en trabajo.
function buildPomodoroSchedule(totalMinutes, restCount, restMinutes) {
    if (totalMinutes < 10) return [];
    const { maxRest, maxRestCount } = computePomodoroLimits(totalMinutes);
    const rc = Math.min(Math.max(restCount || 1, 1), maxRestCount);
    const rm = Math.min(Math.max(restMinutes || 1, 1), maxRest);
    const totalMs = totalMinutes * 60000;
    const restMs = rm * 60000;
    const workBlocks = rc + 1;
    const workMs = Math.floor((totalMs - rc * restMs) / workBlocks);
    const phases = [];
    let t = Date.now();
    for (let i = 0; i < rc; i++) {
        phases.push({ type: 'work', start_ms: t, end_ms: t + workMs });
        t += workMs;
        phases.push({ type: 'rest', start_ms: t, end_ms: t + restMs });
        t += restMs;
    }
    phases.push({ type: 'work', start_ms: t, end_ms: t + workMs });
    return phases;
}

// V24: fase actual del Pomodoro en `now` (null si no hay Pomodoro activo)
function currentPomodoroPhase(now) {
    if (!Array.isArray(pomodoroPhases)) return null;
    return pomodoroPhases.find(p => now >= p.start_ms && now < p.end_ms) || null;
}

function startBackgroundTimer() {
    clearInterval(lockInterval);
    let wasInRest = false;
    lockInterval = setInterval(() => {
        const now = Date.now();
        const phase = currentPomodoroPhase(now);
        const inRest = !!(phase && phase.type === 'rest');

        // V24: tregua libre durante las fases de descanso (se liberan los sitios bloqueados)
        if (inRest && !wasInRest) {
            wasInRest = true;
            updateNetRules();
            broadcastLockState(true, remainingSeconds);
            broadcastPhase('rest', phase);
        } else if (!inRest && wasInRest) {
            wasInRest = false;
            updateNetRules();
            broadcastPhase('work', phase);
        }
        // Finaliza tregua si aplica
        if (treguaUntil > 0 && Date.now() >= treguaUntil) {
            treguaUntil = 0;
            treguaCooldownUntil = Date.now() + (10 * 60 * 1000); // 10 mins cooldown
            updateNetRules(); // Restaurar el bloqueo
        }

        if (remainingSeconds > 0) {
            remainingSeconds--;
        } else {
            isLocked = false;
            clearInterval(lockInterval);
            pomodoroPhases = [];
            chrome.storage.local.set({ pomodoroPhases });
            updateNetRules();
            pushLockStateToFirebase(false, 0);
            broadcastPhase('none', null);
        }
    }, 1000);
}

// V24: notifica a las páginas de la extensión la fase actual del Pomodoro
function broadcastPhase(type, phase) {
    const msg = {
        action: 'pomodoroPhaseChanged',
        type: type,
        phase: phase || null
    };
    try {
        chrome.runtime.sendMessage(msg, () => {});
    } catch (e) {}
    try {
        chrome.tabs.query({}, (tabs) => {
            for (const t of tabs) {
                try { chrome.tabs.sendMessage(t.id, msg).catch(() => {}); } catch (e2) {}
            }
        });
    } catch (e) {}
}

// ================================================================================
// ESCÁNER Y CONEXIÓN SILENCIOSA EN RED LOCAL (LAN / WI-FI)
// ================================================================================
let cachedLanIp = null;
let isLanActive = false;
let isScanning = false;
let lanWebSocket = null;

// V24 (Propuesta 4): WebSocket local LAN para actualizaciones sub-10ms.
// Se conecta a ws://IP:8888 cuando se detecta el teléfono y recibe el estado
// en vivo; ante cualquier error se cae al polling de Firebase (modo resiliente).
function connectLanWebSocket() {
    if (lanWebSocket || !cachedLanIp) return;
    const wsUrl = `ws://${cachedLanIp}:8888/`;
    try {
        lanWebSocket = new WebSocket(wsUrl);
    } catch (e) {
        lanWebSocket = null;
        return;
    }

    lanWebSocket.onopen = () => {
        console.log("ZEN_LAN: WebSocket conectado a", wsUrl);
    };

    lanWebSocket.onmessage = (event) => {
        let data;
        try {
            data = JSON.parse(event.data);
        } catch (e) {
            return;
        }
        if (!data || data.status !== 'ok') return;
        lastLanUpdate = Date.now();
        isLanActive = true;
        // V24.1: adoptar el nodo real del teléfono que llega por LAN
        if (data.target_key) {
            const adopted = adoptPairedTargetKey(data.target_key);
            if (adopted) pollFirebaseSync();
        }
        connectedDeviceInfo = {
            brand: data.brand || 'TECNO',
            model: data.model || 'POVA 6',
            isLan: true,
            ip: cachedLanIp
        };
        // Estado de bloqueo en tiempo real
        if (typeof data.is_locked === 'boolean' && typeof data.remaining_seconds === 'number') {
            const diffSecs = data.remaining_seconds;
            const lockedRemote = data.is_locked && diffSecs > 0;
            if (lockedRemote && !isLocked) {
                isLocked = true;
                remainingSeconds = diffSecs;
                updateNetRules();
                startBackgroundTimer();
                broadcastLockState(true, remainingSeconds);
            } else if (!lockedRemote && isLocked) {
                isLocked = false;
                remainingSeconds = 0;
                updateNetRules();
                broadcastLockState(false, 0);
            } else if (lockedRemote && isLocked) {
                remainingSeconds = Math.max(remainingSeconds, diffSecs);
            }
        }
        // Ajustes Pomodoro en tiempo real
        let pomodoroChanged = false;
        if (typeof data.pomodoro_enabled === 'boolean' && data.pomodoro_enabled !== pomodoroEnabled) {
            pomodoroEnabled = data.pomodoro_enabled;
            chrome.storage.local.set({ pomodoroEnabled });
            pomodoroChanged = true;
        }
        if (typeof data.pomodoro_work_minutes === 'number') {
            const w = Math.min(Math.max(data.pomodoro_work_minutes, 1), POMODORO_MAX_WORK_MINUTES);
            if (w !== pomodoroWorkMinutes) {
                pomodoroWorkMinutes = w;
                chrome.storage.local.set({ pomodoroWorkMinutes: w });
                pomodoroChanged = true;
            }
        }
        if (typeof data.pomodoro_rest_minutes === 'number') {
            const r = Math.min(Math.max(data.pomodoro_rest_minutes, 1), POMODORO_MAX_REST_MINUTES);
            if (r !== pomodoroRestMinutes) {
                pomodoroRestMinutes = r;
                chrome.storage.local.set({ pomodoroRestMinutes: r });
                pomodoroChanged = true;
            }
        }
        if (typeof data.pomodoro_rest_count === 'number') {
            const c = Math.min(Math.max(data.pomodoro_rest_count, 1), 6);
            if (c !== pomodoroRestCount) {
                pomodoroRestCount = c;
                chrome.storage.local.set({ pomodoroRestCount: c });
                pomodoroChanged = true;
            }
        }
        if (pomodoroChanged) broadcastSettingsChanged();
        // V24: replicar fases Pomodoro enviadas por el teléfono en tiempo real
        if (Array.isArray(data.phases) && data.phases.length > 0) {
            if (JSON.stringify(pomodoroPhases) !== JSON.stringify(data.phases)) {
                pomodoroPhases = data.phases;
                chrome.storage.local.set({ pomodoroPhases });
            }
        }
        // Solicitar el estado en cada latido del navegador (responderá el servidor)
        try { lanWebSocket.send('status'); } catch (e) {}
    };

    lanWebSocket.onerror = () => {
        try { lanWebSocket.close(); } catch (e) {}
        lanWebSocket = null;
    };

    lanWebSocket.onclose = () => {
        lanWebSocket = null;
        // La conexión LAN cayó: dejar que el polling de Firebase tome el control
        if (isLanActive && !cachedLanIp) isLanActive = false;
    };
}

let lastLanUpdate = 0;

async function scanLanNetwork() {
    if (cachedLanIp) {
        await checkLanIp(cachedLanIp, 2000);
        // Reintentar el WebSocket si la IP sigue viva pero la conexión se cayó
        if (cachedLanIp && !lanWebSocket) connectLanWebSocket();
        return;
    }

    if (isScanning) return;
    isScanning = true;

    const priorityIps = [
        "192.168.43.1", // Hotspot predeterminado Android
        "192.168.1.1", "192.168.0.1", "10.0.0.1", "172.20.10.1", "127.0.0.1"
    ];

    for (const ip of priorityIps) {
        await checkLanIp(ip, 1200);
        if (cachedLanIp) { isScanning = false; return; }
    }

    // Escanear redes 192.168.1.X y 192.168.0.X en lotes de 20 para no saturar los sockets de Chrome
    const allIps = [];
    for (let i = 2; i <= 254; i++) {
        allIps.push(`192.168.1.${i}`);
        allIps.push(`192.168.0.${i}`);
    }

    for (let i = 0; i < allIps.length; i += 20) {
        if (cachedLanIp) break;
        const batch = allIps.slice(i, i + 20);
        await Promise.allSettled(batch.map(ip => checkLanIp(ip, 1200)));
        await new Promise(resolve => setTimeout(resolve, 50)); // Breve pausa entre lotes
    }
    
    isScanning = false;
}

function checkLanIp(ip, timeoutMs = 1200) {
    return new Promise((resolve, reject) => {
        const controller = new AbortController();
        const timeoutId = setTimeout(() => controller.abort(), timeoutMs);

        fetch(`http://${ip}:8888/status`, { signal: controller.signal })
            .then(res => res.json())
            .then(data => {
                clearTimeout(timeoutId);
                if (data && data.status === "ok") {
                    cachedLanIp = ip;
                    isLanActive = true;
                    connectedDeviceInfo = {
                        brand: data.brand || "TECNO",
                        model: data.model || "POVA 6",
                        isLan: true,
                        ip: ip
                    };
                    // V24 (Propuesta 4): abrir/reabrir el WebSocket local para sub-10ms
                    connectLanWebSocket();
                    resolve(true);
                } else {
                    reject();
                }
            })
            .catch(() => {
                clearTimeout(timeoutId);
                if (cachedLanIp === ip) {
                    cachedLanIp = null;
                    isLanActive = false;
                }
                reject();
            });
    });
}

setInterval(scanLanNetwork, 5000); // Ciclo de escaneo cada 5 segundos si no hay IP activa
scanLanNetwork();

// ================================================================================
// FIREBASE REALTIME DATABASE SYNC
// ================================================================================

function pushLockStateToFirebase(locked, durationMinutes) {
    // V20: si el bloqueo cruzado está desactivado en el teléfono, no publicar el estado
    if (!crossDeviceLockEnabled) return;
    const target = getTargetKey();
    const expiresAt = locked ? (Date.now() + (durationMinutes * 60 * 1000)) : 0;
    const payload = {
        is_locked: locked,
        expires_at: expiresAt,
        updated_at: Date.now(),
        source_device: "chrome_extension",
        // V24: fases del Pomodoro para que el teléfono las replique en su pantalla de bloqueo
        pomodoro_enabled: locked && pomodoroPhases.length > 0,
        phases: locked ? pomodoroPhases : []
    };

    fetchDb(`/users/${target}/lock_state.json`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload)
    }).catch(() => {});
}

// V20: el icono de la extensión ya NO muestra ningún badge (ni cuadro rojo/verde
// ni emoji). El estado de conexión vive solo en el puntico del popup (#conn-dot).
function updateExtensionBadge(isConnected) {
    try {
        chrome.action.setBadgeText({ text: "" });
    } catch (e) {
        // Ignore in background
    }
}

// Configurar alarmas de Chrome (Manifest V3 Service Worker keeper)
chrome.alarms.create("syncAlarm", { periodInMinutes: 0.5 });
chrome.alarms.onAlarm.addListener((alarm) => {
    if (alarm.name === "syncAlarm") {
        pollFirebaseSync();
        scanLanNetwork();
    }
});

// V24: despertar el Service Worker (MV3) inmediatamente al iniciar el navegador
// o al actualizar/instalar la extensión.
chrome.runtime.onStartup.addListener(() => {
    try { chrome.alarms.create("syncAlarm", { periodInMinutes: 0.5 }); } catch (e) {}
    pollFirebaseSync();
    scanLanNetwork();
});
chrome.runtime.onInstalled.addListener(() => {
    try { chrome.alarms.create("syncAlarm", { periodInMinutes: 0.5 }); } catch (e) {}
    pollFirebaseSync();
});

// ============================================================================
// FASE 3: CÓDIGO DE RETO DE FIN ANTICIPADO.
// El teléfono publica /users/<UID>/device_info/challenge_code = {value, expiresAt}.
// Al verlo por primera vez (y no expirado), mostramos una NOTIFICACIÓN con el
// código. Cuando expira, limpiamos la notificación automáticamente.
// ============================================================================
let lastChallengeShown = null;

function handleChallengeCode(deviceData) {
    const cc = deviceData && deviceData.challenge_code;
    if (!cc || !cc.value) return;
    if (cc.expiresAt && Date.now() > cc.expiresAt) return; // ya expiró, ignorar
    if (cc.value === lastChallengeShown) return;           // ya notificado
    lastChallengeShown = cc.value;
    try {
        chrome.notifications.create(`challenge_${cc.value}`, {
            type: "basic",
            iconUrl: "icons/icon128.png",
            title: "🔑 Código de verificación",
            message: `Tu teléfono solicita este código: ${cc.value}\nTecléalo en la app para validar tu actividad terminada.`,
            priority: 2,
            requireInteraction: true
        });
    } catch (e) { console.warn("challenge notification:", e); }
    if (cc.expiresAt) {
        try { chrome.alarms.create(`challengeClear_${cc.value}`, { when: cc.expiresAt }); } catch (e) {}
    }
}

chrome.alarms.onAlarm.addListener((alarm) => {
    if (alarm.name && alarm.name.startsWith("challengeClear_")) {
        const code = alarm.name.replace("challengeClear_", "");
        chrome.notifications.clear(`challenge_${code}`);
    }
});

async function pollFirebaseSync(forceRefresh = false) {
    const target = getTargetKey();
    const now = Date.now();

    // Siempre re-evaluar cada ~30 s para regresar automático a LAN o Tailscale si vuelven
    const mode = await resolveActiveBackend(false);

    // OEMB Cloud (LAN o Tailscale): SSE "susurritos" instantáneos + chequeo ligero /api/sync/version
    if (mode === "oemb_lan" || mode === "oemb_ts") {
        try {
            const base = oembServerUrl;
            const hdr = (!forceRefresh && oembLastVersionEtag) ? { "If-None-Match": oembLastVersionEtag } : {};
            const r = await fetch(`${base}/api/sync/version`, { credentials: "include", cache: "no-store", headers: hdr });
            if (r.status === 401) {
                oembSessionReady = false;
                closeOembStream();
                if (!isLanActive) updateExtensionBadge(false);
                return;
            }
            oembSessionReady = true;
            connectOembStream(base);
            if (!forceRefresh && r.status === 304 && (now - oembLastPingSent) < 20000) {
                return; // Nada cambió y el latido sigue fresco: 0 bytes de trabajo
            }
            if (r.ok) {
                const et = r.headers.get("etag");
                if (et) oembLastVersionEtag = et;
            }
        } catch (e) {
            oembLastProbeAt = 0;
            closeOembStream();
            if (!isLanActive) {
                connectedDeviceInfo = null;
                updateExtensionBadge(false);
            }
            return;
        }
    } else {
        closeOembStream();
        if (!forceRefresh && (now - oembLastPingSent) < 30000) {
            // Fallback en Neon: frenar el poll a máximo 1 vez cada 30 s para no quemar los 5 GB
            return;
        }
    }

    // 1. Enviar latido de la Extensión cada 20 s en OEMB Cloud (el teléfono exige < 30 s)
    if (syncBackend !== "oemb" || (now - oembLastPingSent) >= 20000) {
        oembLastPingSent = now;
        fetchDb(`/users/${target}/device_info/extension_last_ping.json`, {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(now)
        }).catch(() => {});
    }

    // 2. Si LAN está activo, priorizar la conexión LAN local
    if (isLanActive && connectedDeviceInfo && connectedDeviceInfo.isLan) {
        updateExtensionBadge(true);
    }

    // 3. Obtener información de dispositivo Android en la nube y comprobar latido
    fetchDb(`/users/${target}/device_info.json`)
        .then(res => res ? res.json() : null)
        .then(deviceData => {
            // FASE 3: si el teléfono publicó un código de reto, mostrar notificación
            handleChallengeCode(deviceData);
            if (deviceData && (deviceData.brand || deviceData.model)) {
                // V24.1: adoptar el nodo real del teléfono si lo publica
                if (deviceData.target_key) {
                    const adopted = adoptPairedTargetKey(deviceData.target_key);
                    if (adopted && target !== getTargetKey()) {
                        pollFirebaseSync();
                    }
                }
                const androidPing = deviceData.android_last_ping || deviceData.last_ping || 0;
                // El teléfono envía heartbeat cada 60 s: margen de 90 s para no parpadear en rojo
                const isOnline = (now - androidPing < 90000);
                if (isOnline) {
                    connectedDeviceInfo = deviceData;
                    updateExtensionBadge(true);
                } else if (!isLanActive) {
                    connectedDeviceInfo = null;
                    updateExtensionBadge(false);
                }
            } else if (!isLanActive) {
                connectedDeviceInfo = null;
                updateExtensionBadge(false);
            }
        })
        .catch(() => {
            if (!isLanActive) {
                connectedDeviceInfo = null;
                updateExtensionBadge(false);
            }
        });

    // 4. Sincronizar configuración compartida y estado de bloqueo (escucha Android -> Chrome)
    // V24 (Bug 1 de la auditoría): leer /config y /lock_state EN PARALELO para que un
    // bloqueo iniciado desde el teléfono se aplique sin esperar a la lectura de config.
    fetchDb(`/users/${target}/config.json`)
        .then(res => res ? res.json() : null)
        .then(config => {
            let changed = false;

            if (config && typeof config.cross_device_lock_enabled === 'boolean') {
                if (crossDeviceLockEnabled !== config.cross_device_lock_enabled) {
                    crossDeviceLockEnabled = config.cross_device_lock_enabled;
                    chrome.storage.local.set({ crossDeviceLockEnabled });
                    changed = true;
                }
            } else if (config && config.cross_device_lock_enabled === null) {
                if (crossDeviceLockEnabled !== true) {
                    crossDeviceLockEnabled = true;
                    changed = true;
                }
            }

            // V24: el modo oscuro ya NO se sincroniza desde el teléfono.
            // Cada dispositivo conserva su propio tema (Bug 2 de la auditoría).

            // V24 (Propuesta 1): aplicar ajustes Pomodoro llegados desde el teléfono
            if (config && typeof config.pomodoro_enabled === 'boolean') {
                if (pomodoroEnabled !== config.pomodoro_enabled) {
                    pomodoroEnabled = config.pomodoro_enabled;
                    chrome.storage.local.set({ pomodoroEnabled });
                    changed = true;
                }
            }
            if (config && typeof config.pomodoro_work_minutes === 'number') {
                const w = Math.min(Math.max(config.pomodoro_work_minutes, 1), POMODORO_MAX_WORK_MINUTES);
                if (pomodoroWorkMinutes !== w) {
                    pomodoroWorkMinutes = w;
                    chrome.storage.local.set({ pomodoroWorkMinutes: w });
                    changed = true;
                }
            }
            if (config && typeof config.pomodoro_rest_minutes === 'number') {
                const r = Math.min(Math.max(config.pomodoro_rest_minutes, 1), POMODORO_MAX_REST_MINUTES);
                if (pomodoroRestMinutes !== r) {
                    pomodoroRestMinutes = r;
                    chrome.storage.local.set({ pomodoroRestMinutes: r });
                    changed = true;
                }
            }
            if (config && typeof config.pomodoro_rest_count === 'number') {
                const c = Math.min(Math.max(config.pomodoro_rest_count, 1), 6);
                if (pomodoroRestCount !== c) {
                    pomodoroRestCount = c;
                    chrome.storage.local.set({ pomodoroRestCount: c });
                    changed = true;
                }
            }

            if (changed) broadcastSettingsChanged();
        })
        .catch(() => {});

    fetchDb(`/users/${target}/lock_state.json`)
        .then(res => res ? res.json() : null)
        .then(lockState => {
            if (!lockState || !crossDeviceLockEnabled) return;
            if (lockState.is_locked && lockState.expires_at > now) {
                const diffSecs = Math.floor((lockState.expires_at - now) / 1000);
                // V24: replicar las fases Pomodoro que el teléfono haya publicado
                if (Array.isArray(lockState.phases)) {
                    const changedPhases = JSON.stringify(pomodoroPhases) !== JSON.stringify(lockState.phases);
                    pomodoroPhases = lockState.phases;
                    if (changedPhases) chrome.storage.local.set({ pomodoroPhases });
                } else if (pomodoroPhases.length > 0) {
                    pomodoroPhases = [];
                    chrome.storage.local.set({ pomodoroPhases });
                }
                if (!isLocked && diffSecs > 0) {
                    isLocked = true;
                    remainingSeconds = diffSecs;
                    updateNetRules();
                    startBackgroundTimer();
                    broadcastLockState(true, remainingSeconds);
                }
            } else if (!lockState.is_locked && isLocked) {
                isLocked = false;
                remainingSeconds = 0;
                pomodoroPhases = [];
                chrome.storage.local.set({ pomodoroPhases });
                updateNetRules();
                broadcastLockState(false, 0);
            }
        })
        .catch(() => {});

    // V24 (Propuesta 2): tregua verificada por el 2º dispositivo.
    // Si el teléfono aprobó la solicitud hecha desde la extensión, conceder 5 min.
    fetchDb(`/users/${target}/tregua_request.json`)
        .then(res => res ? res.json() : null)
        .then(treguaReq => {
            if (!treguaReq) return;
            if (treguaReq.requester === 'chrome_extension' && treguaReq.approved === true) {
                treguaUntil = Date.now() + (5 * 60 * 1000);
                updateNetRules();
                
                if (!isLocked) {
                    isLocked = true;
                    updateNetRules();
                    startBackgroundTimer();
                }
                
                broadcastLockState(true, remainingSeconds); // Retiene el timer original
                try {
                    chrome.runtime.sendMessage({ action: 'treguaApproved' }, () => {});
                } catch (e) {}
                // Limpiar la solicitud para que no se re-procese
                fetchDb(`/users/${target}/tregua_request.json`, { method: 'DELETE' }).catch(() => {});
            }
        })
        .catch(() => {});
}

// V20: garantizar que el icono nunca muestre un badge (punto rojo/verde) al despertar
try { chrome.action.setBadgeText({ text: "" }); } catch (e) {}

setInterval(pollFirebaseSync, 10000);
pollFirebaseSync();
