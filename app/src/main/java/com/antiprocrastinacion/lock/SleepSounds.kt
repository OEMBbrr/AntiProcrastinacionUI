package com.antiprocrastinacion.lock

/**
 * V35: Catálogo de sonidos del Despertador inteligente.
 *
 * IMPORTANTE (especificación del usuario): la alarma debe despertar SIN disparar el
 * sistema de alerta del cerebro (evitar cortisol). Por eso SOLO se ofrecen sonidos
 * ambientales de inmersión (olas, pájaros, viento, lluvia, ruido blanco/marrón) que
 * suben muy lentamente. Nada de timbres/beeps de alarma: esos activan los mismos
 * sistemas que usaban nuestros antepasados para saltar ante un peligro.
 *
 * Los recursos viven en res/raw y el usuario elige cuál usar desde la pantalla de
 * Ciclo de Sueño (sonido + volumen máximo + amplificador).
 */
object SleepSounds {

    data class Sound(
        val key: String,
        val name: String,
        val desc: String,
        val resId: Int
    )

    val all: List<Sound> = listOf(
        Sound("sleep_waves", "Olas suaves", "Sonido del mar, relajante, sube muy lentamente", R.raw.sleep_waves),
        Sound("pajaritos_amanecer", "Pájaros al amanecer", "Ambiente natural de la mañana", R.raw.pajaritos_amanecer),
        Sound("ruido_marron", "Ruido marrón", "Grave profundo de inmersión, muy relajante", R.raw.ruido_marron),
        Sound("viento", "Viento", "Soplo suave y constante, grave y envolvente", R.raw.viento),
        Sound("lluvia", "Lluvia suave", "Lluvia ligera de fondo, ambiente tranquilo", R.raw.lluvia),
        Sound("ruido_blanco", "Ruido blanco", "Manto sonoro neutro y continuo", R.raw.ruido_blanco)
    )

    fun find(key: String): Sound = all.firstOrNull { it.key == key } ?: all.first()
}
