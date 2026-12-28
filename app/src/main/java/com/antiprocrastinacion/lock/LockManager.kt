package com.antiprocrastinacion.lock

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlin.math.roundToInt
import kotlinx.coroutines.*

// V24: fase del Pomodoro sincronizado (trabajo o descanso) con tiempos absolutos
// V45.2: lockLevel = nivel de bloqueo de ESTA fase cuando nace del plan de
// actividades ("total" | "work_study" | "no_social" | "none"); null = total.
data class PomodoroPhase(val type: String, val startTime: Long, val endTime: Long, val title: String = "", val lockLevel: String? = null)

// V42: vínculo bloque-de-TRABAJO del plan de acción ↔ un check (ítem) del planificador
// del día. Cuando phaseEnd llega, el ítem se marca automáticamente y sincroniza a PC.
data class FocusItemBinding(
    val phaseStart: Long,
    val phaseEnd: Long,
    val widgetId: String,
    val itemIndex: Int
)

/** Resultado de "Ya terminé mi actividad" (Fase 2/3: R1+R2). */
data class EarlyFinishResult(
    val finishedAll: Boolean,
    val minutesGranted: Int,
    val nextTitle: String,
    // FASE 3: historial acumulado de la sesión para el mensaje de recompensa completo
    val completedTitles: List<String> = emptyList(),
    val totalGrantedSoFar: Int = 0
)

/** FASE 3: una actividad terminada antes de tiempo (para el log de recompensas). */
data class EarlyFinishEntry(
    val title: String = "",
    val minutes: Int = 0
)

// V32: segmento del plan de actividades (trabajo con título o descanso) del Modo Enfoque
// V33: una actividad puede llevar descansos INTERNOS (se restan de su tiempo, la actividad
// se divide en bloques iguales) y los descansos pueden ser EXTERNOS (entre actividades,
// se suman al total). Un descanso exterior exige una actividad después.
data class FocusSegment(
    val type: String,
    val title: String,
    val durationMinutes: Int,
    val internalBreakCount: Int = 0,
    val internalBreakMinutes: Int = 5,
    // V42.1: nivel de bloqueo de la actividad cuando nace de un plan de acción
    // ("total" | "work_study" | "no_social" | "none"); null = modo global de la sesión.
    val lockLevel: String? = null
)

/** Presupuesto total permitido de descansos internos: 15% de la duración, redondeado al entero más cercano (mitades hacia arriba). */
fun maxInternalBreakBudgetMinutes(durationMinutes: Int): Int =
    (durationMinutes * 15.0 / 100.0).roundToInt()

/** V33: valida el plan. Devuelve null si es válido o un mensaje de error si no. */
fun validateFocusPlan(plan: List<FocusSegment>): String? {
    if (plan.isEmpty()) return null
    if (plan.none { it.type != "rest" }) return "El plan necesita al menos una actividad."
    if (plan.first().type == "rest") return "El plan no puede empezar con un descanso."
    if (plan.last().type == "rest") return "Un descanso exterior necesita una actividad después: quítalo o añade otra actividad."
    for (i in 0 until plan.size - 1) {
        if (plan[i].type == "rest" && plan[i + 1].type == "rest") {
            return "No pueden ir dos descansos exteriores seguidos."
        }
    }
    for (seg in plan) {
        if (seg.type == "rest") continue
        val n = seg.internalBreakCount.coerceAtLeast(0)
        val bm = seg.internalBreakMinutes.coerceAtLeast(1)
        val budget = maxInternalBreakBudgetMinutes(seg.durationMinutes)
        if (n > 0 && n * bm > budget) {
            return "'${seg.title.ifBlank { "Actividad" }}': los descansos internos (${n * bm} min) superan el 15% de su tiempo (${seg.durationMinutes} min → máx $budget min)."
        }
    }
    return null
}

class LockManager private constructor(context: Context) {
    // V31: contexto de aplicación (para WRITE_SETTINGS, dialer/SMS y clasificación de apps)
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences = context.getSharedPreferences("anti_procrastinacion_prefs", Context.MODE_PRIVATE)

    // Servidor LAN para descubrimiento local por Wi-Fi
    val lanServer = LanServer(context, this)

    // Backend Neon (ex-Firebase). Cliente HTTP síncrono ejecutado fuera del hilo principal.
    private val neonScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun postMain(block: () -> Unit) {
        mainHandler.post(block)
    }

    private fun neonLaunch(block: suspend CoroutineScope.() -> Unit) {
        try {
            neonScope.launch {
                try {
                    block()
                } catch (e: Exception) {
                    android.util.Log.e("NEON", "neonLaunch error: ${e.message}")
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("NEON", "neonLaunch launch error: ${e.message}")
        }
    }

    /** Bucle de sondeo periódico a Neon (reemplaza los listeners en tiempo real de RTDB). */
    private val pollJobs = mutableMapOf<String, Job>()
    private val pollBlocks = java.util.concurrent.ConcurrentHashMap<String, suspend () -> Unit>()

    private fun triggerPollNow(name: String) {
        val block = pollBlocks[name] ?: return
        if (!SyncGuard.isNetworkAllowed(appContext)) return
        neonLaunch { block() }
    }

    private fun pollEvery(name: String, intervalMs: Long, block: suspend () -> Unit): Job {
        pollJobs[name]?.cancel()
        pollBlocks[name] = block
        val job = neonScope.launch {
            while (isActive) {
                val critical = name == "lockState" || name == "tregua" || name == "authReq"
                if (SyncGuard.isNetworkAllowed(appContext) && ((critical && isLocked) || SyncGuard.isScreenOn(appContext))) {
                    try {
                        block()
                    } catch (e: Exception) {
                        android.util.Log.e("NEON", "poll $name: ${e.message}")
                    }
                }
                delay(intervalMs)
            }
        }
        pollJobs[name] = job
        return job
    }

    private fun cancelPoll(name: String) {
        pollBlocks.remove(name)
        pollJobs.remove(name)?.cancel()
    }

    /** Gson compartido para todas las serializaciones en LockManager. */
    private val gson = Gson()

    /** Lee un Map<String, Long> de SharedPreferences, aplica [block] y persiste el resultado. */
    private fun modifyPrefsMap(key: String, block: (MutableMap<String, Long>) -> Unit) {
        try {
            val type = object : TypeToken<Map<String, Long>>() {}.type
            val map = (prefs.getString(key, null)?.let {
                gson.fromJson<Map<String, Long>>(it, type) ?: emptyMap()
            } ?: emptyMap()).toMutableMap()
            block(map)
            prefs.edit().putString(key, gson.toJson(map)).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    init {
        SyncGuard.init(appContext)
        OembClient.startStream { scope, date ->
            when (scope) {
                "notes" -> triggerPollNow("notes")
                "apCalendar" -> triggerPollNow("calendar")
                "apPlanner" -> activePlannerDate?.let { d ->
                    if (date == null || date == d) {
                        triggerPollNow("planner-$d")
                        triggerPollNow("plannerLock-$d")
                    }
                }
                "apState" -> {
                    triggerPollNow("extPing")
                    triggerPollNow("lockState")
                    triggerPollNow("config")
                    triggerPollNow("tregua")
                    triggerPollNow("authReq")
                }
                "plan2027" -> plan2027Version.value++
            }
        }
        // Inicializar clave de dispositivo única si no existe
        if (prefs.getString("device_unique_pin", null) == null) {
            val randomPin = "FOC-" + (1000..9999).random()
            prefs.edit().putString("device_unique_pin", randomPin).apply()
        } else {
            // Migración: prefijo antiguo -> nuevo (mantiene la sincronía entre
            // lo mostrado al usuario y la clave usada en Firebase).
            val old = prefs.getString("device_unique_pin", null)
            if (old != null && old.startsWith("ZEN-")) {
                prefs.edit().putString("device_unique_pin", "FOC-" + old.removePrefix("ZEN-")).apply()
            }
        }
        lanServer.start()

        // Latido inicial a Neon (async, fuera del hilo principal)
        try {
            neonLaunch { pushDeviceHeartbeat() }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    companion object {
        // V31: SINGLETON — el servicio, la activity, el widget y el listener de
        // notificaciones comparten UNA sola instancia (un solo LanServer y latido).
        @Volatile private var instance: LockManager? = null
        val plan2027Version = kotlinx.coroutines.flow.MutableStateFlow(0)

        fun getInstance(context: Context): LockManager {
            val app = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: LockManager(app).also { instance = it }
            }
        }

        private const val KEY_IS_LOCKED = "is_locked"
        private const val KEY_LOCK_END_TIME = "lock_end_time"
        private const val KEY_LONG_PHRASE = "long_phrase"
        private const val KEY_MEDIUM_PHRASE = "medium_phrase"
        private const val KEY_SHORT_PHRASE = "short_phrase"
        
        private const val KEY_TEMP_UNLOCK_END_TIME = "temp_unlock_end_time"
        private const val KEY_COOLDOWN_END_TIME = "cooldown_end_time"
        private const val KEY_ALLOWED_PACKAGES = "allowed_packages"

        // V20: preferencias de ajustes
        private const val KEY_DARK_MODE = "dark_mode_enabled"
        private const val KEY_CROSS_DEVICE_LOCK = "cross_device_lock_enabled"

        // V26: acento del sistema (preset de color elegido en Ajustes -> Colores)
        private const val KEY_ACCENT_PRESET = "accent_preset_key"

        // V24 (Propuesta 1): Pomodoro sincronizado entre dispositivos
        private const val KEY_POMODORO_PHASES = "pomodoro_phases_json"
        // V32: plan de actividades del Modo Enfoque + anuncio de segmento
        private const val KEY_FOCUS_ACTIVITY_PLAN = "focus_activity_plan_json"
        private const val KEY_FOCUS_LAST_ANNOUNCED = "focus_last_announced_segment"
        private const val KEY_FOCUS_EARLY_LOG = "focus_early_finish_log"
        // V42: cola plan-de-acción ↔ checks del planificador
        private const val KEY_FOCUS_ITEM_BINDING = "focus_item_binding_json"
        // V42: planes de acción personalizados armados desde el planificador
        private const val KEY_FOCUS_PLANS = "focus_plans_local_json"
        private const val KEY_FOCUS_SELECTED_PLAN = "focus_selected_plan_id"

        // V28: Modo Escuela/Trabajo (activación + horario L-V)
        private const val KEY_WORK_MODE_ENABLED = "work_mode_enabled"
        private const val KEY_WORK_SCHEDULE = "work_schedule_json"
        private const val KEY_WORK_WHATSAPP_MINUTES = "work_whatsapp_minutes"
        private const val KEY_WORK_WHATSAPP_SESSION_START = "work_whatsapp_session_start"
        const val WORK_MODE_GRACE_MINUTES = 5 // colchón tras la hora de salida

        // V28: configuración de los modos (Paseo / Sin Redes / Enfoque)
        private const val KEY_PASEO_DOPAMINE_MINUTES = "paseo_dopamine_minutes"
        private const val KEY_PASEO_WHATSAPP_MINUTES = "paseo_whatsapp_minutes"
        private const val KEY_PASEO_MUSIC_BLOCKED = "paseo_music_blocked"

        // V29: Modo Paseo — estado de activación y control de uso continuo
        private const val KEY_PASEO_MODE_ENABLED = "paseo_mode_enabled"
        private const val KEY_PASEO_START_TIME = "paseo_start_time"
        private const val KEY_PASEO_USAGE_JSON = "paseo_usage_json"
        private const val KEY_PASEO_BLOCKED_JSON = "paseo_blocked_json"

        private const val KEY_NOSOCIAL_DEFAULT_MINUTES = "nosocial_default_minutes"
        private const val KEY_NOSOCIAL_GRAYSCALE = "nosocial_grayscale"
        private const val KEY_FOCUS_DEFAULT_MINUTES = "focus_default_minutes"

        // V30: Modo Sin Redes — estado activo, límite de uso y tregua propia
        private const val KEY_NOSOCIAL_MODE_ENABLED = "nosocial_mode_enabled"
        private const val KEY_NOSOCIAL_START_TIME = "nosocial_start_time"
        private const val KEY_NOSOCIAL_END_TIME = "nosocial_end_time"
        private const val KEY_NOSOCIAL_USAGE_JSON = "nosocial_usage_json"
        private const val KEY_NOSOCIAL_ALL_BLOCKED_UNTIL = "nosocial_all_blocked_until"
        private const val KEY_NOSOCIAL_TEMP_UNLOCK_UNTIL = "nosocial_temp_unlock_until"
        private const val KEY_NOSOCIAL_TREGUA_COOLDOWN_UNTIL = "nosocial_tregua_cooldown_until"
        // V30: toggle manual de la escala de grises PROPIA de la app
        private const val KEY_APP_GRAYSCALE_MANUAL = "app_grayscale_manual_enabled"

        // V31: AHORRO DE BATERÍA AUTOMÁTICO (se activa con cualquier modo activo)
        private const val KEY_BATTERY_SAVER_BY_APP = "battery_saver_enabled_by_app"
        private const val KEY_BATTERY_SAVER_PREV_STATE = "battery_saver_prev_state"
        private const val KEY_BATTERY_SAVER_NUDGE_SHOWN = "battery_saver_nudge_shown"
        // V31: BLOQUEO DE NOTIFICACIONES (NotificationListenerService)
        private const val KEY_NOTIF_BLOCKING_ENABLED = "notif_blocking_enabled"
        private const val KEY_NOTIF_BLOCKING_ALWAYS = "notif_blocking_always"
        private const val KEY_PASEO_NOTIF_ALLOWED = "paseo_notifications_allowed"

        // V34: Despertador inteligente (alarma de sueño diaria, activación manual)
        private const val KEY_SLEEP_ALARM_ENABLED = "sleep_alarm_enabled"
        private const val KEY_SLEEP_ALARM_WAKE_HOUR = "sleep_alarm_wake_hour"
        private const val KEY_SLEEP_ALARM_WAKE_MINUTE = "sleep_alarm_wake_minute"
        private const val KEY_SLEEP_ALARM_WINDOW = "sleep_alarm_window_minutes"
        private const val KEY_SLEEP_ALARM_BEDTIME = "sleep_alarm_bedtime_ms"
        private const val KEY_SLEEP_ALARM_TIME = "sleep_alarm_computed_ms"
        const val REQUEST_SLEEP_ALARM = 7001
        const val REQUEST_PHASE_ALARM_BASE = 7002 // V47: alarmas de frontera (base + índice)

        const val PASEO_BLOCK_COOLDOWN_MINUTES = 15
        const val WORK_WHATSAPP_COOLDOWN_MINUTES = 15
        const val WORK_TREGUA_MINUTES = 5
        const val WORK_TREGUA_COOLDOWN_MINUTES = 10

        private const val KEY_WORK_WHATSAPP_COOLDOWN_UNTIL = "work_whatsapp_cooldown_until"
        private const val KEY_WORK_TREGUA_UNTIL = "work_tregua_until"
        private const val KEY_WORK_TREGUA_COOLDOWN_UNTIL = "work_tregua_cooldown_until"

        private const val KEY_HOME_FAVORITES = "home_favorites_json"
        private const val KEY_HOME_LAYOUT = "home_layout_v2"
        private const val KEY_HOME_ALIGN = "home_align_v1"

        // V30: constantes del Modo Sin Redes según la visión del usuario
        const val NOSOCIAL_APP_LIMIT_MINUTES = 30      // límite seguido por app permitida
        const val NOSOCIAL_ALL_BLOCKED_MINUTES = 5      // cooldown con TODAS las apps bloqueadas
        const val NOSOCIAL_TREGUA_MINUTES = 5           // tregua de 5 minutos
        const val NOSOCIAL_TREGUA_COOLDOWN_MINUTES = 10 // cooldown de la tregua
        
        // 1. Frases MUY LARGAS (150 a 200 palabras) para "Ya terminé mi actividad"
        val LONG_FINISH_EARLY_PHRASES = listOf(
            "Al tomar la firme decisión de dar por concluida mi actividad antes de tiempo, reconozco plenamente que la verdadera autodisciplina no consiste en buscar atajos hacia la comodidad, sino en honrar cada promesa que me hago a mí mismo. Reconozco que mi mente intentará justificar la pausa y buscará refugio en la gratificación inmediata de una pantalla, pero mi compromiso con el éxito real y con mi propio crecimiento personal se encuentra por encima de cualquier impulso efímero. Cada minuto dedicado a la concentración profunda y al trabajo bien ejecutado añade un valor incalculable a mi futuro, moldeando mi carácter y fortaleciendo mi capacidad de enfoque. Por lo tanto, declaro con total claridad y convicción que soy el único dueño de mi tiempo, que rechazo las distracciones innecesarias y que asumo la responsabilidad absoluta de mis acciones, eligiendo siempre la excelencia sobre la facilidad del momento presente.",
            
            "La prisa por dar por terminada una tarea importante suele ser el reflexionar sobre la impaciencia y el deseo inconsciente de regresar a las distracciones cotidianas que no aportan valor real a mi vida. Al escribir estas palabras de manera pausada y consciente, me obligo a desacelerar el ritmo de mi pensamiento y a cuestionar la verdadera urgencia de desbloquear mi dispositivo. Comprendo que la capacidad de sostener la atención en una sola tarea durante periodos prolongados es una de las virtudes más escasas y valiosas de nuestra época. Cada vez que me detengo a reflexionar antes de actuar impulsivamente, estoy entrenando a mi cerebro para ser más fuerte, más paciente y más resistente al aburrimiento. Elijo proteger mi paz mental y mi rendimiento profesional por encima de la falsa urgencia del entorno digital, manteniendo el control absoluto sobre mis hábitos diarios.",
            
            "Completar mi jornada con integridad requiere honestidad conmigo mismo para evaluar si realmente he entregado mi mejor esfuerzo o si simplemente busco una salida rápida para revisar notificaciones sin importancia. El verdadero progreso no se logra mediante esfuerzos a medias ni con interrupciones constantes, sino a través de la dedicación constante y el respeto riguroso por mi propio tiempo. Al asumir este reto de escritura prolongado, acepto que el camino hacia mis grandes metas requiere sacrificio, paciencia y una determinación inquebrantable que no se doblega ante la comodidad momentánea. Reafirmo mi decisión de mantener la mente despejada, libre de la necesidad constante de estímulos digitales, y me comprometo a continuar trabajando con foco, disciplina y claridad de propósito en todo lo que emprenda.",
            
            "La autodisciplina no es un castigo ni una limitación, sino la mayor demostración de respeto que puedo ofrecerme a mí mismo y a mis sueños a largo plazo. Cuando elijo dar por finalizada mi actividad de manera anticipada, debo estar completamente seguro de que he agotado todo mi potencial creativo y productivo en el periodo asignado. No permitiré que el aburrimiento temporal ni la ansiedad por revisar las redes sociales dicten el ritmo de mi jornada diaria. Cada palabra que escribo cuidadosamente en este texto refuerza mi voluntad, fortalece mi paciencia y me recuerda que los grandes logros requieren tiempo, constancia y una mente serena capaz de dominar las tentaciones pasajeras. Tomo las riendas de mi atención y continúo avanzando hacia mi propósito con absoluta firmeza.",
            
            "El tiempo que dedico al trabajo profundo y sin interrupciones es la inversión más valiosa que puedo hacer en mi desarrollo personal y profesional. Al intentar desbloquear mi dispositivo antes de que el temporizador llegue a su fin, me detengo a considerar si esta decisión responde a una necesidad genuina o al simple hábito automático de buscar distracción. Elijo la conciencia sobre la impulsividad y la paciencia sobre la inmediatez. Reconozco que la capacidad de enfocarme sin desviarme es la clave fundamental para alcanzar la excelencia en cualquier área de mi vida. Con cada línea escrita de forma correcta, reafirmo mi compromiso de mantener la mente centrada, proteger mi espacio de trabajo y actuar siempre con absoluta disciplina."
        )

        // 2. Colección de 100 FRASES MEDIANAS (20 a 50 palabras) para la Tregua Temporal
        val MEDIUM_TEMP_UNLOCK_PHRASES = listOf(
            "Acepto esta breve tregua de cinco minutos para atender una necesidad puntual, comprometiéndome a regresar de inmediato a mi actividad principal tan pronto como concluya este tiempo.",
            "Utilizaré estos cinco minutos de acceso temporal de manera consciente y responsable, evitando caer en la trampa del desplazamiento infinito y protegiendo mi enfoque de trabajo.",
            "Esta pausa temporal es un beneficio breve y controlled. Me mantendré atento al tiempo para retomar mis tareas sin perder el ritmo de productividad que he construido.",
            "Reconozco que el tiempo de esta tregua es limitado. Atenderé únicamente lo estrictamente necesario y cerraré la aplicación para continuar con mi sesión de enfoque profundo.",
            "Aprovecho este breve intervalo con propósito claro y sin desviarme hacia distracciones innecesarias, preparado para retornar de inmediato a mi objetivo principal.",
            "El control de mis impulsos me permite usar la tecnología como una herramienta útil, sin permitir que consuma mi tiempo de valor ni altere mi planificación diaria.",
            "Mantengo la mente centrada durante esta pausa corta, recordando que cada minuto invertido con disciplina me acerca a mis objetivos más importantes.",
            "Esta tregua es un descanso consciente y breve. No permitiré que se convierta en una distracción prolongada que arruine la jornada de trabajo que he iniciado.",
            "Respeto los límites que me he fijado para el uso de aplicaciones. Al finalizar estos cinco minutos, cerraré el dispositivo para retomar mi concentración sin excusas.",
            "La constancia en el trabajo diario construye mi futuro. Uso este breve intervalo para lo indispensable y regreso a mis tareas con renovada energía y enfoque.",
            "Cada elección responsable refuerza mi voluntad. Disfruto de este breve periodo de acceso y retomo mi actividad con determinación y claridad mental.",
            "La productividad requiere saber gestionar las pausas. Utilizo este tiempo de manera estratégica y vuelvo de inmediato a mis deberes principales.",
            "Acepto el desafío de mantener el control sobre mis hábitos. Estos cinco minutos sirven para lo necesario sin comprometer mi rendimiento.",
            "No me dejo llevar por la inercia del entretenimiento digital. Utilizo esta tregua con propósito firme y retomo mi trabajo con entusiasmo.",
            "El tiempo es mi recurso más valioso. Hago un uso responsable de este permiso temporal y regreso al enfoque con total serenidad.",
            "Valoro mi espacio de concentración y protejo mis metas de largo plazo. Esta breve pausa finalizará pronto y volveré a dar lo mejor de mí.",
            "La autodisciplina consiste en mantener mis compromisos personales incluso durante los descansos. Retomaré mi labor en cuanto venza el temporizador.",
            "Entiendo la importancia de la paciencia y el ritmo continuo. Aprovecho estos minutos con moderación y sigo adelante con mi plan de trabajo.",
            "Uso la tecnología con intención clara y sin perder el rumbo. Al terminar esta pausa, volveré a enfocarme en lo que realmente importa.",
            "La atención sostenida es el motor de mis logros. Utilizo este breve respiro de forma ordenada para volver con fuerza a mi tarea principal.",
            "Reconozco que la concentración profunda es un hábito que se cultiva día a día. Mantengo la disciplina durante esta tregua temporal.",
            "Cada pausa controlada me ayuda a mantener la claridad mental. Uso estos cinco minutos con moderación y retorno al trabajo productivo.",
            "El equilibrio entre el esfuerzo y el descanso requiere autocontrol. Aprovecho este tiempo breve para atender lo pendiente con responsabilidad.",
            "Mi voluntad es más fuerte que cualquier distracción digital. Finalizada esta tregua, continuaré mi camino con foco inquebrantable.",
            "Asumo el compromiso de cuidar mi atención. Utilizaré estos minutos con prudencia para regresar al trabajo con absoluta claridad de meta.",
            "Los grandes proyectos se logran con constancia y límites claros. Aprovecho esta pausa breve y regreso a mis responsabilidades habituales.",
            "La serenidad y la disciplina guían mis acciones. Uso esta tregua de cinco minutos y retomo mi tarea sin perder el impulso inicial.",
            "Cuidar mi tiempo me permite avanzar con confianza. Utilizo esta pausa con propósito y retorno de inmediato al esfuerzo focalizado.",
            "La fuerza de voluntad se ejercita en las decisiones cotidianas. Manejo esta tregua con prudencia para continuar con mi sesión de enfoque.",
            "La mente clara sabe cuándo pausar y cuándo retomar el esfuerzo. Concluiré esta tregua a tiempo para seguir construyendo mis metas.",
            "Elijo actuar con intención antes que ceder a la impulsividad. Utilizo este espacio corto y regreso a trabajar con entusiasmo.",
            "El trabajo bien hecho me brinda paz y satisfacción. Mantengo la moderación durante estos minutos y vuelvo a mi rutina de enfoque.",
            "Protejo mi mente de estímulos excesivos usando la tecnología con moderación. Al vencer los cinco minutos, cerraré el acceso.",
            "Cada minuto cuenta cuando persigo objetivos ambiciosos. Uso esta pausa de manera eficiente y retorno a mis labores habituales.",
            "La constancia genera resultados duraderos. Utilizo esta tregua con responsabilidad para continuar mi camino con firmeza.",
            "Acepto este intervalo breve como una pausa merecida pero estrictamente delimitada. Retomaré mi trabajo sin dilaciones innecesarias.",
            "La verdadera libertad surge del dominio propio. Manejo este tiempo de tregua con sensatez y retomo mi plan con total enfoque.",
            "Mantener la palabra dada a mí mismo fortalece mi carácter. Cumpliré el tiempo de esta pausa y regresaré a mis tareas principales.",
            "La concentración es un refugio de paz y claridad. Aprovecho este momento corto y me preparo para volver al trabajo profundo.",
            "Uso este tiempo para atender lo verdaderamente urgente y regreso de inmediato a mi actividad de enfoque con mente renovada.",
            "La autodisciplina transforma las intenciones en logros concretos. Manejo esta pausa con inteligencia para mantener mi ritmo diario.",
            "El hábito del trabajo fidedigno requiere cuidar cada detalle. Uso este descanso breve y continúo avanzando hacia mis propósitos.",
            "No permito que la impaciencia dirija mis decisiones. Utilizo esta tregua con orden y vuelvo a mi labor de forma dedicada.",
            "La claridad en mis prioridades me ayuda a gestionar los descansos. Aprovecho estos minutos y continúo con mi plan de acción.",
            "El respeto por mi tiempo es la base de mi crecimiento. Finalizaré esta tregua en el tiempo estipulado para volver al trabajo.",
            "La calma y la determinación son mis mejores aliadas. Utilizo esta pausa controlada y regreso con energía a mis metas de hoy.",
            "Manejo las distracciones con firmeza y serenidad. Esta tregua de cinco minutos es breve y me reincorporaré a mi tarea al instante.",
            "El éxito personal requiere constancia en las pequeñas acciones. Uso estos minutos con moderación y sigo adelante con mi jornada.",
            "Cultivo una relación saludable con el entorno digital. Aprovecho este respiro de forma consciente y retorno a mi trabajo focalizado.",
            "Mi compromiso con la excelencia se demuestra en cada momento. Utilizo esta tregua respetando los tiempos fijados inicialmente.",
            "La paz mental proviene de actuar en coherencia con mis valores. Uso este breve intervalo y vuelvo a enfocarme en mis objetivos.",
            "Afronto cada jornada con mentalidad positiva y disciplinada. Esta tregua corta sirve para lo justo antes de retomar el trabajo.",
            "El valor del trabajo profundo reside en la constancia sin interrupciones severas. Retomaré mi tarea tan pronto venza esta tregua.",
            "Mantengo el control de mis decisiones en todo momento. Aprovecho estos cinco minutos de tregua y continúo con mi progreso.",
            "La autodisciplina me brinda la libertad de elegir mi camino. Utilizo este respiro breve y vuelvo a mis labores con energía.",
            "La satisfacción del deber cumplido supera cualquier distracción efímera. Uso esta tregua con orden y retorno a mi actividad.",
            "Cuidar mi energía mental es clave para un alto rendimiento. Aprovecho este espacio corto para volver renovado a mis tareas.",
            "La firmeza en mis hábitos me asegura un futuro productivo. Manejo estos cinco minutos con sensatez y continuo con mi esfuerzo.",
            "Cada pausa debe sumar claridad, no confusión. Utilizo esta tregua con propósito claro y regreso de inmediato a mi tarea.",
            "El enfoque es el secreto de la eficiencia. Uso estos cinco minutos con moderación y retorno al trabajo con total entrega.",
            "La determinación me sostiene frente a las tentaciones digitales. Aprovecho esta breve tregua y retomo el camino de mis metas.",
            "Valoro la oportunidad de trabajar sin interrupciones. Esta pausa será breve y regresaré a mi tarea con renovado entusiasmo.",
            "El dominio de la atención es mi mayor fortaleza. Manejo este tiempo de tregua con prudencia para continuar con mi sesión.",
            "Cada acción alineada con mi propósito fortalece mi voluntad. Uso estos cinco minutos y regreso de inmediato a mi actividad.",
            "La serenidad en el esfuerzo me permite lograr grandes metas. Utilizo esta tregua con calma y retomo mi jornada con firmeza.",
            "La constancia supera cualquier obstáculo en el camino. Aprovecho esta pausa de cinco minutos y vuelvo a enfocarme con energía.",
            "La autodisciplina es el puente entre mis deseos y la realidad. Uso este tiempo con moderación y continúo con mi labor.",
            "Acepto el compromiso de finalizar lo que empiezo. Esta tregua de cinco minutos concluirá pronto y retornaré a mi trabajo.",
            "La mente enfocada encuentra soluciones en lugar de excusas. Manejo este espacio con sensatez y regreso a mi plan diario.",
            "El progreso continuo exige cuidar cada minuto del día. Utilizo esta tregua con orden y retomo mis actividades habituales.",
            "La fortaleza mental se construye con decisiones conscientes. Aprovecho esta pausa breve y continuo avanzando hacia mi objetivo.",
            "La serenidad y la acción coordinada son clave para el éxito. Uso estos minutos de tregua de forma inteligente y enfocado.",
            "No me desvío de las metas que me he propuesto alcanzar. Utilizo este tiempo temporal y regreso a mi labor con determinación.",
            "La disciplina en las pequeñas cosas abre puertas a grandes logros. Aprovecho esta pausa de cinco minutos y sigo trabajando.",
            "El tiempo bien gestionado trae tranquilidad y buenos frutos. Uso este respiro breve y vuelvo a mi rutina de concentración.",
            "La intención clara guía cada uno de mis pasos. Manejo esta tregua temporal con moderación y continuo mi camino de esfuerzo.",
            "La autodisciplina me permite disfrutar de descansos merecidos sin perder el rumbo. Concluida la tregua, volveré a enfocarme.",
            "Protejo mi atención de las interrupciones irrelevantes. Utilizo estos cinco minutos con propósito y regreso a mi trabajo.",
            "La constancia es la llave que abre todas las metas. Aprovecho esta pausa breve y retomo mi actividad con renovada energía.",
            "La paciencia y el trabajo duro rinden siempre buenos frutos. Uso esta tregua temporal con sensatez y continúo mi jornada.",
            "El equilibrio mental exige aprender a parar y continuar a tiempo. Manejo estos cinco minutos y regreso a mis responsabilidades.",
            "La mente enfocada no se distrae por estímulos pasajeros. Utilizo esta breve tregua con responsabilidad y vuelvo a trabajar.",
            "El respeto a mi plan de trabajo me asegura paz y satisfacción. Aprovecho este descanso corto y sigo enfocado en mi meta.",
            "Cada minuto de trabajo enfocado cuenta para mi crecimiento. Uso esta tregua temporal con orden y regreso a mi esfuerzo diario.",
            "La autodisciplina me permite ser el dueño de mi tiempo. Manejo estos cinco minutos con madurez y retorno a mis actividades.",
            "La claridad de objetivos me sostiene en todo momento. Utilizo este breve tiempo y vuelvo a enfocarme con absoluta serenidad.",
            "La fortaleza de voluntad se demuestra en el autocontrol diario. Aprovecho esta tregua y continúo avanzando hacia mis metas.",
            "La serenidad en el trabajo me brinda excelentes resultados. Uso estos minutos de tregua con equilibrio y retorno a mi labor.",
            "La constancia es mi mejor herramienta para triunfar. Manejo este intervalo corto con sensatez y regreso a mi actividad.",
            "Cuidar mi tiempo es cuidar mi propia vida. Utilizo esta tregua de cinco minutos con prudencia y continuo con mi esfuerzo.",
            "La autodisciplina me permite superar cualquier momento de fatiga. Aprovecho esta pausa breve y sigo firme en mis metas.",
            "La mente serena trabaja con mayor rapidez y precisión. Uso este descanso temporal de forma ordenada y regreso a mi tarea.",
            "El trabajo enfocado genera resultados que perduran. Manejo estos cinco minutos con madurez y continúo con mi plan diario.",
            "La determinación en mis hábitos construye mi éxito personal. Utilizo esta tregua con propósito y retorno de inmediato al foco.",
            "La paz interior es el fruto de actuar con disciplina. Aprovecho esta breve pausa y vuelvo a mis labores con entusiasmo.",
            "La constancia diaria es el camino seguro hacia la excelencia. Uso esta tregua temporal con equilibrio y continúo mi marcha.",
            "El control de mis impulsos me otorga verdadera libertad. Manejo estos cinco minutos con moderación y regreso a mi trabajo.",
            "La autodisciplina transforma los sueños en metas alcanzadas. Utilizo este descanso breve y continuo firme con mi enfoque.",
            "La serenidad y el trabajo constante vencen la procrastinación. Aprovecho este espacio corto y retorno a mis actividades diarias.",
            "Mi compromiso con el crecimiento personal permanece inquebrantable. Uso esta tregua de cinco minutos con total responsabilidad y vuelvo al trabajo."
        )

        // 3. Frases CORTAS (1 oración corta, 8 a 14 palabras) para cuando TERMINA el temporizador
        val SHORT_FINISHED_PHRASES = listOf(
            "He cumplido mi meta con éxito y ahora disfruto de mi tiempo con tranquilidad.",
            "Mi tiempo de enfoque ha terminado y he completado mi objetivo satisfactoriamente.",
            "He demostrado autodisciplina y concluyo mi sesión de trabajo con total serenidad.",
            "Misión cumplida: mi esfuerzo de hoy ha dado sus frutos con éxito.",
            "Felicidades a mí mismo por mantener la concentración y superar el desafío."
        )
    }

    /** Limpia el estado de bloqueo si el tiempo expiró. Llamar periódicamente o al acceder a isLocked. */
    fun clearExpiredLockIfAny() {
        if (!prefs.getBoolean(KEY_IS_LOCKED, false)) return
        val end = prefs.getLong(KEY_LOCK_END_TIME, 0L)
        if (end > 0 && System.currentTimeMillis() >= end) {
            prefs.edit().putBoolean(KEY_IS_LOCKED, false).apply()
        }
    }

    var isLocked: Boolean
        get() {
            val locked = prefs.getBoolean(KEY_IS_LOCKED, false)
            if (!locked) return false
            val end = prefs.getLong(KEY_LOCK_END_TIME, 0L)
            if (end > 0 && System.currentTimeMillis() >= end) return false
            return true
        }
        set(value) = prefs.edit().putBoolean(KEY_IS_LOCKED, value).apply()

    var lockEndTime: Long
        get() = prefs.getLong(KEY_LOCK_END_TIME, 0L)
        set(value) = prefs.edit().putLong(KEY_LOCK_END_TIME, value).apply()

    var longPhrase: String
        get() = prefs.getString(KEY_LONG_PHRASE, LONG_FINISH_EARLY_PHRASES[0]) ?: LONG_FINISH_EARLY_PHRASES[0]
        set(value) = prefs.edit().putString(KEY_LONG_PHRASE, value).apply()

    var mediumPhrase: String
        get() = prefs.getString(KEY_MEDIUM_PHRASE, MEDIUM_TEMP_UNLOCK_PHRASES[0]) ?: MEDIUM_TEMP_UNLOCK_PHRASES[0]
        set(value) = prefs.edit().putString(KEY_MEDIUM_PHRASE, value).apply()

    var shortPhrase: String
        get() = prefs.getString(KEY_SHORT_PHRASE, SHORT_FINISHED_PHRASES[0]) ?: SHORT_FINISHED_PHRASES[0]
        set(value) = prefs.edit().putString(KEY_SHORT_PHRASE, value).apply()

    var hasCompletedOnboarding: Boolean
        get() = prefs.getBoolean("has_completed_onboarding", false)
        set(value) = prefs.edit().putBoolean("has_completed_onboarding", value).apply()

    var hasCompletedTutorial: Boolean
        get() = prefs.getBoolean("has_completed_tutorial", false)
        set(value) = prefs.edit().putBoolean("has_completed_tutorial", value).apply()

    var themeSetByUser: Boolean
        get() = prefs.getBoolean("theme_set_by_user", false)
        set(value) = prefs.edit().putBoolean("theme_set_by_user", value).apply()

    var sleepAlarmSound: String
        get() = prefs.getString("sleep_alarm_sound", "sleep_waves") ?: "sleep_waves"
        set(value) = prefs.edit().putString("sleep_alarm_sound", value).apply()

    var sleepAlarmMaxVolumePercent: Int
        get() = prefs.getInt("sleep_alarm_max_volume_pct", 90)
        set(value) = prefs.edit().putInt("sleep_alarm_max_volume_pct", value.coerceIn(10, 100)).apply()

    var sleepAlarmBoostPercent: Int
        get() = prefs.getInt("sleep_alarm_boost_pct", 0)
        set(value) = prefs.edit().putInt("sleep_alarm_boost_pct", value.coerceIn(0, 100)).apply()

    val timeRemaining: Long
        get() {
            val remaining = lockEndTime - System.currentTimeMillis()
            return if (remaining < 0) 0 else remaining
        }

    var tempUnlockEndTime: Long
        get() = prefs.getLong(KEY_TEMP_UNLOCK_END_TIME, 0L)
        set(value) = prefs.edit().putLong(KEY_TEMP_UNLOCK_END_TIME, value).apply()

    var cooldownEndTime: Long
        get() = prefs.getLong(KEY_COOLDOWN_END_TIME, 0L)
        set(value) = prefs.edit().putLong(KEY_COOLDOWN_END_TIME, value).apply()

    // V24 (Propuesta 5): tiempo de fin de sesión remota detectada (PC -> teléfono)
    private var remoteSessionEndTime: Long = 0L

    /** V24 (Propuesta 5): true si hay una sesión de enfoque activa en CUALQUIER dispositivo.
     * Protege ajustes: mientras haya sesión activa (local o remota), cambiar ajustes exige biometría/PIN. */
    val isFocusSessionActive: Boolean
        get() = isLocked || isTempUnlocked || System.currentTimeMillis() < remoteSessionEndTime

    fun updateRemoteSessionEndTime(expiresAt: Long) {
        if (expiresAt > 0) {
            remoteSessionEndTime = maxOf(remoteSessionEndTime, expiresAt)
        }
    }

    var allowedPackages: Set<String>
        get() = prefs.getStringSet(KEY_ALLOWED_PACKAGES, emptySet()) ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_ALLOWED_PACKAGES, value).apply()

    // V20: Modo oscuro (claro por defecto)
    // V24: el modo oscuro es INDEPENDIENTE por dispositivo (Bug 2 de la auditoría).
    // Ya NO se publica en /config para no forzar el tema de la extensión de Chrome.
    var darkModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_DARK_MODE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DARK_MODE, value).apply()
        }

    // V26: clave del preset de acento elegido en Ajustes -> Colores.
    // Se aplica a TODO el sistema (launcher, notas, organizador, modo enfoque).
    var accentPresetKey: String
        get() = prefs.getString(KEY_ACCENT_PRESET, "oliva") ?: "oliva"
        set(value) {
            prefs.edit().putString(KEY_ACCENT_PRESET, value).apply()
        }

    // V20: Bloqueo cruzado entre dispositivos (activo por defecto)
    var crossDeviceLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_CROSS_DEVICE_LOCK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CROSS_DEVICE_LOCK, value).apply()
            // Publicar la preferencia en la nube (Neon) para que la extensión la respete
            neonLaunch {
                NeonApi.put(
                    "${NeonApi.userBase(targetKey)}/config/cross_device_lock_enabled",
                    mapOf("value" to value),
                )
            }
            // V24 (Bug 1 de la auditoría): si se activa el bloqueo cruzado con una
            // sesión de enfoque ya en curso, publicar el estado actual para que la
            // extensión de Chrome lo aplique de inmediato (source_device: android).
            if (value && isLocked) {
                pushLockStateToFirebase(true, lockEndTime)
            }
        }

    // V32: el pomodoro automático se eliminó — los descansos se configuran en el
    // plan de actividades del Modo Enfoque (FocusSegment).

    // ================================================================================
    // V28: MODO ESCUELA / TRABAJO (activación + horario de Lunes a Viernes)
    // El bloqueo de apps distractoras se activa automáticamente dentro del horario.
    // ================================================================================

    /** Horario de un día (day: 1=Lunes ... 5=Viernes). Tiempos en minutos del día (0-1439). */
    data class DaySchedule(val day: Int, val startMinute: Int, val endMinute: Int)

    var workModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_WORK_MODE_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_WORK_MODE_ENABLED, value).apply()
        }

    var workSchedule: List<DaySchedule>
        get() {
            val json = prefs.getString(KEY_WORK_SCHEDULE, null) ?: return emptyList()
            return try {
                val type = object : TypeToken<List<DaySchedule>>() {}.type
                gson.fromJson<List<DaySchedule>>(json, type) ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
        }
        set(value) {
            prefs.edit().putString(KEY_WORK_SCHEDULE, gson.toJson(value)).apply()
        }

    /** Establece (o elimina) el horario de un día. Si start/end no son válidos, lo borra. */
    fun setWorkSchedule(day: Int, startMinute: Int, endMinute: Int) {
        val updated = workSchedule.filterNot { it.day == day }.toMutableList()
        if (day in 1..5 && startMinute in 0..1439 && endMinute in 0..1439 && endMinute > startMinute) {
            updated.add(DaySchedule(day, startMinute, endMinute))
        }
        workSchedule = updated.sortedBy { it.day }
    }

    /** True si el Modo Escuela/Trabajo está activado Y estamos dentro de un horario (con colchón de salida). */
    fun isWorkModeActive(now: Long = System.currentTimeMillis()): Boolean {
        if (!workModeEnabled) return false
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = now
        val isoDay = when (cal.get(java.util.Calendar.DAY_OF_WEEK)) {
            java.util.Calendar.MONDAY -> 1
            java.util.Calendar.TUESDAY -> 2
            java.util.Calendar.WEDNESDAY -> 3
            java.util.Calendar.THURSDAY -> 4
            java.util.Calendar.FRIDAY -> 5
            java.util.Calendar.SATURDAY -> 6
            else -> 7
        }
        val sched = workSchedule.firstOrNull { it.day == isoDay } ?: return false
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        return nowMin >= sched.startMinute && nowMin < sched.endMinute + WORK_MODE_GRACE_MINUTES
    }

    /** Milisegundo absoluto en que termina el bloque de Escuela/Trabajo activo
     * (hora de salida + colchón de 5 min). 0 si no hay bloque activo ahora. */
    fun workModeEndMillis(now: Long = System.currentTimeMillis()): Long {
        if (!workModeEnabled) return 0L
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = now
        val isoDay = when (cal.get(java.util.Calendar.DAY_OF_WEEK)) {
            java.util.Calendar.MONDAY -> 1
            java.util.Calendar.TUESDAY -> 2
            java.util.Calendar.WEDNESDAY -> 3
            java.util.Calendar.THURSDAY -> 4
            java.util.Calendar.FRIDAY -> 5
            java.util.Calendar.SATURDAY -> 6
            else -> 7
        }
        val sched = workSchedule.firstOrNull { it.day == isoDay } ?: return 0L
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val effectiveEnd = sched.endMinute + WORK_MODE_GRACE_MINUTES
        if (nowMin < sched.startMinute || nowMin >= effectiveEnd) return 0L
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis + effectiveEnd * 60_000L
    }

    // V28: en Modo Escuela/Trabajo, WhatsApp queda exento pero con límite de
    // minutos seguidos (por defecto 15). Se reinicia al salir del modo.
    var workWhatsAppMinutes: Int
        get() = prefs.getInt(KEY_WORK_WHATSAPP_MINUTES, 15).coerceIn(1, 60)
        set(value) = prefs.edit().putInt(KEY_WORK_WHATSAPP_MINUTES, value.coerceIn(1, 60)).apply()

    /** Milisegundos restantes de WhatsApp dentro del Modo Escuela activo. */
    fun workWhatsAppRemainingMs(): Long {
        if (!isWorkModeActive()) return 0L
        val start = prefs.getLong(KEY_WORK_WHATSAPP_SESSION_START, 0L)
        if (start == 0L) return workWhatsAppMinutes * 60_000L
        return (workWhatsAppMinutes * 60_000L - (System.currentTimeMillis() - start)).coerceAtLeast(0L)
    }

    /** True si en Modo Escuela el usuario aún puede usar WhatsApp (no agotó su límite). */
    fun isWorkWhatsAppAvailable(): Boolean = workWhatsAppRemainingMs() > 0

    /** Inicia (o conserva) la sesión de WhatsApp cuando se abre durante el modo Escuela. */
    fun startWorkWhatsAppSessionIfNeeded() {
        if (!isWorkModeActive()) return
        val start = prefs.getLong(KEY_WORK_WHATSAPP_SESSION_START, 0L)
        val now = System.currentTimeMillis()
        if (start == 0L || now - start > workWhatsAppMinutes * 60_000L) {
            prefs.edit().putLong(KEY_WORK_WHATSAPP_SESSION_START, now).apply()
        }
    }

    /** Borra la sesión de WhatsApp (se llama al salir del modo Escuela o al cerrar la app). */
    fun clearWorkWhatsAppSession() {
        prefs.edit().remove(KEY_WORK_WHATSAPP_SESSION_START).apply()
    }

    fun isWorkWhatsAppCooldown(): Boolean {
        val until = prefs.getLong(KEY_WORK_WHATSAPP_COOLDOWN_UNTIL, 0L)
        return until > System.currentTimeMillis()
    }

    fun workWhatsAppCooldownRemainingMs(): Long {
        val until = prefs.getLong(KEY_WORK_WHATSAPP_COOLDOWN_UNTIL, 0L)
        return (until - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    fun startWorkWhatsAppCooldown() {
        prefs.edit()
            .putLong(KEY_WORK_WHATSAPP_COOLDOWN_UNTIL, System.currentTimeMillis() + WORK_WHATSAPP_COOLDOWN_MINUTES * 60_000L)
            .putLong(KEY_WORK_WHATSAPP_SESSION_START, 0L)
            .apply()
    }

    fun isWorkTreguaActive(): Boolean {
        val until = prefs.getLong(KEY_WORK_TREGUA_UNTIL, 0L)
        return until > System.currentTimeMillis()
    }

    fun isWorkTreguaCooldown(): Boolean {
        val until = prefs.getLong(KEY_WORK_TREGUA_COOLDOWN_UNTIL, 0L)
        return until > System.currentTimeMillis()
    }

    fun workTreguaRemainingMs(): Long {
        val until = prefs.getLong(KEY_WORK_TREGUA_UNTIL, 0L)
        return (until - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    fun startWorkTregua() {
        prefs.edit()
            .putLong(KEY_WORK_TREGUA_UNTIL, System.currentTimeMillis() + WORK_TREGUA_MINUTES * 60_000L)
            .apply()
    }

    // ================================================================================
    // V28: CONFIGURACIÓN DE LOS MODOS (Paseo / Sin Redes / Enfoque)
    // ================================================================================

    // Modo Paseo: límites configurables (apps dopamina, WhatsApp, música)
    // V29: por defecto 15 min RRSS/juegos y 20 min WhatsApp según la visión del usuario.
    var paseoDopamineMinutes: Int
        get() = prefs.getInt(KEY_PASEO_DOPAMINE_MINUTES, 15).coerceIn(1, 120)
        set(value) = prefs.edit().putInt(KEY_PASEO_DOPAMINE_MINUTES, value.coerceIn(1, 120)).apply()

    var paseoWhatsAppMinutes: Int
        get() = prefs.getInt(KEY_PASEO_WHATSAPP_MINUTES, 20).coerceIn(1, 120)
        set(value) = prefs.edit().putInt(KEY_PASEO_WHATSAPP_MINUTES, value.coerceIn(1, 120)).apply()

    var paseoMusicBlocked: Boolean
        get() = prefs.getBoolean(KEY_PASEO_MUSIC_BLOCKED, true)
        set(value) = prefs.edit().putBoolean(KEY_PASEO_MUSIC_BLOCKED, value).apply()

    // ================================================================================
    // V29: MODO PASEO — ACTIVACIÓN VOLUNTARIA SIN TEMPORIZADOR
    // ================================================================================

    /** True si el Modo Paseo está activo (se activa/desactiva a voluntad, sin temporizador). */
    var paseoModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_PASEO_MODE_ENABLED, false)
        set(value) {
            android.util.Log.d(
                "ZEN_PASEO",
                "paseoModeEnabled -> $value (prev=${prefs.getBoolean(KEY_PASEO_MODE_ENABLED, false)})",
                Throwable("ZEN_PASEO trace")
            )
            prefs.edit().putBoolean(KEY_PASEO_MODE_ENABLED, value).apply()
            if (value) {
                prefs.edit().putLong(KEY_PASEO_START_TIME, System.currentTimeMillis()).apply()
            }
            resetPaseoState()
        }

    val paseoStartTime: Long
        get() = prefs.getLong(KEY_PASEO_START_TIME, 0L)

    /** Minutos transcurridos desde que se activó el Modo Paseo (0 si inactivo). */
    val paseoElapsedMinutes: Long
        get() = if (!paseoModeEnabled || paseoStartTime <= 0L) 0L
                else (System.currentTimeMillis() - paseoStartTime) / 60_000L

    /** Tiempo acumulado de uso de una app durante el Modo Paseo (solo mientras está en primer plano). */
    fun paseoUsageMs(pkg: String): Long {
        val json = prefs.getString(KEY_PASEO_USAGE_JSON, null) ?: return 0L
        return try {
            val type = object : TypeToken<Map<String, Long>>() {}.type
            val map = gson.fromJson<Map<String, Long>>(json, type) ?: emptyMap()
            map[pkg] ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    /** Límite de uso seguido para una app dentro del Modo Paseo. */
    fun paseoLimitMs(pkg: String): Long =
        if (LauncherUtils.isWhatsApp(pkg)) paseoWhatsAppMinutes * 60_000L
        else paseoDopamineMinutes * 60_000L

    /** Tiempo restante permitido de una app dentro del Modo Paseo. */
    fun paseoRemainingMs(pkg: String): Long =
        (paseoLimitMs(pkg) - paseoUsageMs(pkg)).coerceAtLeast(0L)

    /** Acumula tiempo de uso de una app del Modo Paseo y persiste el total. */
    fun addPaseoUsage(pkg: String, deltaMs: Long) {
        if (deltaMs <= 0L) return
        modifyPrefsMap(KEY_PASEO_USAGE_JSON) { map ->
            map[pkg] = (map[pkg] ?: 0L) + deltaMs
        }
    }

    /** True si una app ya alcanzó su límite y quedó bloqueada durante el Modo Paseo. */
    fun isPaseoBlocked(pkg: String): Boolean {
        val json = prefs.getString(KEY_PASEO_BLOCKED_JSON, null) ?: return false
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            val list = gson.fromJson<List<String>>(json, type) ?: emptyList()
            pkg in list
        } catch (e: Exception) {
            false
        }
    }

    /** Bloquea una app durante el Modo Paseo (solo esa app; el resto sigue disponible). */
    fun blockPaseoApp(pkg: String) {
        try {
            val type = object : TypeToken<List<String>>() {}.type
            val list = (prefs.getString(KEY_PASEO_BLOCKED_JSON, null)?.let {
                gson.fromJson<List<String>>(it, type) ?: emptyList()
            } ?: emptyList()).toMutableList()
            if (pkg !in list) list.add(pkg)
            prefs.edit().putString(KEY_PASEO_BLOCKED_JSON, gson.toJson(list)).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /** Apps bloqueadas durante el Modo Paseo. */
    fun paseoBlockedPackages(): List<String> {
        val json = prefs.getString(KEY_PASEO_BLOCKED_JSON, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            gson.fromJson<List<String>>(json, type) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun paseoBlockedRemainingMs(pkg: String): Long {
        val json = prefs.getString(KEY_PASEO_BLOCKED_JSON, null) ?: return 0L
        return try {
            val type = object : TypeToken<Map<String, Long>>() {}.type
            val map = gson.fromJson<Map<String, Long>>(json, type) ?: emptyMap()
            val until = map[pkg] ?: return 0L
            (until - System.currentTimeMillis()).coerceAtLeast(0L)
        } catch (e: Exception) { 0L }
    }

    private fun resetPaseoState() {
        prefs.edit()
            .remove(KEY_PASEO_USAGE_JSON)
            .remove(KEY_PASEO_BLOCKED_JSON)
            .apply()
    }

    private fun homeFavoritesRaw(): List<String> {
        val json = prefs.getString(KEY_HOME_FAVORITES, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            gson.fromJson<List<String>>(json, type) ?: emptyList()
        } catch (e: Exception) { emptyList() }
    }

    fun homeFavorites(): List<String> = homeFavoritesRaw()

    fun toggleHomeFavorite(pkg: String): Boolean {
        val list = homeFavoritesRaw().toMutableList()
        val added = if (pkg in list) { list.remove(pkg); false } else { list.add(pkg); true }
        prefs.edit().putString(KEY_HOME_FAVORITES, gson.toJson(list)).apply()
        return added
    }

    fun isHomeFavorite(pkg: String): Boolean = pkg in homeFavoritesRaw()

    // ------------------------------------------------------------------
    // V49: layout personalizable del inicio (orden, tamaño y visibilidad
    // de cada widget). JSON simple; si falta o está corrupto -> defaults.
    // ------------------------------------------------------------------
    fun homeLayout(): List<HomeWidgetItem> {
        val json = prefs.getString(KEY_HOME_LAYOUT, null) ?: return HomeLayoutDefaults.list()
        return try {
            val type = object : TypeToken<List<HomeWidgetItem>>() {}.type
            gson.fromJson<List<HomeWidgetItem>>(json, type)?.takeIf { it.isNotEmpty() }
                ?: HomeLayoutDefaults.list()
        } catch (e: Exception) {
            HomeLayoutDefaults.list()
        }
    }

    fun saveHomeLayout(layout: List<HomeWidgetItem>) {
        prefs.edit().putString(KEY_HOME_LAYOUT, gson.toJson(layout)).apply()
    }

    fun resetHomeLayout() {
        prefs.edit().remove(KEY_HOME_LAYOUT).apply()
    }

    /** V50-F1b: alineación global del lienzo (izquierda/centro/derecha). */
    fun homeAlign(): HomeAlign = try {
        HomeAlign.valueOf(prefs.getString(KEY_HOME_ALIGN, null) ?: HomeAlign.CENTER.name)
    } catch (e: Exception) {
        HomeAlign.CENTER
    }

    fun saveHomeAlign(value: HomeAlign) {
        prefs.edit().putString(KEY_HOME_ALIGN, value.name).apply()
    }


    // Modo Sin Redes: duración por defecto (15-240 min) + escala de grises
    var noSocialDefaultMinutes: Int
        get() = prefs.getInt(KEY_NOSOCIAL_DEFAULT_MINUTES, 60).coerceIn(15, 240)
        set(value) = prefs.edit().putInt(KEY_NOSOCIAL_DEFAULT_MINUTES, value.coerceIn(15, 240)).apply()

    var noSocialGrayScale: Boolean
        get() = prefs.getBoolean(KEY_NOSOCIAL_GRAYSCALE, true)
        set(value) = prefs.edit().putBoolean(KEY_NOSOCIAL_GRAYSCALE, value).apply()

    // ================================================================================
    // V30: MODO SIN REDES — ESTADO ACTIVO Y LÍMITES
    // Bloquea RRSS/juegos/navegadores/dopamina (excepto WhatsApp). Las apps permitidas
    // tienen un límite de 30 min seguidos; al superarlo TODAS se bloquean durante un
    // cooldown de 5 min (sin tregua). Tiene tregua propia de 5 min (cooldown 10 min).
    // No se puede desactivar hasta que acabe el tiempo programado.
    // ================================================================================

    var noSocialModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOSOCIAL_MODE_ENABLED, false)
        private set(value) = prefs.edit().putBoolean(KEY_NOSOCIAL_MODE_ENABLED, value).apply()

    val noSocialStartTime: Long
        get() = prefs.getLong(KEY_NOSOCIAL_START_TIME, 0L)

    val noSocialEndTime: Long
        get() = prefs.getLong(KEY_NOSOCIAL_END_TIME, 0L)

    /** True si el Modo Sin Redes está activo (enabled + dentro del tiempo programado). */
    fun isNoSocialModeActive(now: Long = System.currentTimeMillis()): Boolean =
        noSocialModeEnabled && now < noSocialEndTime

    /** Milisegundos restantes del Modo Sin Redes (0 si no está activo). */
    fun noSocialRemainingMs(): Long {
        if (!isNoSocialModeActive()) return 0L
        return (noSocialEndTime - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    /** Inicia el Modo Sin Redes por `minutes`. No se puede desactivar hasta que termine. */
    fun startNoSocialMode(minutes: Int) {
        val now = System.currentTimeMillis()
        prefs.edit()
            .putBoolean(KEY_NOSOCIAL_MODE_ENABLED, true)
            .putLong(KEY_NOSOCIAL_START_TIME, now)
            .putLong(KEY_NOSOCIAL_END_TIME, now + minutes.coerceAtLeast(1) * 60_000L)
            .remove(KEY_NOSOCIAL_USAGE_JSON)
            .remove(KEY_NOSOCIAL_ALL_BLOCKED_UNTIL)
            .remove(KEY_NOSOCIAL_TEMP_UNLOCK_UNTIL)
            .remove(KEY_NOSOCIAL_TREGUA_COOLDOWN_UNTIL)
            .apply()
        android.util.Log.d("ZEN_NOSOCIAL", "Modo Sin Redes iniciado por $minutes min")
    }

    /** Detiene el Modo Sin Redes (se llama automáticamente al expirar el tiempo). */
    fun stopNoSocialMode() {
        prefs.edit()
            .putBoolean(KEY_NOSOCIAL_MODE_ENABLED, false)
            .remove(KEY_NOSOCIAL_START_TIME)
            .remove(KEY_NOSOCIAL_END_TIME)
            .remove(KEY_NOSOCIAL_USAGE_JSON)
            .remove(KEY_NOSOCIAL_ALL_BLOCKED_UNTIL)
            .remove(KEY_NOSOCIAL_TEMP_UNLOCK_UNTIL)
            .remove(KEY_NOSOCIAL_TREGUA_COOLDOWN_UNTIL)
            .apply()
        android.util.Log.d("ZEN_NOSOCIAL", "Modo Sin Redes detenido (tiempo agotado)")
    }

    /** True si estamos en el cooldown de bloqueo total (TODAS las apps bloqueadas, sin tregua). */
    fun isNoSocialAllBlocked(): Boolean =
        System.currentTimeMillis() < prefs.getLong(KEY_NOSOCIAL_ALL_BLOCKED_UNTIL, 0L)

    /** Tiempo restante del cooldown de bloqueo total (0 si no está activo). */
    fun noSocialAllBlockedRemainingMs(): Long {
        if (!isNoSocialAllBlocked()) return 0L
        return (prefs.getLong(KEY_NOSOCIAL_ALL_BLOCKED_UNTIL, 0L) - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    /** Activa el cooldown de 5 min con TODAS las apps bloqueadas (sin tregua disponible). */
    fun activateNoSocialAllBlocked() {
        prefs.edit()
            .putLong(KEY_NOSOCIAL_ALL_BLOCKED_UNTIL, System.currentTimeMillis() + NOSOCIAL_ALL_BLOCKED_MINUTES * 60_000L)
            .remove(KEY_NOSOCIAL_TEMP_UNLOCK_UNTIL)
            .remove(KEY_NOSOCIAL_TREGUA_COOLDOWN_UNTIL)
            .apply()
        // Tras el cooldown, WhatsApp vuelve a tener 30 min completos de uso seguido.
        resetNoSocialUsage()
        android.util.Log.d("ZEN_NOSOCIAL", "Cooldown de bloqueo total activado (${NOSOCIAL_ALL_BLOCKED_MINUTES} min)")
    }

    // --- Tregua del Modo Sin Redes (independiente de la del Modo Enfoque) ---

    /** True si la tregua del Modo Sin Redes está activa (permite abrir lo bloqueado). */
    fun isNoSocialTempUnlocked(): Boolean =
        System.currentTimeMillis() < prefs.getLong(KEY_NOSOCIAL_TEMP_UNLOCK_UNTIL, 0L)

    /** True si la tregua del Modo Sin Redes está en cooldown (no disponible aún). */
    fun isNoSocialTreguaCooldown(): Boolean =
        System.currentTimeMillis() < prefs.getLong(KEY_NOSOCIAL_TREGUA_COOLDOWN_UNTIL, 0L)

    /** Tiempo restante de la tregua del Modo Sin Redes. */
    fun noSocialTreguaRemainingMs(): Long {
        val end = prefs.getLong(KEY_NOSOCIAL_TEMP_UNLOCK_UNTIL, 0L)
        if (end <= 0L) return 0L
        return (end - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    /** Concede 5 min de tregua (solo si el modo está activo, no en bloqueo total y sin cooldown de tregua). */
    fun startNoSocialTregua() {
        if (!isNoSocialModeActive()) return
        if (isNoSocialAllBlocked()) return
        if (isNoSocialTreguaCooldown()) return
        val now = System.currentTimeMillis()
        prefs.edit()
            .putLong(KEY_NOSOCIAL_TEMP_UNLOCK_UNTIL, now + NOSOCIAL_TREGUA_MINUTES * 60_000L)
            .putLong(KEY_NOSOCIAL_TREGUA_COOLDOWN_UNTIL, now + NOSOCIAL_TREGUA_COOLDOWN_MINUTES * 60_000L)
            .apply()
        // La tregua reinicia el límite seguido de WhatsApp.
        resetNoSocialUsage()
        android.util.Log.d("ZEN_NOSOCIAL", "Tregua de ${NOSOCIAL_TREGUA_MINUTES} min concedida")
    }

    // --- Uso continuo de las apps permitidas (límite de 30 min seguidos) ---

    /** Tiempo acumulado de uso seguido de una app permitida durante el Modo Sin Redes. */
    fun noSocialUsageMs(pkg: String): Long {
        val json = prefs.getString(KEY_NOSOCIAL_USAGE_JSON, null) ?: return 0L
        return try {
            val type = object : TypeToken<Map<String, Long>>() {}.type
            val map = gson.fromJson<Map<String, Long>>(json, type) ?: emptyMap()
            map[pkg] ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    /** Acumula uso seguido de una app permitida durante el Modo Sin Redes. */
    fun addNoSocialUsage(pkg: String, deltaMs: Long) {
        if (deltaMs <= 0L) return
        modifyPrefsMap(KEY_NOSOCIAL_USAGE_JSON) { map ->
            map[pkg] = (map[pkg] ?: 0L) + deltaMs
        }
    }

    /** Reinicia el contador de uso seguido (al cambiar de app, en tregua o tras el cooldown). */
    fun resetNoSocialUsage() {
        prefs.edit().remove(KEY_NOSOCIAL_USAGE_JSON).apply()
    }

    /** Apps bloqueadas en el Modo Sin Redes: RRSS/juegos/navegadores/dopamina, EXCEPTO WhatsApp. */
    fun isNoSocialAppBlocked(pkg: String): Boolean =
        LauncherUtils.isDopamineWalkPackage(pkg) && !LauncherUtils.isWhatsApp(pkg)

    /** Estado de bloqueo ACTUAL de un paquete en el Modo Sin Redes (para la UI del cajón). */
    fun isNoSocialPackageBlockedNow(pkg: String): Boolean {
        if (!isNoSocialModeActive()) return false
        if (isNoSocialAllBlocked()) return true
        if (isNoSocialTempUnlocked()) return false
        return isNoSocialAppBlocked(pkg)
    }

    // ================================================================================
    // V30: ESCALA DE GRISES DE APP (launcher) — Sin Redes / Paseo / Escuela-Trabajo
    // Solo afecta al menú principal y al cajón de aplicaciones de AntiProcrastinación.
    // ================================================================================

    /** True si debe activarse la escala de grises PROPIA de la app (dentro del launcher
     *  y la pantalla de bloqueo del Modo Enfoque). No afecta a otras apps. */
    fun isAppGrayscaleActive(): Boolean {
        if (isLocked) return true                 // Modo Enfoque (pantalla de bloqueo)
        if (isWorkModeActive()) return true       // horario Escuela/Trabajo
        if (paseoModeEnabled) return true         // Modo Paseo
        if (appGrayscaleManualEnabled) return true // toggle manual del home
        return noSocialGrayScale && isNoSocialModeActive()
    }

    // V30: toggle MANUAL de la escala de grises PROPIA de la app (botón del home).
    // Desatura solo la interfaz de AntiProcrastinación; nunca afecta a otras apps.
    var appGrayscaleManualEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_GRAYSCALE_MANUAL, false)
        set(value) = prefs.edit().putBoolean(KEY_APP_GRAYSCALE_MANUAL, value).apply()

    // ================================================================================
    // V31: AHORRO DE BATERÍA AUTOMÁTICO + BLOQUEO DE NOTIFICACIONES
    // Visión: al activarse CUALQUIER modo -> ahorro de batería + silencio de
    // notificaciones de apps que distraen (solo llamadas y mensajes de texto).
    // ================================================================================

    /** True si hay algún modo activo ahora (Enfoque, Sin Redes, Escuela/Trabajo o Paseo). */
    fun isAnyModeActive(): Boolean =
        isLocked || isNoSocialModeActive() || isWorkModeActive() || paseoModeEnabled

    /** ¿Tiene la app permiso "Modificar ajustes del sistema" (WRITE_SETTINGS)? */
    fun canWriteSystemSettings(): Boolean =
        Settings.System.canWrite(appContext)

    /** Intent para abrir la pantalla que concede WRITE_SETTINGS a la app. */
    fun openWriteSettingsIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:${appContext.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    // V31: control del reintento (evita spam de logs si el dispositivo no permite
    // escribir "low_power" sin WRITE_SECURE_SETTINGS, como HiOS/TECNO).
    private var lastBatteryShouldBeOn: Boolean? = null
    private var lastBatteryAttemptMs = 0L

    /**
     * Sincroniza el modo ahorro de batería del sistema con el estado de los modos.
     * Se activa cuando entra cualquier modo; se apaga solo cuando NO hay ningún modo
     * y el usuario no lo había activado manualmente antes.
     *
     * En dispositivos que exigen WRITE_SECURE_SETTINGS (signature) el cambio silencioso
     * es imposible; entonces se muestra UN aviso que abre el ajuste de ahorro de batería
     * (una vez por sesión de modo) y se reintenta como mucho cada 10 minutos.
     */
    fun syncBatterySaver() {
        try {
            val shouldBeOn = isAnyModeActive()
            val enabledByApp = prefs.getBoolean(KEY_BATTERY_SAVER_BY_APP, false)
            val stateChanged = lastBatteryShouldBeOn != shouldBeOn
            lastBatteryShouldBeOn = shouldBeOn

            if (!shouldBeOn) {
                // Sin modos: permitir que el próximo modo vuelva a avisar de la batería.
                prefs.edit().remove(KEY_BATTERY_SAVER_NUDGE_SHOWN).apply()
            }
            if (shouldBeOn == enabledByApp) return       // estado ya sincronizado

            val now = System.currentTimeMillis()
            if (!stateChanged && now - lastBatteryAttemptMs < 10 * 60_000L) return
            lastBatteryAttemptMs = now

            if (!canWriteSystemSettings()) {
                // Sin WRITE_SETTINGS: no-op silencioso (se reintenta al concederlo).
                return
            }

            val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (shouldBeOn) {
                // Recordar el estado previo para restaurarlo al salir del modo.
                prefs.edit().putBoolean(KEY_BATTERY_SAVER_PREV_STATE, powerManager.isPowerSaveMode).apply()
                Settings.Secure.putInt(appContext.contentResolver, "low_power", 1)
                Settings.Secure.putInt(appContext.contentResolver, "low_power_sticky", 1)
                prefs.edit().putBoolean(KEY_BATTERY_SAVER_BY_APP, true).apply()
                android.util.Log.d("ZEN_BATTERY", "Ahorro de batería ACTIVADO por un modo activo")
            } else {
                // Solo apagar si nosotros lo encendimos y antes estaba apagado
                // (no pisar la decisión manual del usuario).
                if (!prefs.getBoolean(KEY_BATTERY_SAVER_PREV_STATE, false)) {
                    Settings.Secure.putInt(appContext.contentResolver, "low_power", 0)
                    Settings.Secure.putInt(appContext.contentResolver, "low_power_sticky", 0)
                }
                prefs.edit().putBoolean(KEY_BATTERY_SAVER_BY_APP, false).apply()
                android.util.Log.d("ZEN_BATTERY", "Ahorro de batería DESACTIVADO: sin modos activos")
            }
        } catch (e: Exception) {
            // El dispositivo exige WRITE_SECURE_SETTINGS (p.ej. TECNO/HiOS): avisamos
            // una vez para que el usuario lo active manualmente y no repetimos hasta
            // que cambie el estado o pasen 10 minutos.
            android.util.Log.w("ZEN_BATTERY", "No se puede activar el ahorro automático (se reintentará): ${e.message}")
            if (isAnyModeActive()) showBatterySaverNudge()
        }
    }

    /**
     * V31: notificación única (una vez por sesión de modo) que abre el ajuste de
     * ahorro de batería del sistema, cuando el cambio automático no es posible.
     */
    private fun showBatterySaverNudge() {
        if (prefs.getBoolean(KEY_BATTERY_SAVER_NUDGE_SHOWN, false)) return
        prefs.edit().putBoolean(KEY_BATTERY_SAVER_NUDGE_SHOWN, true).apply()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channel = NotificationChannel(
                    "zen_battery_nudge",
                    "Ahorro de batería",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Aviso para activar el ahorro de batería al iniciar un modo" }
                manager.createNotificationChannel(channel)
            }
            val intent = Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = PendingIntent.getActivity(
                appContext,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(appContext, "zen_battery_nudge")
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Activa el ahorro de batería")
                .setContentText("Tienes un modo activo. Activa el ahorro de batería para gastar menos energía (toca para abrir).")
                .setStyle(NotificationCompat.BigTextStyle().bigText("Tienes un modo activo. Este dispositivo no permite activar el ahorro de batería automáticamente; tócalo para abrirlo y actívalo tú."))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(1002, notification)
        } catch (e: Exception) {
            // Aviso no crítico
        }
    }

    /** V31: toggle global del bloqueo de notificaciones (por defecto ACTIVADO). */
    var notifBlockingEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOTIF_BLOCKING_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_NOTIF_BLOCKING_ENABLED, value).apply()

    /**
     * V31: alcance del bloqueo de notificaciones.
     * - false (por defecto) = "Solo con modos": bloquea únicamente cuando hay un modo activo.
     * - true = "Siempre": bloquea también sin ningún modo activo.
     */
    var notifBlockingAlways: Boolean
        get() = prefs.getBoolean(KEY_NOTIF_BLOCKING_ALWAYS, false)
        set(value) = prefs.edit().putBoolean(KEY_NOTIF_BLOCKING_ALWAYS, value).apply()

    /**
     * V31: el modo caminata/salida/cita bloquea notificaciones por defecto; si el usuario
     * activa este ajuste, la caminata deja pasar notificaciones.
     */
    var paseoNotificationsAllowed: Boolean
        get() = prefs.getBoolean(KEY_PASEO_NOTIF_ALLOWED, false)
        set(value) = prefs.edit().putBoolean(KEY_PASEO_NOTIF_ALLOWED, value).apply()

    /**
     * V31: decide si la notificación de un paquete debe ocultarse.
     * Llamadas y mensajes de texto SIEMPRE se dejan visibles, igual que las
     * notificaciones propias de AntiProcrastinación (temporizador y 2FA).
     *
     * - Enfoque, Sin Redes y Escuela/Trabajo: todo se bloquea apenas se activan.
     * - Caminata/salida/cita: bloquea por defecto; se permite si el ajuste
     *   "notificaciones en caminata" está activo.
     * - Sin ningún modo: solo se bloquea con la opción "Siempre".
     */
    fun shouldBlockNotification(pkg: String): Boolean {
        if (!notifBlockingEnabled) return false
        if (pkg == appContext.packageName) return false          // temporizador y 2FA propios
        if (LauncherUtils.getDefaultDialerPackage(appContext) == pkg) return false  // llamadas
        if (LauncherUtils.getDefaultSmsPackage(appContext) == pkg) return false     // SMS

        // Modos restrictivos: todo bloqueado.
        if (isLocked || isNoSocialModeActive() || isWorkModeActive()) return true

        // Modo caminata/salida/cita: bloquea salvo que el ajuste lo permita.
        if (paseoModeEnabled) return !paseoNotificationsAllowed

        // Sin ningún modo activo: solo con la opción "Siempre".
        return notifBlockingAlways
    }

    // Modo Enfoque: duración por defecto (5-480 min)
    var focusDefaultMinutes: Int
        get() = prefs.getInt(KEY_FOCUS_DEFAULT_MINUTES, 25).coerceIn(5, 480)
        set(value) = prefs.edit().putInt(KEY_FOCUS_DEFAULT_MINUTES, value.coerceIn(5, 480)).apply()

    // ================================================================================
    // V24: PROGRAMACIÓN POMODORO (fases de trabajo/descanso del enfoque en curso)
    // Estructura: N descansos -> N+1 bloques de trabajo iguales. Empieza y termina en trabajo.
    // ================================================================================

    var pomodoroPhases: List<PomodoroPhase>
        get() {
            val json = prefs.getString(KEY_POMODORO_PHASES, null) ?: return emptyList()
            return try {
                val type = object : TypeToken<List<PomodoroPhase>>() {}.type
                gson.fromJson<List<PomodoroPhase>>(json, type) ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
        }
        set(value) {
            prefs.edit().putString(KEY_POMODORO_PHASES, gson.toJson(value)).apply()
        }

    /** Fase actual del Pomodoro en `now` (null si no hay Pomodoro activo). */
    fun currentPomodoroPhase(now: Long): PomodoroPhase? =
        pomodoroPhases.firstOrNull { now >= it.startTime && now < it.endTime }

    // ================================================================================
    // V32: PLAN DE ACTIVIDADES — el usuario divide el enfoque en actividades (con
    // título y duración) y descansos colocados donde quiera. Cada cambio de segmento
    // suena una alarma corta (~5 s).
    // ================================================================================

    var focusActivityPlan: List<FocusSegment>
        get() {
            val json = prefs.getString(KEY_FOCUS_ACTIVITY_PLAN, null) ?: return emptyList()
            return try {
                val type = object : TypeToken<List<FocusSegment>>() {}.type
                gson.fromJson<List<FocusSegment>>(json, type) ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
        }
        set(value) {
            prefs.edit().putString(KEY_FOCUS_ACTIVITY_PLAN, gson.toJson(value)).apply()
        }

    /** Minutos totales del plan (0 si no hay plan). */
    val focusPlanTotalMinutes: Int
        get() = focusActivityPlan.sumOf { it.durationMinutes.coerceAtLeast(1) }

    /** Convierte el plan en fases cronológicas (work/rest) desde startTime.
     * V33: los descansos internos dividen su actividad en bloques iguales (se restan
     * de su tiempo); los descansos exteriores se suman al total y van entre actividades. */
    fun buildPlanSchedule(startTime: Long, plan: List<FocusSegment>): List<PomodoroPhase> {
        if (validateFocusPlan(plan) != null) return emptyList()
        val phases = mutableListOf<PomodoroPhase>()
        var t = startTime
        for (seg in plan) {
            if (seg.type == "rest") {
                val durMs = seg.durationMinutes.coerceIn(1, 480) * 60_000L
                phases.add(PomodoroPhase("rest", t, t + durMs, "Descanso"))
                t += durMs
            } else {
                val title = seg.title.trim().ifBlank { "Actividad" }
                val n = seg.internalBreakCount.coerceIn(0, 6)
                val bm = seg.internalBreakMinutes.coerceIn(1, 60)
                val slotMs = seg.durationMinutes.coerceIn(1, 480) * 60_000L
                val workMs = (slotMs - n * bm * 60_000L).coerceAtLeast(0L)
                val perBlock = workMs / (n + 1)
                for (i in 0 until n) {
                    phases.add(PomodoroPhase("work", t, t + perBlock, title, seg.lockLevel))
                    t += perBlock
                    phases.add(PomodoroPhase("rest", t, t + bm * 60_000L, "Descanso"))
                    t += bm * 60_000L
                }
                phases.add(PomodoroPhase("work", t, t + perBlock, title, seg.lockLevel))
                t += perBlock
            }
        }
        return phases
    }

    /** Minutos efectivos de TRABAJO del plan (actividades menos sus descansos internos). */
    val focusPlanWorkMinutes: Int
        get() = focusActivityPlan.sumOf { seg ->
            if (seg.type == "rest") 0
            else {
                val n = seg.internalBreakCount.coerceAtLeast(0)
                val bm = seg.internalBreakMinutes.coerceAtLeast(1)
                (seg.durationMinutes - n * bm).coerceAtLeast(0)
            }
        }

    // ================================================================================
    // V42: PLAN DE ACCIÓN ↔ PLANIFICADOR. Los bloques de TRABAJO del plan se
    // emparejan 1:1 con los checks PENDIENTES del planificador de HOY, siguiendo
    // el orden jerárquico de las flechas (mismo algoritmo que el Kanban de PC).
    // Al vencer cada bloque, su check se marca solo y sincroniza a Firebase.
    // ================================================================================

    var focusItemBinding: List<FocusItemBinding>
        get() {
            val json = prefs.getString(KEY_FOCUS_ITEM_BINDING, null) ?: return emptyList()
            return try {
                val type = object : TypeToken<List<FocusItemBinding>>() {}.type
                gson.fromJson<List<FocusItemBinding>>(json, type) ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
        }
        set(value) {
            prefs.edit().putString(KEY_FOCUS_ITEM_BINDING, gson.toJson(value)).apply()
        }

    private fun todayKey(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())

    private fun loadLocalPlanner(date: String): List<PlannerWidget> =
        prefs.getString("planner_local_$date", null)?.let {
            try { gson.fromJson(it, object : TypeToken<List<PlannerWidget>>() {}.type) } catch (e: Exception) { null }
        } ?: emptyList()

    /** A qué check le toca trabajar AHORA (para UI; null si fuera de un bloque). */
    fun currentFocusTarget(now: Long): FocusItemBinding? =
        focusItemBinding.firstOrNull { now >= it.phaseStart && now < it.phaseEnd }

    // ---- V42: PLANES DE ACCIÓN PERSONALIZADOS (armados desde el planificador) ----

    var focusPlans: List<FocusPlan>
        get() {
            val json = prefs.getString(KEY_FOCUS_PLANS, null) ?: return emptyList()
            return try {
                val type = object : TypeToken<List<FocusPlan>>() {}.type
                gson.fromJson<List<FocusPlan>>(json, type) ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
        }
        private set(value) {
            prefs.edit().putString(KEY_FOCUS_PLANS, gson.toJson(value)).apply()
        }

    /** Plan seleccionado para vincular a la próxima sesión de enfoque ("" = ninguno). */
    var selectedFocusPlanId: String
        get() = prefs.getString(KEY_FOCUS_SELECTED_PLAN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_FOCUS_SELECTED_PLAN, value).apply()

    /** Crea o actualiza un plan (upsert local + sync Neon). */
    fun saveFocusPlan(plan: FocusPlan) {
        val plans = focusPlans.toMutableList()
        val idx = plans.indexOfFirst { it.id == plan.id }
        if (idx >= 0) plans[idx] = plan else plans.add(plan)
        focusPlans = plans
        neonLaunch {
            NeonApi.put(
                "${userBase()}/focus_plans/${NeonApi.encode(plan.id)}",
                mapOf(
                    "id" to plan.id,
                    "name" to plan.name,
                    "createdAt" to plan.createdAt,
                    "sourceWidgetId" to plan.sourceWidgetId,
                    "date" to plan.date,
                    "steps" to plan.steps.map { s ->
                        mapOf(
                            "widgetId" to s.widgetId,
                            "itemIndex" to s.itemIndex,
                            "label" to s.label,
                            "durationMinutes" to s.durationMinutes,
                            "lockMode" to s.lockMode,
                            "restAfterMinutes" to s.restAfterMinutes,
                        )
                    },
                ),
            )
        }
    }

    fun deleteFocusPlan(planId: String) {
        focusPlans = focusPlans.filter { it.id != planId }
        if (selectedFocusPlanId == planId) selectedFocusPlanId = ""
        neonLaunch {
            NeonApi.delete("${userBase()}/focus_plans/${NeonApi.encode(planId)}")
        }
    }

    /**
     * V46: persiste el MODO de bloqueo de un paso del plan vinculado (por su
     * etiqueta/título). Antes los cambios de chip morían con la sesión (R2) y
     * al reabrir Modos TODO se veía "total" otra vez.
     */
    fun setFocusPlanStepLockMode(planId: String, stepLabel: String, lockMode: String?) {
        if (planId.isBlank() || stepLabel.isBlank()) return
        val mode = when (lockMode) {
            "work_study", "no_social", "none" -> lockMode!!
            else -> "total"
        }
        val plans = focusPlans.toMutableList()
        val idx = plans.indexOfFirst { it.id == planId }
        if (idx < 0) return
        val p = plans[idx]
        var changed = false
        val newSteps = p.steps.map {
            if (it.label == stepLabel && it.lockMode != mode) {
                changed = true
                it.copy(lockMode = mode)
            } else it
        }
        if (!changed) return
        plans[idx] = p.copy(steps = newSteps)
        focusPlans = plans
        android.util.Log.d("ZEN_PLAN", "Modo persistido '$stepLabel' → $mode")
    }

    /**
     * Recorre el planificador desde un cajón origen siguiendo las flechas
     * (FLOW/DEPENDENCY/HIERARCHY; DECOR se ignora) y devuelve los checks en
     * orden topológico — la secuencia natural del flujo de trabajo.
     */
    fun buildPlanStepsFromWidget(date: String, sourceWidgetId: String): List<FocusPlanStep> {
        val all = loadLocalPlanner(date)
        val byId = all.associateBy { it.id }
        val source = byId[sourceWidgetId] ?: return emptyList()
        // Alcance: origen + lo alcanzable por conexiones salientes (BFS)
        val reachable = mutableSetOf(sourceWidgetId)
        val frontier = ArrayDeque(listOf(sourceWidgetId))
        while (frontier.isNotEmpty()) {
            val cur = byId[frontier.removeFirst()] ?: continue
            cur.connections.forEach { c ->
                if (c.type == ConnectionType.DECOR) return@forEach
                if (c.targetId in byId && c.targetId !in reachable) {
                    reachable.add(c.targetId)
                    frontier.addLast(c.targetId)
                }
            }
        }
        // Kahn dentro del subgrafo alcanzable, desempate por X (igual que PC)
        val sub = all.filter { it.id in reachable }
        val indeg = HashMap<String, Int>()
        val adj = HashMap<String, MutableList<String>>()
        sub.forEach { indeg[it.id] = 0; adj[it.id] = mutableListOf() }
        sub.forEach { w ->
            w.connections.forEach { c ->
                if (c.type == ConnectionType.DECOR) return@forEach
                if (c.targetId in reachable && c.targetId != w.id) {
                    adj[w.id]?.add(c.targetId)
                    indeg[c.targetId] = (indeg[c.targetId] ?: 0) + 1
                }
            }
        }
        val posById = HashMap<String, Int>()
        sub.sortedBy { it.x }.forEachIndexed { i, w -> posById[w.id] = i }
        val ready = sub.filter { (indeg[it.id] ?: 0) == 0 }.map { it.id }.sortedBy { posById[it] ?: 0 }.toMutableList()
        val ordered = mutableListOf<PlannerWidget>()
        val done = mutableSetOf<String>()
        while (ready.isNotEmpty()) {
            val id = ready.removeAt(0)
            if (id in done) continue
            done.add(id)
            byId[id]?.let { ordered.add(it) }
            adj[id]?.forEach { t ->
                indeg[t] = (indeg[t] ?: 1) - 1
                if ((indeg[t] ?: 0) == 0 && t !in done) ready.add(t)
            }
            ready.sortBy { posById[it] ?: 0 }
        }
        sub.forEach { if (it.id !in done) ordered.add(it) }
        // Aplanar SOLO los checks: únicamente los cajones tipo checklist son
        // accionables; viñetas/numeradas/notas pueden servir de puente en la
        // cadena pero no se convierten en actividades.
        val steps = mutableListOf<FocusPlanStep>()
        ordered.forEach { w ->
            if (w.type != "checklist") return@forEach
            w.items.forEachIndexed { idx, item ->
                steps.add(FocusPlanStep(w.id, idx, "${w.title.ifBlank { "Cajón" }} · ${item.content.ifBlank { "Ítem ${idx + 1}" }}"))
            }
        }
        return steps
    }

    /**
     * V50-B F5: fecha del tablero donde viven los checks de un plan.
     * Los planes se crean desde el planificador con la fecha del día visto
     * (puede ser mañana o ayer); leer SIEMPRE hoy hacía que un plan recién
     * creado en otro día apareciera como "ya completado".
     */
    private fun boardKeyForPlan(planId: String): String =
        focusPlans.find { it.id == planId }?.date?.takeIf { it.isNotBlank() } ?: todayKey()

    /** Pasos aún PENDIENTES del plan indicado, leídos en SU tablero (cajón existe + check sin marcar). */
    fun pendingStepsForPlan(planId: String): List<FocusPlanStep> {
        val plan = focusPlans.find { it.id == planId } ?: return emptyList()
        val widgets = loadLocalPlanner(boardKeyForPlan(planId)).associateBy { it.id }
        return plan.steps.filter { st ->
            val w = widgets[st.widgetId]
            w != null && st.itemIndex < w.items.size && !w.items[st.itemIndex].checked
        }
    }

    /**
     * Horario de sesión generado desde los pasos pendientes del plan vinculado:
     * cada paso = una actividad con su duración y su nivel de bloqueo, con
     * DESCANSOS CONFIGURABLES entre actividades (Fase 3, restAfterMinutes).
     * Las ediciones que el usuario haga encima viven SOLO en la sesión (R2).
     */
    fun buildSessionScheduleForSelectedPlan(): List<FocusSegment> {
        val steps = pendingStepsForPlan(selectedFocusPlanId)
        val out = mutableListOf<FocusSegment>()
        steps.forEachIndexed { i, st ->
            out.add(
                FocusSegment(
                    type = "work",
                    title = st.label,
                    durationMinutes = st.durationMinutes.coerceAtLeast(1),
                    lockLevel = st.lockMode
                )
            )
            val r = st.restAfterMinutes.coerceIn(0, 60)
            if (r > 0 && i < steps.size - 1) {
                out.add(FocusSegment(type = "rest", title = "", durationMinutes = r))
            }
        }
        return out
    }

    /**
     * Binding de la sesión: empareja CADA ACTIVIDAD del horario (agrupando sus
     * bloques partidos por descansos internos) con el siguiente paso pendiente
     * del plan de acción. Ventana = slot completo de la actividad, que incluye
     * sus descansos internos (el total consumido es exactamente durationMinutes).
     */
    private fun buildBindingFromPlanAndSegments(plan: List<FocusSegment>, startTime: Long): List<FocusItemBinding> {
        val pending = pendingStepsForPlan(selectedFocusPlanId)
        if (pending.isEmpty()) return emptyList()
        val bindings = mutableListOf<FocusItemBinding>()
        var t = startTime
        var si = 0
        for (seg in plan) {
            val slotMs = seg.durationMinutes.coerceIn(1, 480) * 60_000L
            if (seg.type == "rest") { t += slotMs; continue }
            val actStart = t
            t += slotMs
            val step = pending.getOrNull(si++) ?: continue
            bindings.add(FocusItemBinding(actStart, actStart + slotMs, step.widgetId, step.itemIndex))
        }
        return bindings
    }

    /** Tick barato desde el servicio: marca los checks cuyos bloques ya vencieron. */
    fun pollFocusProgress() {
        android.util.Log.d("ZEN_PLAN", "tick: locked=$isLocked binding=${focusItemBinding.size}")
        if (!isLocked) return
        val binding = focusItemBinding
        if (binding.isEmpty()) return
        val now = System.currentTimeMillis()
    val due = binding.filter { now >= it.phaseEnd }
    if (due.isEmpty()) return
    // F5: marcar en el tablero del plan vinculado (puede no ser hoy)
    val date = boardKeyForPlan(selectedFocusPlanId)
    val widgets = loadLocalPlanner(date).toMutableList()
        var changed = false
        due.forEach { b ->
            val wIdx = widgets.indexOfFirst { it.id == b.widgetId }
            if (wIdx >= 0) {
                val items = widgets[wIdx].items.toMutableList()
                if (b.itemIndex < items.size && !items[b.itemIndex].checked) {
                    items[b.itemIndex] = items[b.itemIndex].copy(checked = true)
                    widgets[wIdx] = widgets[wIdx].copy(items = items)
                    changed = true
                }
            }
        }
        if (changed) {
            android.util.Log.d("ZEN_PLAN", "Plan→Planner: ${due.size} bloque(s) cumplido(s), marcando checks")
            savePlannerBlocks(date, widgets)
        }
    }

    /**
     * FASE 2 (R1+R2): el usuario pasó el reto de "Ya terminé mi actividad".
     * - Sin horario de actividades → termina la sesión completa (bloqueo simple).
     * - Última actividad → marca su check y termina la sesión completa.
     * - Si hay más actividades: cierra la actual AHORA, marca su check, corre las
     *   fases siguientes y REGALA los minutos sobrantes a la siguiente actividad.
     */
    fun finishCurrentActivityEarly(): EarlyFinishResult {
        if (!isLocked) return EarlyFinishResult(true, 0, "")
        val now = System.currentTimeMillis()
        val phases = pomodoroPhases
        val curIdx = phases.indexOfFirst { now >= it.startTime && now < it.endTime }
        // Bloqueo sin plan de actividades → desbloqueo total clásico
        if (curIdx < 0 || phases[curIdx].type != "work") {
            stopLock()
            return EarlyFinishResult(true, 0, "")
        }
        val cur = phases[curIdx]
        // La actividad actual abarca también sus descansos internos posteriores:
        // avanzar mientras el mismo título vuelva después del descanso.
        var lastIdxOfCur = curIdx
        var k = curIdx + 1
        while (k < phases.size) {
            if (phases[k].type == "work") {
                if (phases[k].title == cur.title) { lastIdxOfCur = k; k++ } else break
            } else {
                val nxt = phases.drop(k + 1).firstOrNull { it.type == "work" }
                if (nxt != null && nxt.title == cur.title) k++ else break
            }
        }
        val hasNextWork = phases.drop(lastIdxOfCur + 1).any { it.type == "work" }
        if (!hasNextWork) {
            val leftoverLast = ((phases[lastIdxOfCur].endTime - now) / 60_000L).toInt()
            markBindingCheckAt(now)
            appendEarlyFinishLog(cur.title, leftoverLast)
            stopLock()
            return EarlyFinishResult(
                true, 0, "",
                completedTitles = earlyFinishLog.map { it.title },
                totalGrantedSoFar = earlyFinishLog.sumOf { it.minutes }
            )
        }
        val leftoverMs = (phases[lastIdxOfCur].endTime - now).coerceAtLeast(0L)
        val newPhases = mutableListOf<PomodoroPhase>()
        newPhases.addAll(phases.subList(0, curIdx))
        newPhases.add(cur.copy(endTime = now))
        val tail = phases.subList(lastIdxOfCur + 1, phases.size)
        val nextWorkRel = tail.indexOfFirst { it.type == "work" }
        val nextTitle = if (nextWorkRel >= 0) tail[nextWorkRel].title else ""
        // Sin solapamientos (validado en tools/sim_motor_v3.js, S2): el primer
        // segmento del resto se ANCLA en `now` conservando su duración; los
        // siguientes se encadenan; la siguiente actividad recibe el sobrante
        // como duración extra. Lo posterior conserva sus horas originales.
        var anchor = now
        tail.forEachIndexed { j, p ->
            val dur = p.endTime - p.startTime
            var e = anchor + dur
            if (j == nextWorkRel) e += leftoverMs // R2: el sobrante se regala a la siguiente
            newPhases.add(p.copy(startTime = anchor, endTime = e))
            anchor = e
        }
        pomodoroPhases = newPhases
        markBindingCheckAt(now)
        appendEarlyFinishLog(cur.title, (leftoverMs / 60_000L).toInt())
        focusItemBinding = rebuildFocusBindingFromPhases(newPhases)
        setLastAnnouncedSegmentKey("") // que suene la alarma al entrar la nueva actividad
        return EarlyFinishResult(
            false,
            (leftoverMs / 60_000L).toInt(),
            nextTitle,
            completedTitles = earlyFinishLog.map { it.title },
            totalGrantedSoFar = earlyFinishLog.sumOf { it.minutes }
        )
    }

    /** FASE 3: agrega una entrada al log de recompensas de la sesión. */
    private fun appendEarlyFinishLog(title: String, minutes: Int) {
        if (title.isBlank()) return
        earlyFinishLog = earlyFinishLog + EarlyFinishEntry(title, minutes.coerceAtLeast(0))
    }

    /** FASE 3: historial de actividades terminadas antes de tiempo en esta sesión. */
    var earlyFinishLog: List<EarlyFinishEntry>
        get() = prefs.getString(KEY_FOCUS_EARLY_LOG, null)?.let {
            try { gson.fromJson(it, object : TypeToken<List<EarlyFinishEntry>>() {}.type) } catch (e: Exception) { null }
        } ?: emptyList()
        set(value) { prefs.edit().putString(KEY_FOCUS_EARLY_LOG, gson.toJson(value)).apply() }

    // ================================================================================
    // FASE 3: RETO POR CÓDIGO DE EXTENSIÓN. La app genera un código y lo publica
    // en /users/<targetKey>/device_info/challenge_code; la extensión de Chrome lo lee,
    // muestra una NOTIFICACIÓN y el usuario lo teclea aquí para validar.
    // ================================================================================

    @Volatile private var pendingChallengeCode: String? = null

    /** Genera el código y lo publica solo si la extensión está conectada. */
    fun generateExtensionChallenge(onResult: (Boolean) -> Unit = {}) {
        if (!isExtensionConnected) { onResult(false); return }
        val code = (100000..999999).random().toString()
        val expiresAt = System.currentTimeMillis() + 120_000L
        neonLaunch {
            val ok = NeonApi.put(
                "${userBase()}/device_info/challenge_code",
                mapOf("value" to code, "expiresAt" to expiresAt),
            ) != null
            if (ok) {
                android.util.Log.d("ZEN_PLAN", "Código de reto publicado (expira en 120 s)")
                pendingChallengeCode = code
            }
            postMain { onResult(ok) }
        }
    }

    /** Valida el código tecleado contra el pendiente de esta sesión. */
    fun validateExtensionChallenge(input: String): Boolean =
        pendingChallengeCode != null && input.trim() == pendingChallengeCode

    /** Limpia el código local y en la nube (al validar, cancelar o expirar). */
    fun clearExtensionChallenge() {
        pendingChallengeCode = null
        neonLaunch {
            NeonApi.delete("${userBase()}/device_info/challenge_code")
        }
    }

    /** Marca YA el check del planificador cuya ventana de binding cubre `time`. */
    private fun markBindingCheckAt(time: Long): Boolean {
    val b = focusItemBinding.firstOrNull { time >= it.phaseStart && time < it.phaseEnd } ?: return false
    // F5: marcar en el tablero del plan vinculado (puede no ser hoy)
    val date = boardKeyForPlan(selectedFocusPlanId)
    val widgets = loadLocalPlanner(date).toMutableList()
        val wIdx = widgets.indexOfFirst { it.id == b.widgetId }
        if (wIdx < 0) return false
        val items = widgets[wIdx].items.toMutableList()
        if (b.itemIndex >= items.size || items[b.itemIndex].checked) return false
        items[b.itemIndex] = items[b.itemIndex].copy(checked = true)
        widgets[wIdx] = widgets[wIdx].copy(items = items)
        savePlannerBlocks(date, widgets)
        android.util.Log.d("ZEN_PLAN", "Fin anticipado: marcado ${b.widgetId}[${b.itemIndex}]")
        return true
    }

    /** Reempareja los pasos pendientes con las actividades restantes de las fases. */
    private fun rebuildFocusBindingFromPhases(phases: List<PomodoroPhase>): List<FocusItemBinding> {
        val pending = pendingStepsForPlan(selectedFocusPlanId)
        if (pending.isEmpty()) return emptyList()
        data class Act(var start: Long, var end: Long, val title: String)
        val acts = mutableListOf<Act>()
        for (p in phases) {
            if (p.type != "work" || p.endTime <= System.currentTimeMillis()) continue
            val last = acts.lastOrNull()
            if (last != null && last.title == p.title) last.end = p.endTime
            else acts.add(Act(p.startTime, p.endTime, p.title))
        }
        return acts.mapIndexedNotNull { idx, a ->
            pending.getOrNull(idx)?.let { FocusItemBinding(a.start, a.end, it.widgetId, it.itemIndex) }
        }
    }

    /** Título de la actividad/descanso actual (para la pantalla de bloqueo). */
    fun currentActivityTitle(now: Long): String {
        val phase = currentPomodoroPhase(now) ?: return ""
        return phase.title.ifBlank { if (phase.type == "rest") "Descanso" else "Enfoque" }
    }

    private val lastAnnouncedSegmentKey: String
        get() = prefs.getString(KEY_FOCUS_LAST_ANNOUNCED, "") ?: ""

    private fun setLastAnnouncedSegmentKey(key: String) {
        prefs.edit().putString(KEY_FOCUS_LAST_ANNOUNCED, key).apply()
    }

    /** Comprueba si cambió el segmento actual y, si lo hizo, suena la alarma. Barato: 1 lectura. */
    // V45.2: nivel de bloqueo del segmento ACTIVO de la sesión (lo lee el servicio
    // de vigilancia cada 80 ms para decidir qué apps se permiten). null = total.
    @Volatile
    var sessionSegmentLevel: String? = null
        private set

    fun pollSegmentAlarm() {
        if (!isLocked) return
        val now = System.currentTimeMillis()
        val phase = currentPomodoroPhase(now) ?: return
        val key = "${phase.startTime}|${phase.endTime}|${phase.type}"
        val last = lastAnnouncedSegmentKey
        if (key != last) {
            if (last.isNotEmpty()) {
                playSegmentAlarm(now)
            }
            setLastAnnouncedSegmentKey(key)
        }
        // V45.2: al cambiar de segmento, publicar el modo de la tarea vigente
        if (phase.lockLevel != sessionSegmentLevel) {
            sessionSegmentLevel = phase.lockLevel
            android.util.Log.d(
                "ZEN_PLAN",
                "Segmento '${phase.title}' → modo=${phase.lockLevel ?: "total"} (hasta ${phase.endTime})"
            )
        }
    }

    @Volatile private var alarmPlayer: MediaPlayer? = null

    /** Reproduce una alarma corta (~5 s) eligiendo un sonido distinto cada vez.
     *  V47: solo tonos suaves — fuera los timbres tipo alerta sísmica. */
    private fun playSegmentAlarm(now: Long) {
        val phase = currentPomodoroPhase(now)
        try {
            val pool = intArrayOf(
                R.raw.chime_soft, R.raw.chime_warm, R.raw.chime_bright, R.raw.pop_soft
            )
            val resId = pool[pool.indices.random()]
            alarmPlayer?.let {
                try { if (it.isPlaying) it.stop() } catch (_: Exception) {}
                try { it.release() } catch (_: Exception) {}
            }
            val player = MediaPlayer.create(appContext, resId) ?: return
            player.isLooping = true
            player.start()
            alarmPlayer = player
            val label = runCatching { appContext.resources.getResourceEntryName(resId) }.getOrNull() ?: "?"
            android.util.Log.d("ZEN_PLAN", "Alarma de segmento -> $label")
            Handler(Looper.getMainLooper()).postDelayed({
                try { player.stop() } catch (_: Exception) {}
                try { player.release() } catch (_: Exception) {}
                if (alarmPlayer === player) alarmPlayer = null
            }, 5000)
        } catch (e: Exception) {
            android.util.Log.e("ZEN_PLAN", "No se pudo reproducir la alarma", e)
        }
    }

    /** True si ahora mismo estamos en una fase de DESCANSO del Pomodoro. */
    val isPomodoroRestPhase: Boolean
        get() = currentPomodoroPhase(System.currentTimeMillis())?.type == "rest"

    /** Descanso libre: durante una fase de descanso se permite desbloqueo sin reto. */
    fun unlockForRest() {
        val phase = currentPomodoroPhase(System.currentTimeMillis()) ?: return
        if (phase.type != "rest") return
        val now = System.currentTimeMillis()
        tempUnlockEndTime = phase.endTime.coerceAtMost(lockEndTime)
        cooldownEndTime = 0L
        android.util.Log.d("ZEN_POMODORO", "Descanso libre concedido hasta $tempUnlockEndTime")
        // V28: propagar el desbloqueo temporal a la extensión (tregua_until)
        pushLockStateToFirebase(isLocked, lockEndTime)
    }

    val isTempUnlocked: Boolean
        get() = System.currentTimeMillis() < tempUnlockEndTime

    val isCooldownActive: Boolean
        get() = System.currentTimeMillis() < cooldownEndTime

    val cooldownTimeRemaining: Long
        get() {
            val remaining = cooldownEndTime - System.currentTimeMillis()
            return if (remaining < 0) 0 else remaining
        }

    fun startLock(durationMinutes: Int, sessionSchedule: List<FocusSegment>? = null) {
        val now = System.currentTimeMillis()
        earlyFinishLog = emptyList() // FASE 3: log de recompensas por sesión
        // V42.1: un plan de acción vinculado puede traer su PROPIO horario de
        // sesión (generado desde sus checks pendientes). Tiene prioridad sobre
        // el plan de actividades guardado y NO lo sobrescribe (R2: solo sesión).
        val overrideValid = sessionSchedule != null &&
            sessionSchedule.isNotEmpty() &&
            validateFocusPlan(sessionSchedule!!) == null
        val plan = if (overrideValid) sessionSchedule!! else focusActivityPlan
        val planValid = plan.isNotEmpty() && validateFocusPlan(plan) == null
        // V32/V33: si hay plan válido, el plan define la duración y las fases
        pomodoroPhases = if (planValid) {
            buildPlanSchedule(now, plan)
        } else {
            emptyList()
        }
        // V45 FIX: la duración debe salir del horario EFECTIVO de esta sesión
        // (`plan`: override del plan vinculado o plan guardado). Antes usaba
        // focusPlanTotalMinutes, que siempre apunta al plan GUARDADO y devuelve 0
        // si está vacío → endTime = ahora → la sesión moría al instante.
        val effectiveMinutes = if (planValid) {
            plan.sumOf { it.durationMinutes.coerceAtLeast(1) }
        } else durationMinutes
        val endTime = now + (effectiveMinutes * 60 * 1000)
        lockEndTime = endTime
        // V42.1: emparejar cada ACTIVIDAD del horario ↔ check pendiente del plan.
        // SOLO cuando la sesión nace de un plan vinculado (horario explícito);
        // el inicio rápido del launcher es enfoque libre y no marca nada.
        focusItemBinding = if (planValid && overrideValid && selectedFocusPlanId.isNotBlank()) {
            buildBindingFromPlanAndSegments(plan, now)
        } else {
            emptyList()
        }
        // V32: no anunciar la primera fase al iniciar el enfoque
        setLastAnnouncedSegmentKey(
            pomodoroPhases.firstOrNull()?.let { "${it.startTime}|${it.endTime}|${it.type}" } ?: ""
        )
        // Asignación aleatoria de frases (generador combinatorio, miles de variantes)
        longPhrase = PhraseGenerator.longFinish()
        mediumPhrase = PhraseGenerator.mediumTemp()
        shortPhrase = PhraseGenerator.shortFinished()
        isLocked = true
        tempUnlockEndTime = 0L
        cooldownEndTime = 0L
        sessionSegmentLevel = null // V45.2: arranca en el nivel del primer segmento
        pushLockStateToFirebase(true, endTime)
        schedulePhaseBoundaryAlarms() // V47: fronteras exactas aunque el loop duerma
    }

    fun stopLock() {
        cancelPhaseBoundaryAlarms() // V47: sin sesión → sin alarmas de frontera
        // V44 FIX: al terminar la sesión (natural o manual) marcar TODOS los
        // checks cuyos bloques ya vencieron. Con actividades cortas (1 min) el
        // fin puede llegar antes que el siguiente tick del servicio.
        try {
            val binding = focusItemBinding
            if (binding.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val due = binding.filter { now >= it.phaseEnd }
                if (due.isNotEmpty()) {
                    // F5: marcar en el tablero del plan vinculado (puede no ser hoy)
                    val date = boardKeyForPlan(selectedFocusPlanId)
                    val widgets = loadLocalPlanner(date).toMutableList()
                    var changed = false
                    due.forEach { b ->
                        val wIdx = widgets.indexOfFirst { it.id == b.widgetId }
                        if (wIdx >= 0) {
                            val items = widgets[wIdx].items.toMutableList()
                            if (b.itemIndex < items.size && !items[b.itemIndex].checked) {
                                items[b.itemIndex] = items[b.itemIndex].copy(checked = true)
                                widgets[wIdx] = widgets[wIdx].copy(items = items)
                                changed = true
                            }
                        }
                    }
                    if (changed) {
                        android.util.Log.d("ZEN_PLAN", "stopLock: ${due.size} bloque(s) marcado(s) al cerrar sesión")
                        savePlannerBlocks(date, widgets)
                    }
                }
            }
        } catch (_: Exception) {
        }
        isLocked = false
        lockEndTime = 0L
        tempUnlockEndTime = 0L
        cooldownEndTime = 0L
        pomodoroPhases = emptyList()
        focusItemBinding = emptyList()
        sessionSegmentLevel = null // V45.2: sin sesión → sin nivel de segmento
        setLastAnnouncedSegmentKey("")
        alarmPlayer?.let {
            try { if (it.isPlaying) it.stop() } catch (_: Exception) {}
            try { it.release() } catch (_: Exception) {}
        }
        alarmPlayer = null
        pushLockStateToFirebase(false, 0L)
    }

    // ================================================================================
    // V47: ALARMAS EXACTAS POR FRONTERA — el loop de 80 ms puede quedarse dormido
    // bajo Doze/HiOS; estas alarmas aplican modo/marcado/tono aunque eso pase.
    // ================================================================================

    /** Agenda una alarma exacta en cada frontera del plan + una al final de la sesión. */
    fun schedulePhaseBoundaryAlarms() {
        cancelPhaseBoundaryAlarms()
        try {
            val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val now = System.currentTimeMillis()
            val phaseEnds = pomodoroPhases.map { it.endTime }
                .filter { it > now }
                .distinct()
                .take(59)
            val boundaries = (phaseEnds + lockEndTime).filter { it > now }
            if (boundaries.isEmpty()) return
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            boundaries.forEachIndexed { i, at ->
                val pi = PendingIntent.getBroadcast(
                    appContext,
                    REQUEST_PHASE_ALARM_BASE + i,
                    Intent(appContext, PhaseAlarmReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                if (exact) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                }
            }
            android.util.Log.d("ZEN_PLAN", "V47: ${boundaries.size} alarma(s) de frontera programadas")
        } catch (e: Exception) {
            android.util.Log.e("ZEN_PLAN", "No se pudieron programar las alarmas de frontera", e)
        }
    }

    /** Cancela todas las alarmas de frontera posibles (hasta 60 slots). */
    fun cancelPhaseBoundaryAlarms() {
        try {
            val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            for (i in 0 until 64) {
                val pi = PendingIntent.getBroadcast(
                    appContext,
                    REQUEST_PHASE_ALARM_BASE + i,
                    Intent(appContext, PhaseAlarmReceiver::class.java),
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                ) ?: continue
                am.cancel(pi)
            }
        } catch (_: Exception) {
        }
    }

    /** Llamada por [PhaseAlarmReceiver]: aplica el segmento vigente y marca checks vencidos. */
    fun onPhaseBoundary() {
        if (!isLocked) return
        val now = System.currentTimeMillis()
        if (now >= lockEndTime) {
            android.util.Log.d("ZEN_PLAN", "V47: frontera final → stopLock")
            stopLock()
            return
        }
        pollSegmentAlarm()
        pollFocusProgress()
    }

    fun startTempUnlock() {
        val now = System.currentTimeMillis()
        tempUnlockEndTime = now + (5 * 60 * 1000)
        cooldownEndTime = now + (15 * 60 * 1000)
        // V28: propagar la tregua a la extensión (tregua_until)
        pushLockStateToFirebase(isLocked, lockEndTime)
    }

    /** Termina el descanso Pomodoro en curso y adelanta el resto de fases para volver a trabajo ya. */
    fun endPomodoroRestNow() {
        val now = System.currentTimeMillis()
        val phase = currentPomodoroPhase(now) ?: return
        if (phase.type != "rest") return
        val remainingRest = phase.endTime - now
        val phases = pomodoroPhases.toMutableList()
        val idx = phases.indexOfFirst { it.startTime == phase.startTime && it.endTime == phase.endTime }
        if (idx < 0) return
        phases.removeAt(idx)
        val updated = phases.map { p ->
            if (p.startTime >= phase.endTime) {
                PomodoroPhase(p.type, p.startTime - remainingRest, p.endTime - remainingRest, p.title)
            } else {
                p
            }
        }
        pomodoroPhases = updated
        tempUnlockEndTime = 0L
        schedulePhaseBoundaryAlarms() // V47: las fronteras se movieron → re-agendar
        android.util.Log.d("ZEN_POMODORO", "Descanso terminado anticipadamente; fases re-programadas")
    }

    val devicePin: String
        get() {
            var pin = prefs.getString("device_unique_pin", "") ?: ""
            if (pin.isEmpty()) {
                val randomNum = 1000 + java.util.Random().nextInt(9000)
                pin = "FOC-$randomNum"
                prefs.edit().putString("device_unique_pin", pin).apply()
            }
            return pin
        }

    var userSyncKey: String
        get() {
            val key = prefs.getString("user_sync_key", "") ?: ""
            return if (key.isNotEmpty()) key else devicePin
        }
        set(value) {
            val clean = value.lowercase().trim().replace(Regex("[^a-z0-9_@.-]"), "_")
            prefs.edit().putString("user_sync_key", clean).apply()
            pushLockStateToFirebase(isLocked, lockEndTime)
        }

    val deviceBrand: String = android.os.Build.MANUFACTURER.uppercase()
    val deviceModel: String = android.os.Build.MODEL

    var isExtensionConnected: Boolean = false
        private set

    /** V24 (Bug 4): true si hay sesión de Google guardada (email persistido al firmar). */
    val isGoogleSignedIn: Boolean
        get() = googleUserEmail.isNotEmpty()

    /** Email de Google del usuario autenticado (guardado en prefs al firmar). */
    val googleUserEmail: String
        get() = prefs.getString("google_user_email", "") ?: ""

    /** Visible en ConfigScreen (antes mostrada la UID de Firebase Auth). */
    val firebaseUid: String?
        get() = if (targetKey.isNotEmpty()) targetKey else null

    /**
     * V24.1: clave limpia del nodo del usuario en Neon (/users/<targetKey>).
     * Es la MISMA que publica el teléfono en device_info y en LAN para que la
     * extensión la adopte y ambos dispositivos usen exactamente el mismo nodo.
     */
    val targetKey: String
        get() {
            val email = googleUserEmail
            val rawKey = if (email.isNotEmpty()) email else userSyncKey
            return rawKey.lowercase().trim().replace(Regex("[^a-z0-9_]"), "_")
        }

    /** Ruta base del nodo del usuario en la Neon API. */
    private fun userBase(): String = NeonApi.userBase(targetKey)

    private var extensionPingListenerStarted = false

    /**
     * Sondeo periódico: detecta si la extensión de Chrome está conectada leyendo
     * /users/<targetKey>/device_info/extension_last_ping desde Neon.
     */
    fun startExtensionPingListener() {
        if (extensionPingListenerStarted) return
        extensionPingListenerStarted = true

        pollEvery("extPing", 30000) {
            val obj = NeonApi.get("${userBase()}/device_info") ?: return@pollEvery
            val extPing = NeonApi.safeLong(obj.get("extension_last_ping"), 0L)
            isExtensionConnected = (System.currentTimeMillis() - extPing) < 60000
            android.util.Log.d("ZEN_SYNC", "extPing poll: $extPing, active=${isExtensionConnected}")
        }
    }

    private var remoteLockCallback: ((Boolean) -> Unit)? = null

    /**
     * V20: sondeo periódico de /users/<targetKey>/lock_state (Neon) para
     * propagar el bloqueo cruzado Chrome -> Android. Si otro dispositivo
     * (extensión Chrome) inicia o termina un bloqueo, este teléfono reacciona.
     */
    fun startLockStateListener(callback: ((Boolean) -> Unit)? = null) {
        if (callback != null) remoteLockCallback = callback

        pollEvery("lockState", 10000) {
            val obj = NeonApi.get("${userBase()}/lock_state") ?: return@pollEvery
            postMain {
                val changed = applyRemoteLockState(
                    isLockedRemote = NeonApi.safeBool(obj.get("is_locked")),
                    expiresAtRemote = NeonApi.safeLong(obj.get("expires_at")),
                    sourceDevice = NeonApi.safeStr(obj.get("source_device")),
                    phasesJson = obj.get("phases"),
                )
                if (changed != null) remoteLockCallback?.invoke(changed)
            }
        }
    }

    /** Aplica un estado de bloqueo remoto. Devuelve el nuevo estado si cambió, null si no. */
    private fun applyRemoteLockState(
        isLockedRemote: Boolean,
        expiresAtRemote: Long,
        sourceDevice: String,
        phasesJson: com.google.gson.JsonElement?
    ): Boolean? {
        // No reaccionar a nuestro propio estado (evitar eco infinito)
        if (sourceDevice == "android") {
            updateRemoteSessionEndTime(expiresAtRemote)
            return null
        }
        if (!crossDeviceLockEnabled) {
            updateRemoteSessionEndTime(expiresAtRemote)
            return null
        }

        val now = System.currentTimeMillis()
        if (isLockedRemote && expiresAtRemote > now) {
            if (!isLocked) {
                // Aplicar bloqueo remoto (no re-enviar a Neon para evitar eco)
                isLocked = true
                lockEndTime = expiresAtRemote
                tempUnlockEndTime = 0L
                cooldownEndTime = 0L
                // V24: aplicar las fases Pomodoro enviadas por el dispositivo remoto
                val remotePhases = mutableListOf<PomodoroPhase>()
                if (phasesJson != null && phasesJson.isJsonArray) {
                    for (el in phasesJson.asJsonArray) {
                        if (!el.isJsonObject) continue
                        val o = el.asJsonObject
                        val type = NeonApi.safeStr(o.get("type"), "work")
                        val startMs = NeonApi.safeLong(o.get("start_ms"), NeonApi.safeLong(o.get("start")))
                        val endMs = NeonApi.safeLong(o.get("end_ms"), NeonApi.safeLong(o.get("end")))
                        if (endMs > startMs) remotePhases.add(PomodoroPhase(type, startMs, endMs))
                    }
                }
                pomodoroPhases = remotePhases
                if (longPhrase.isBlank()) longPhrase = PhraseGenerator.longFinish()
                if (mediumPhrase.isBlank()) mediumPhrase = PhraseGenerator.mediumTemp()
                if (shortPhrase.isBlank()) shortPhrase = PhraseGenerator.shortFinished()
                android.util.Log.d("ZEN_SYNC", "Bloqueo cruzado aplicado desde $sourceDevice (hasta $expiresAtRemote)")
                return true
            }
        } else if (!isLockedRemote && isLocked) {
            // Desbloqueo remoto
            isLocked = false
            lockEndTime = 0L
            tempUnlockEndTime = 0L
            cooldownEndTime = 0L
            pomodoroPhases = emptyList()
            remoteSessionEndTime = 0L
            android.util.Log.d("ZEN_SYNC", "Desbloqueo cruzado aplicado desde $sourceDevice")
            return false
        }
        return null
    }

    private var remoteConfigCallback: ((Boolean, Boolean) -> Unit)? = null
    /**
     * V20.2: sondeo periódico de /users/<targetKey>/config (Neon) para que los
     * ajustes cambiados desde la extensión de Chrome (bloqueo cruzado) se
     * reflejen en el teléfono.
     * V24: el modo oscuro ya NO se sincroniza desde la extensión (Bug 2).
     */
    fun startConfigListener(callback: ((Boolean, Boolean) -> Unit)? = null) {
        if (callback != null) remoteConfigCallback = callback

        pollEvery("config", 30000) {
            val obj = NeonApi.get("${userBase()}/config") ?: return@pollEvery
            val remoteCross = obj.get("cross_device_lock_enabled")

            if (remoteCross != null && !remoteCross.isJsonNull) {
                val remoteCrossBool = NeonApi.safeBool(remoteCross, crossDeviceLockEnabled)
                if (remoteCrossBool != crossDeviceLockEnabled) {
                    prefs.edit().putBoolean(KEY_CROSS_DEVICE_LOCK, remoteCrossBool).apply()
                    android.util.Log.d("ZEN_SYNC", "Bloqueo cruzado remoto aplicado desde la extensión: $remoteCrossBool")
                }
                // V32: los ajustes Pomodoro remotos se eliminaron (descansos via plan)
                postMain {
                    remoteConfigCallback?.invoke(darkModeEnabled, crossDeviceLockEnabled)
                }
            }
        }
    }

    // ================================================================================
    // V24 (Propuesta 2): TREGUA DE EMERGENCIA VERIFICADA POR EL 2º DISPOSITIVO
    // El PC escribe una solicitud en /users/<target>/tregua_request; el teléfono
    // la aprueba o deniega y la extensión la procesa en su siguiente poll.
    // ================================================================================
    private val treguaRequestCallbacks = mutableListOf<(String, Long) -> Unit>()
    private var lastTreguaRequestId = ""

    fun startTreguaRequestListener(callback: ((String, Long) -> Unit)? = null) {
        if (callback != null && !treguaRequestCallbacks.contains(callback)) {
            treguaRequestCallbacks.add(callback)
        }

        pollEvery("tregua", 10000) {
            val obj = NeonApi.get("${userBase()}/tregua_request") ?: return@pollEvery
            val reqId = NeonApi.safeStr(obj.get("id"))
            if (reqId.isEmpty()) return@pollEvery
            val requester = NeonApi.safeStr(obj.get("requester"))
            val responded = NeonApi.safeBool(obj.get("responded"))
            val requestedAt = NeonApi.safeLong(obj.get("requested_at"))
            // Ignorar solicitudes propias, ya respondidas o repeticiones de la misma
            if (requester == "android" || responded) return@pollEvery
            if (reqId == lastTreguaRequestId) return@pollEvery
            lastTreguaRequestId = reqId
            android.util.Log.d("ZEN_SYNC", "Solicitud de tregua desde $requester ($reqId)")
            val callbacks = treguaRequestCallbacks.toList()
            postMain { callbacks.forEach { cb -> cb.invoke(reqId, requestedAt) } }
        }
    }

    /** Responde a la solicitud de tregua del otro dispositivo */
    fun respondTreguaRequest(approved: Boolean) {
        val reqId = lastTreguaRequestId
        if (reqId.isEmpty()) return
        neonLaunch {
            NeonApi.put(
                "${userBase()}/tregua_request",
                mapOf(
                    "id" to reqId,
                    "approved" to approved,
                    "responded" to true,
                    "responded_by" to "android",
                    "responded_at" to System.currentTimeMillis(),
                ),
            )
        }
    }

    // ================================================================================
    // V24.1: AUTENTICACIÓN DE DOS PASOS DEL BLOQUEO CRUZADO (código del TELÉFONO -> PC)
    // El PC SOLO solicita (status:'requesting'). El TELÉFONO genera el código, lo
    // muestra en su notificación y lo publica de vuelta (status:'pending' + code).
    // El usuario escribe el código en el PC y la extensión lo verifica.
    // ================================================================================
    private val authRequestCallbacks = mutableListOf<(String, String) -> Unit>() // (reqId, code)
    private var lastAuthRequestId = ""

    fun startAuthRequestListener(callback: ((String, String) -> Unit)? = null) {
        if (callback != null && !authRequestCallbacks.contains(callback)) {
            authRequestCallbacks.add(callback)
        }

        pollEvery("authReq", 10000) {
            val obj = NeonApi.get("${userBase()}/auth_request") ?: return@pollEvery
            val reqId = NeonApi.safeStr(obj.get("id"))
            if (reqId.isEmpty()) return@pollEvery
            val requester = NeonApi.safeStr(obj.get("requester"))
            val status = NeonApi.safeStr(obj.get("status"))
            val code = NeonApi.safeStr(obj.get("code"))
            val requestedAt = NeonApi.safeLong(obj.get("requested_at"))
            val expiresAt = NeonApi.safeLong(obj.get("expires_at"), System.currentTimeMillis() + 3 * 60 * 1000)
            // Solo atender solicitudes del PC y nuevas
            if (requester != "chrome_extension") return@pollEvery
            if (reqId == lastAuthRequestId) return@pollEvery
            lastAuthRequestId = reqId
            if (System.currentTimeMillis() > expiresAt) return@pollEvery // solicitud caducada

            if (status == "requesting") {
                // V24.1: la extensión SOLICITA el código; el TELÉFONO lo genera,
                // lo muestra por notificación y lo publica de vuelta para que la
                // extensión lo lea y pueda verificarlo al escribirlo en el PC.
                val generated = (1000..9999).random().toString()
                android.util.Log.d("ZEN_2FA", "Solicitud del PC recibida. Código generado por el teléfono: $generated")
                neonLaunch {
                    NeonApi.put(
                        "${userBase()}/auth_request",
                        mapOf(
                            "id" to reqId,
                            "requester" to "mobile",
                            "status" to "pending",
                            "code" to generated,
                            "requested_at" to requestedAt,
                            "expires_at" to expiresAt,
                            "responded_at" to System.currentTimeMillis(),
                        ),
                    )
                }
                // Notificar a las UI (notificación + diálogo MainActivity)
                val callbacks = authRequestCallbacks.toList()
                postMain { callbacks.forEach { cb -> cb.invoke(reqId, generated) } }
            } else if (status == "pending" && code.isNotEmpty()) {
                // Compatibilidad: extensión vieja que ya enviaba el código (status pending)
                android.util.Log.d("ZEN_2FA", "Código de verificación recibido desde el PC (flujo antiguo): $code")
                val callbacks = authRequestCallbacks.toList()
                postMain { callbacks.forEach { cb -> cb.invoke(reqId, code) } }
            }
        }
    }

    /**
     * Envía heartbeat del dispositivo Android a Neon.
     * Escribe en /users/<targetKey>/device_info y lee extension_last_ping.
     */
    fun pushDeviceHeartbeat(onResult: ((Boolean) -> Unit)? = null) {
        val now = System.currentTimeMillis()
        neonLaunch {
            NeonApi.put(
                "${userBase()}/device_info",
                mapOf(
                    "brand" to deviceBrand,
                    "model" to deviceModel,
                    "android_last_ping" to now,
                    "last_ping" to now,
                    "online" to true,
                    "target_key" to targetKey,
                ),
            )
            val obj = NeonApi.get("${userBase()}/device_info")
            val extPing = obj?.let { NeonApi.safeLong(it.get("extension_last_ping"), 0L) } ?: 0L
            val diff = now - extPing
            isExtensionConnected = diff < 60000
            android.util.Log.d("ZEN_SYNC", "Heartbeat OK! extPing=$extPing, diff=${diff}ms, active=${isExtensionConnected}")
            postMain { onResult?.invoke(isExtensionConnected) }
        }
    }

    /**
     * Envía estado de bloqueo a Neon. Escribe en /users/<targetKey>/lock_state
     */
    fun pushLockStateToFirebase(locked: Boolean, expiresAt: Long) {
        // V20: si el bloqueo cruzado está desactivado, este dispositivo no publica su estado
        if (!crossDeviceLockEnabled) return
        neonLaunch {
            pushDeviceHeartbeat()
            val phasesData = pomodoroPhases.map { p ->
                mapOf(
                    "type" to p.type,
                    "start_ms" to p.startTime,
                    "end_ms" to p.endTime,
                )
            }
            val data = mapOf(
                "is_locked" to locked,
                "expires_at" to expiresAt,
                // V28: desbloqueo temporal (tregua) activo desde el teléfono; 0 si no hay
                "tregua_until" to (if (isTempUnlocked) tempUnlockEndTime else 0L),
                "updated_at" to System.currentTimeMillis(),
                "source_device" to "android",
                "pomodoro_enabled" to (locked && pomodoroPhases.isNotEmpty()),
                "phases" to phasesData,
            )
            NeonApi.put("${userBase()}/lock_state", data)
        }
    }

    /** Escribe el perfil del usuario en /users/<targetKey>/profile */
    fun pushUserProfile(role: String = "admin") {
        val email = googleUserEmail
        if (email.isEmpty()) return
        neonLaunch {
            NeonApi.put(
                "${userBase()}/profile",
                mapOf("email" to email, "role" to role),
            )
        }
    }

    // ================================================================================
    // GESTIÓN DE NOTAS ZEN (HÍBRIDO: LOCAL DE RESPUESTA INSTANTÁNEA + NUBE FIREBASE)
    // ================================================================================
    private var activeNotesCallback: ((List<ZenNote>) -> Unit)? = null

    fun loadLocalNotes(): List<ZenNote> {
        val json = prefs.getString("zen_notes_local_json", null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<ZenNote>>() {}.type
            val notes = gson.fromJson<List<ZenNote>>(json, type) ?: emptyList()
            // V24.1: migrar categorías viejas a la clave canónica al cargar
            notes.map { it.copy(category = normalizeCategory(it.category)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveLocalNotes(notes: List<ZenNote>) {
        try {
            val json = gson.toJson(notes)
            prefs.edit().putString("zen_notes_local_json", json).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private var heartbeatJob: Job? = null

    /**
     * Inicia un bucle periódico de latidos (ping) a Neon cada 15 segundos
     * para que la Extensión de Chrome reconozca la conexión activa VERDE sin desconectarse a los 30s.
     */
    fun startPeriodicHeartbeat(scope: CoroutineScope) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                if (SyncGuard.isNetworkAllowed(appContext) && SyncGuard.isScreenOn(appContext)) {
                    try {
                        pushDeviceHeartbeat()
                    } catch (e: Exception) {
                        android.util.Log.e("ZEN_SYNC", "Error en latido periódico: ${e.message}")
                    }
                }
                delay(60000) // Latido reducido a 60 s (solo Wi-Fi y pantalla encendida)
            }
        }
    }

    fun stopPeriodicHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    /**
     * V24.1 (Bug categorías): normaliza cualquier categoría a la clave CANÓNICA que
     * usan todos los dispositivos: 'general' | 'tarea' | 'idea' | 'reflexion'.
     * Tolera mayúsculas, acentos y etiquetas viejas ("Tarea", "Reflexión", etc.)
     * para que las notas sincronicen correctamente entre Android y la extensión.
     */
    fun normalizeCategory(raw: String): String {
        val key = raw.trim().lowercase()
            .replace("ó", "o")
            .replace("í", "i")
            .replace("é", "e")
            .replace("á", "a")
            .replace("ú", "u")
        return when (key) {
            "", "general" -> "general"
            "tarea" -> "tarea"
            "idea" -> "idea"
            "reflexion" -> "reflexion"
            else -> "general"
        }
    }

    fun addNote(content: String, category: String = "general", title: String = "", image: String = "", onComplete: ((Boolean) -> Unit)? = null) {
        if (content.isBlank()) return
        val noteId = "note_${System.currentTimeMillis()}_${(1000..9999).random()}"
        val newNote = ZenNote(
            id = noteId,
            title = title,
            content = content.trim(),
            image = image,
            category = normalizeCategory(category),
            timestamp = System.currentTimeMillis(),
            deviceSource = "android"
        )

        // 1. Guardado local instantáneo (0.001s)
        val currentLocal = loadLocalNotes().toMutableList()
        currentLocal.removeAll { it.id == noteId }
        currentLocal.add(0, newNote)
        saveLocalNotes(currentLocal)
        activeNotesCallback?.invoke(currentLocal)
        onComplete?.invoke(true)

        // 2. Sincronización en segundo plano con Neon (sin bloquear la UI)
        val data = mapOf(
            "id" to noteId,
            "title" to newNote.title,
            "content" to newNote.content,
            "image" to newNote.image,
            "category" to newNote.category,
            "timestamp" to newNote.timestamp,
            "deviceSource" to newNote.deviceSource
        )
        neonLaunch {
            NeonApi.put("${userBase()}/notes/$noteId", data)
            android.util.Log.d("ZEN_NOTES", "Nota guardada con éxito en Neon: $noteId")
        }
    }

    fun updateNote(noteId: String, title: String, content: String, image: String, category: String) {
        val notes = loadLocalNotes().toMutableList()
        val idx = notes.indexOfFirst { it.id == noteId }
        if (idx >= 0) {
            val updated = notes[idx].copy(
                title = title,
                content = content,
                image = image,
                category = normalizeCategory(category),
                timestamp = System.currentTimeMillis()
            )
            notes[idx] = updated
            saveLocalNotes(notes)
            activeNotesCallback?.invoke(notes)
            val data = mutableMapOf<String, Any>(
                "id" to updated.id,
                "title" to updated.title,
                "content" to updated.content,
                "image" to updated.image,
                "category" to updated.category,
                "timestamp" to updated.timestamp,
                "deviceSource" to updated.deviceSource
            )
            if (updated.plannedDates != null) data["plannedDates"] = updated.plannedDates
            neonLaunch {
                NeonApi.put("${userBase()}/notes/$noteId", data)
                android.util.Log.d("ZEN_NOTES", "Nota actualizada y sincronizada: $noteId")
            }
        }
    }

    /**
     * NOTAS → PLANIFICADOR: registra en la NOTA misma la fecha enviada al
     * planificador (dedupe cruzado entre teléfono y extensión vía Firebase).
     * PATCH quirúrgico: solo escribe plannedDates, no toca el resto.
     */
    fun addPlannedDateToNote(noteId: String, isoDate: String) {
        val notes = loadLocalNotes().toMutableList()
        val idx = notes.indexOfFirst { it.id == noteId }
        if (idx < 0) return
        val note = notes[idx]
        val fechas = (note.plannedDates ?: emptyList()).toMutableList()
        if (!fechas.contains(isoDate)) fechas.add(isoDate)
        val updated = note.copy(plannedDates = fechas)
        notes[idx] = updated
        saveLocalNotes(notes)
        activeNotesCallback?.invoke(notes)
        // Escritura de OBJETO COMPLETO (mismo patrón que addNote): la API de Neon
        // espera el documento completo de la nota.
        neonLaunch {
            NeonApi.put(
                "${userBase()}/notes/$noteId",
                mapOf(
                    "id" to updated.id,
                    "title" to (updated.title ?: ""),
                    "content" to updated.content,
                    "image" to (updated.image ?: ""),
                    "category" to updated.category,
                    "timestamp" to updated.timestamp,
                    "deviceSource" to updated.deviceSource,
                    "plannedDates" to fechas
                )
            )
        }
    }

    fun deleteNote(noteId: String, onComplete: ((Boolean) -> Unit)? = null) {
        // 1. Eliminación local instantánea
        val currentLocal = loadLocalNotes().toMutableList()
        currentLocal.removeAll { it.id == noteId }
        saveLocalNotes(currentLocal)
        activeNotesCallback?.invoke(currentLocal)
        onComplete?.invoke(true)

        // 2. Eliminación en Neon
        neonLaunch {
            NeonApi.delete("${userBase()}/notes/$noteId")
            android.util.Log.d("ZEN_NOTES", "Nota eliminada con éxito en Neon: $noteId")
        }
    }

    fun observeNotes(onNotesUpdated: (List<ZenNote>) -> Unit) {
        activeNotesCallback = onNotesUpdated
        // Emitir inmediatamente las notas locales sin demoras
        val localList = loadLocalNotes()
        onNotesUpdated(localList)

        // Sondeo periódico de /notes (Neon) para combinar notas remotas
        pollEvery("notes", 60000) {
            val obj = NeonApi.get("${userBase()}/notes") ?: return@pollEvery
            val arr = obj.getAsJsonArray("notes") ?: return@pollEvery
            val remoteList = mutableListOf<ZenNote>()
            for (el in arr) {
                if (!el.isJsonObject) continue
                val o = el.asJsonObject
                val id = NeonApi.safeStr(o.get("id"))
                if (id.isEmpty()) continue
                val title = NeonApi.safeStr(o.get("title"))
                val content = NeonApi.safeStr(o.get("content"))
                val image = NeonApi.safeStr(o.get("image"))
                val category = normalizeCategory(NeonApi.safeStr(o.get("category")))
                val timestamp = NeonApi.safeLong(o.get("timestamp"))
                val source = NeonApi.safeStr(o.get("deviceSource"), "android")
                // CRÍTICO para el dedupe Notas→Planificador: leer plannedDates.
                // Sin esto, cada sync amputaba el campo y el chip volvía a aparecer.
                val planned = o.get("plannedDates")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?.mapNotNull { e -> if (e.isJsonPrimitive) e.asString else null } ?: emptyList()
                if (content.isNotEmpty() || title.isNotEmpty() || image.isNotEmpty()) {
                    remoteList.add(ZenNote(
                        id = id, title = title, content = content, image = image,
                        category = category, timestamp = timestamp, deviceSource = source,
                        plannedDates = if (planned.isEmpty()) null else planned
                    ))
                }
            }

            // Remoto es fuente de verdad (borrados en web/PC se propagan); conserva notas recién creadas (<10 s)
            val nowMs = System.currentTimeMillis()
            val finalMap = LinkedHashMap<String, ZenNote>()
            remoteList.forEach { finalMap[it.id] = it }
            loadLocalNotes().forEach { ln -> if (!finalMap.containsKey(ln.id) && ln.deviceSource == "android" && nowMs - ln.timestamp < 10_000L) finalMap[ln.id] = ln }
            val finalList = finalMap.values.sortedByDescending { it.timestamp }
            saveLocalNotes(finalList)
            val list = finalList
            postMain { onNotesUpdated(list) }
        }
    }

    // ============================ V34: DESPERTADOR INTELIGENTE ============================
    // Alarma de sueño DIARIA: el usuario la activa cada noche (la hora de activación es su
    // hora de acostarse) y la app calcula cuándo suena dentro de la ventana configurada.

    private var activeCalendarCallback: ((List<CalendarTask>) -> Unit)? = null
    @Volatile private var lastCalendarWriteJson: String? = null
    @Volatile private var lastCalendarWriteTimestamp: Long = 0L
    @Volatile private var lastCalendarSnapshotJson: String? = null

    fun observeCalendar(callback: (List<CalendarTask>) -> Unit) {
        activeCalendarCallback = callback
        callback(loadLocalCalendar())

        pollEvery("calendar", 60000) {
            val obj = NeonApi.get("${userBase()}/calendar") ?: return@pollEvery
            val arr = obj.getAsJsonArray("tasks") ?: return@pollEvery
            val remoteList = mutableListOf<CalendarTask>()
            for (el in arr) {
                try { remoteList.add(gson.fromJson(el, CalendarTask::class.java)) } catch (_: Exception) {}
            }
            val nowCalMs = System.currentTimeMillis()
            val mergedMap = LinkedHashMap<String, CalendarTask>()
            remoteList.forEach { mergedMap[it.id] = it }
            loadLocalCalendar().forEach { lt -> if (!mergedMap.containsKey(lt.id) && nowCalMs - lt.timestamp < 10_000L) mergedMap[lt.id] = lt }
            val merged = mergedMap.values.toList()
            val mergedJson = gson.toJson(merged)
            saveLocalCalendar(merged)

            val sinceLastWrite = System.currentTimeMillis() - lastCalendarWriteTimestamp
            if (sinceLastWrite < 2000 && mergedJson == lastCalendarSnapshotJson) return@pollEvery

            lastCalendarSnapshotJson = mergedJson
            val list = merged
            postMain { activeCalendarCallback?.invoke(list) }
        }
    }

    private var activePlannerDate: String? = null
    @Volatile private var lastPlannerWriteTimestamp: Long = 0L
    @Volatile private var lastPlannerSnapshotJson: String? = null

    /**
     * Anti-revert: fecha -> JSON del último save LOCAL del teléfono que el
     * servidor todavía no ha confirmado (eco en vuelo). Mientras exista, el poll
     * NO aplica el estado remoto (el GET puede devolver un estado viejo si el PUT
     * está en vuelo o falló), evitando que se "restauren" los cambios del teléfono.
     * Se limpia cuando el servidor devuelve exactamente ese JSON.
     */
    private val plannerPendingEcho = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Marca de tiempo (epoch ms) del último save LOCAL por fecha. Con `updatedAtMs`
     * que devuelve el GET de /planner/<date>, decidimos si el eco pendiente ya se
     * aplicó (o fue superado por una escritura más nueva del PC) o si el servidor
     * todavía devuelve estado viejo (anti-revert).
     */
    private val plannerLocalWriteAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun observePlanner(date: String, callback: (List<PlannerWidget>) -> Unit) {
        cleanupPlannerListener()
        activePlannerDate = date

        // Emitir data local inmediatamente
        val localKey = "planner_local_$date"
        val localJson = prefs.getString(localKey, null)
        val localList = if (localJson != null) {
            try { gson.fromJson<List<PlannerWidget>>(localJson, object : TypeToken<List<PlannerWidget>>() {}.type) ?: emptyList() } catch (e: Exception) { emptyList() }
        } else emptyList()
        callback(localList)

        // Sondeo periódico de /planner/<date> (Neon)
        pollEvery("planner-$date", 30000) {
            val obj = NeonApi.get("${userBase()}/planner/$date") ?: return@pollEvery
            val arr = obj.getAsJsonArray("widgets") ?: return@pollEvery
            val remoteList = mutableListOf<PlannerWidget>()
            for (el in arr) {
                try {
                    val widget: PlannerWidget? = gson.fromJson(el, PlannerWidget::class.java)
                    if (widget != null) remoteList.add(widget)
                } catch (_: Exception) {}
            }
            val remoteJson = gson.toJson(remoteList)

            // ANTI-REVERT: si hay un save LOCAL del teléfono sin confirmar todavía
            // en el servidor (PUT en vuelo o fallido), el GET puede devolver el
            // estado viejo y restaurar cambios. Mientras haya eco pendiente, NO
            // pisamos lo local, salvo que el servidor ya tenga una escritura al
            // menos tan reciente como la nuestra (echo confirmado o una más nueva
            // del PC, que sí debe propagarse).
            val pending = plannerPendingEcho[date]
            if (pending != null) {
                val wroteAt = plannerLocalWriteAt[date] ?: 0L
                val serverAt = obj.get("updatedAtMs")?.let { NeonApi.safeLong(it, 0L) } ?: 0L
                val serverCaughtUp = serverAt > 0L && serverAt >= wroteAt
                if (!serverCaughtUp && remoteJson != pending) return@pollEvery
                plannerPendingEcho.remove(date)
                plannerLocalWriteAt.remove(date)
            }

            // Sin eco pendiente, el servidor es la fuente de verdad (borrados del PC se propagan y no resucitan).
            val merged = remoteList
            val mergedJson = gson.toJson(merged)

            // Snapshot idéntico al último emitido → sin cambios reales, no emitir
            if (mergedJson == lastPlannerSnapshotJson) return@pollEvery

            lastPlannerSnapshotJson = mergedJson
            prefs.edit().putString(localKey, mergedJson).apply()
            val list = merged
            postMain { callback(list) }
        }
    }

    fun cleanupPlannerListener() {
        activePlannerDate?.let { cancelPoll("planner-$it") }
        activePlannerDate = null
    }

    /**
     * Marca un cambio LOCAL del planificador de una fecha ANTES de disparar el
     * PUT (debounced desde la UI). Registra el eco pendiente (anti-revert): hasta
     * que el servidor confirme nuestra escritura, el poll de observePlanner no
     * aplicará el estado remoto, evitando que el teléfono "restaure" lo que el
     * usuario acaba de editar mientras el PUT está en vuelo o falló.
     */
    fun notifyLocalPlannerChange(date: String, widgets: List<PlannerWidget>) {
        val localKey = "planner_local_$date"
        val json = gson.toJson(widgets)
        prefs.edit().putString(localKey, json).apply()
        plannerPendingEcho[date] = json
        plannerLocalWriteAt[date] = System.currentTimeMillis()
        lastPlannerWriteTimestamp = System.currentTimeMillis()
        lastPlannerSnapshotJson = json
    }

    fun savePlannerBlocks(date: String, widgets: List<PlannerWidget>, lockMode: Boolean? = null) {
        val localKey = "planner_local_$date"
        val json = gson.toJson(widgets)
        prefs.edit().putString(localKey, json).apply()
        lastPlannerWriteTimestamp = System.currentTimeMillis()
        plannerPendingEcho[date] = json
        plannerLocalWriteAt[date] = lastPlannerWriteTimestamp
        lastPlannerSnapshotJson = json

        // Sync a Neon. El PUT de /planner/<date> reemplaza el día COMPLETO y lleva
        // un flag lockMode aparte, así que si no nos lo han dado, lo leemos antes
        // para no pisar el modo bloqueo puesto por la extensión.
        neonLaunch {
            var finalLock = lockMode
            if (finalLock == null) {
                val cur = NeonApi.get("${userBase()}/planner/$date")
                finalLock = cur?.get("lockMode")?.let { NeonApi.safeBool(it, false) } ?: false
            }
            val body = mapOf(
                "lockMode" to finalLock!!,
                "widgets" to NeonApi.jsonArray(widgets)
            )
            // Reintento: una conexión cae entre el GET del lockMode y el PUT puede
            // dejar el día sin guardar; el pending echo lo protege de un revert.
            var ok = false
            var attempt = 0
            while (!ok && attempt < 3) {
                attempt++
                val resp = NeonApi.put("${userBase()}/planner/$date", body)
                ok = resp?.get("success")?.let { it.isJsonPrimitive && it.asBoolean } ?: false
                if (!ok) {
                    android.util.Log.e("NEON", "PUT planner $date intento $attempt no confirmado: ${resp?.toString() ?: "respuesta nula"}")
                    if (attempt < 3) delay(1500)
                }
            }
            if (!ok) android.util.Log.e("NEON", "PUT planner $date falló definitivamente tras $attempt intentos")
        }

        // Crear/actualizar CalendarTask para que el calendario muestre puntos azules.
        // El servidor ya crea/borra automáticamente planner_<date> en el PUT de arriba.
        if (widgets.isNotEmpty()) {
            val tasks = loadLocalCalendar().toMutableList()
            val calTaskId = "planner_$date"
            val existing = tasks.indexOfFirst { it.id == calTaskId }
            val widgetTitles = widgets.mapNotNull { it.title.ifBlank { null } }
            val desc = if (widgetTitles.isNotEmpty()) widgetTitles.joinToString(", ") else "Planificador"
            val task = CalendarTask(
                id = calTaskId,
                date = date,
                desc = desc,
                text = "",
                color = "#0366d6",
                priority = "none",
                timestamp = System.currentTimeMillis()
            )
            if (existing >= 0) tasks[existing] = task else tasks.add(task)
            saveLocalCalendar(tasks)
            lastCalendarWriteTimestamp = System.currentTimeMillis()
        } else {
            val tasks = loadLocalCalendar().toMutableList()
            val calTaskId = "planner_$date"
            tasks.removeAll { it.id == calTaskId }
            saveLocalCalendar(tasks)
            lastCalendarWriteTimestamp = System.currentTimeMillis()
        }
    }

    /**
     * NOTAS → PLANIFICADOR: añade un cajón al planificador de una fecha,
     * partiendo del estado local existente para no pisar nada.
     */
    fun addNoteTaskToPlanner(date: String, widget: PlannerWidget) {
        val localKey = "planner_local_$date"
        val current = prefs.getString(localKey, null)?.let {
            try { gson.fromJson<List<PlannerWidget>>(it, object : TypeToken<List<PlannerWidget>>() {}.type) } catch (e: Exception) { null }
        } ?: emptyList()
        savePlannerBlocks(date, current + widget)
    }

    /** Elimina un cajón concreto del planificador de un día (patch, preserva __lockmode__). */
    fun removeWidgetFromPlanner(date: String, widgetId: String) {
        val localKey = "planner_local_$date"
        val current = prefs.getString(localKey, null)?.let {
            try { gson.fromJson<List<PlannerWidget>>(it, object : TypeToken<List<PlannerWidget>>() {}.type) } catch (e: Exception) { null }
        } ?: emptyList()
        savePlannerBlocks(date, current.filterNot { it.id == widgetId })
    }

    /**
     * Verificación de cajones vivos: para cada fecha devuelve el Set de ids de
     * widgets que EXISTEN en el planificador de ese día. Usado por Notas para
     * tachar fechas solo si su cajón sigue existiendo (si lo borras, destacha).
     */
    fun fetchPlannerIdsForDates(dates: List<String>, onResult: (Map<String, Set<String>>) -> Unit) {
        if (dates.isEmpty()) { onResult(emptyMap()); return }
        neonLaunch {
            val result = HashMap<String, Set<String>>()
            val params = dates.joinToString(",") { NeonApi.encode(it) }
            val obj = NeonApi.get("${userBase()}/planner?dates=$params")
            val datesObj = obj?.getAsJsonObject("dates")
            if (datesObj != null) {
                for ((date, payload) in datesObj.entrySet()) {
                    val widgets = payload.asJsonObject.getAsJsonArray("widgets") ?: continue
                    val ids = mutableSetOf<String>()
                    for (el in widgets) {
                        val wid = NeonApi.safeStr(el.asJsonObject.get("id"))
                        if (wid.isNotEmpty()) ids.add(wid)
                    }
                    result[date] = ids
                }
            }
            // Fechas sin respuesta quedan vacías para que el caller no cuelgue
            dates.forEach { if (!result.containsKey(it)) result[it] = emptySet() }
            val out = result
            postMain { onResult(out) }
        }
    }

    /**
     * MODO BLOQUEO POR DÍA: OFF = construcción libre; ON = bloqueos activos.
     * En Neon el flag lock_mode_enabled vive en la tabla planner_days y llega
     * como booleano 'lockMode' en la respuesta de /planner/<date>.
     */
    fun observePlannerLock(date: String, callback: (Boolean) -> Unit) {
        pollEvery("plannerLock-$date", 15000) {
            val obj = NeonApi.get("${userBase()}/planner/$date")
            val locked = obj?.get("lockMode")?.let { NeonApi.safeBool(it, false) } ?: false
            val result = locked
            postMain { callback(result) }
        }
    }

    fun cleanupPlannerLock(date: String) {
        cancelPoll("plannerLock-$date")
    }

    private fun loadLocalCalendar(): List<CalendarTask> {
        val json = prefs.getString("zen_calendar_local_json", null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<CalendarTask>>() {}.type
            gson.fromJson<List<CalendarTask>>(json, type) ?: emptyList()
        } catch (e: Exception) { emptyList() }
    }

    private fun saveLocalCalendar(tasks: List<CalendarTask>) {
        try {
            prefs.edit().putString("zen_calendar_local_json", gson.toJson(tasks)).apply()
        } catch (e: Exception) { e.printStackTrace() }
    }

    /**
     * Crea o actualiza una tarea del calendario (upsert por id) y la publica
     * en Neon (mismo path que observeCalendar lee: /users/<key>/calendar/<id>).
     */
    fun saveCalendarTask(task: CalendarTask) {
        val tasks = loadLocalCalendar().toMutableList()
        val idx = tasks.indexOfFirst { it.id == task.id }
        if (idx >= 0) tasks[idx] = task else tasks.add(task)
        lastCalendarWriteTimestamp = System.currentTimeMillis()
        lastCalendarSnapshotJson = gson.toJson(tasks)
        saveLocalCalendar(tasks)
        activeCalendarCallback?.invoke(tasks)
        neonLaunch {
            NeonApi.put(
                "${userBase()}/calendar/${NeonApi.encode(task.id)}",
                mapOf(
                    "id" to task.id,
                    "date" to task.date,
                    "time" to task.time,
                    "desc" to task.desc,
                    "priority" to task.priority,
                    "text" to task.text,
                    "color" to task.color,
                    "timestamp" to task.timestamp,
                ),
            )
        }
    }

    /** Elimina la tarea localmente y en Neon. */
    fun deleteCalendarTask(taskId: String) {
        val tasks = loadLocalCalendar().filterNot { it.id == taskId }
        lastCalendarWriteTimestamp = System.currentTimeMillis()
        lastCalendarSnapshotJson = gson.toJson(tasks)
        saveLocalCalendar(tasks)
        activeCalendarCallback?.invoke(tasks)
        neonLaunch {
            NeonApi.delete("${userBase()}/calendar/${NeonApi.encode(taskId)}")
        }
    }

    var sleepAlarmWakeHour: Int
        get() = prefs.getInt(KEY_SLEEP_ALARM_WAKE_HOUR, 6)
        set(value) = prefs.edit().putInt(KEY_SLEEP_ALARM_WAKE_HOUR, value.coerceIn(0, 23)).apply()

    var sleepAlarmWakeMinute: Int
        get() = prefs.getInt(KEY_SLEEP_ALARM_WAKE_MINUTE, 0)
        set(value) = prefs.edit().putInt(KEY_SLEEP_ALARM_WAKE_MINUTE, value.coerceIn(0, 59)).apply()

    var sleepAlarmWindowMinutes: Int
        get() = prefs.getInt(KEY_SLEEP_ALARM_WINDOW, SleepAlarmCalculator.DEFAULT_WINDOW_MINUTES)
        set(value) = prefs.edit().putInt(KEY_SLEEP_ALARM_WINDOW, value.coerceIn(5, SleepAlarmCalculator.MAX_WINDOW_MINUTES)).apply()

    val isSleepAlarmActive: Boolean
        get() = prefs.getBoolean(KEY_SLEEP_ALARM_ENABLED, false)

    /** Hora en la que el usuario se acostó (la del momento de activar la alarma). */
    val sleepAlarmBedtimeMs: Long
        get() = prefs.getLong(KEY_SLEEP_ALARM_BEDTIME, 0L)

    /** Hora exacta calculada para que suene la alarma (epoch ms). */
    val sleepAlarmTimeMs: Long
        get() = prefs.getLong(KEY_SLEEP_ALARM_TIME, 0L)

    private val sleepAlarmConfig: SleepAlarmCalculator.Config
        get() = SleepAlarmCalculator.Config(sleepAlarmWakeHour, sleepAlarmWakeMinute, sleepAlarmWindowMinutes)

    /** Activa la alarma para esta noche usando la hora ACTUAL como hora de acostarse. Devuelve la hora de sonido calculada. */
    fun activateSleepAlarm(): Long {
        val bedtime = System.currentTimeMillis()
        prefs.edit()
            .putBoolean(KEY_SLEEP_ALARM_ENABLED, true)
            .putLong(KEY_SLEEP_ALARM_BEDTIME, bedtime)
            .apply()
        val alarmMs = SleepAlarmCalculator.computeAlarmMs(bedtime, sleepAlarmConfig)
        prefs.edit().putLong(KEY_SLEEP_ALARM_TIME, alarmMs).apply()
        scheduleSleepAlarm(alarmMs)
        return alarmMs
    }

    private fun scheduleSleepAlarm(alarmMs: Long) {
        try {
            val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                appContext,
                REQUEST_SLEEP_ALARM,
                Intent(appContext, SleepAlarmReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                // Sin permiso de alarma exacta (Android 12+): se agenda de forma aproximada
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarmMs, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarmMs, pi)
            }
            android.util.Log.d("ZEN_SLEEP", "Alarma inteligente programada: $alarmMs")
        } catch (e: Exception) {
            android.util.Log.e("ZEN_SLEEP", "No se pudo programar la alarma inteligente", e)
        }
    }

    /** Cancela la alarma y la desactiva. */
    fun cancelSleepAlarm() {
        try {
            val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                appContext,
                REQUEST_SLEEP_ALARM,
                Intent(appContext, SleepAlarmReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.cancel(pi)
        } catch (_: Exception) {}
        prefs.edit().putBoolean(KEY_SLEEP_ALARM_ENABLED, false).apply()
    }

    /** Tras un reinicio del teléfono, reprograma la alarma si aún no ha pasado. */
    fun rescheduleSleepAlarmIfNeeded() {
        if (!isSleepAlarmActive) return
        val alarmMs = prefs.getLong(KEY_SLEEP_ALARM_TIME, 0L)
        if (alarmMs > System.currentTimeMillis()) {
            scheduleSleepAlarm(alarmMs)
        } else {
            // Ya pasó esta noche: se desactiva para no sonar fuera de tiempo
            prefs.edit().putBoolean(KEY_SLEEP_ALARM_ENABLED, false).apply()
        }
    }
}

