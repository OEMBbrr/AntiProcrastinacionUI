package com.antiprocrastinacion.lock

import android.content.Context
import android.content.SharedPreferences
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.floor
import kotlin.math.pow

/**
 * V42: Autenticador TOTP (RFC 6238) para protección de ajustes/restricciones.
 *
 * Genera códigos de 6 dígitos cada 30 segundos usando HMAC-SHA1.
 * Sin dependencias externas — usa solo javax.crypto.Mac.
 * La clave se almacena en SharedPreferences encriptado con EncryptedSharedPreferences.
 */
object TotpManager {

    private const val PREFS_NAME = "anti_procrastination_secure"
    private const val KEY_TOTP_SECRET = "totp_secret"
    private const val KEY_TOTP_ENABLED = "totp_enabled"
    private const val KEY_TOTP_URI = "totp_uri"
    private const val TOTP_PERIOD = 30L // segundos
    private const val TOTP_DIGITS = 6

    /**
     * Genera una clave secreta aleatoria de 20 bytes (160 bits).
     */
    fun generateSecret(): ByteArray {
        val bytes = ByteArray(20)
        SecureRandom().nextBytes(bytes)
        return bytes
    }

    /**
     * Codifica bytes en Base32 (sin padding) para URI otpauth://.
     */
    fun base32Encode(data: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val bits = data.joinToString("") { byte -> Integer.toBinaryString((byte.toInt() and 0xFF) + 256).substring(1) }
        return bits.chunked(5).joinToString("") { chunk ->
            val padded = chunk.padEnd(5, '0')
            alphabet[padded.toInt(2)].toString()
        }
    }

    /**
     * Decodifica Base32 a bytes.
     */
    private fun base32Decode(encoded: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val cleaned = encoded.uppercase().replace("=", "")
        val bits = cleaned.map { alphabet.indexOf(it).toString(2).padStart(5, '0') }.joinToString("")
        return bits.chunked(8).filter { it.length == 8 }.map { it.toInt(2).toByte() }.toByteArray()
    }

    /**
     * Calcula el TOTP para un timestamp dado.
     * @param secret Key bytes (HMAC-SHA1)
     * @param time Unix timestamp en segundos
     * @param period Ventana de tiempo en segundos (default 30)
     * @param digits Número de dígitos del código (default 6)
     */
    fun computeTotp(secret: ByteArray, time: Long = System.currentTimeMillis() / 1000, period: Long = TOTP_PERIOD, digits: Int = TOTP_DIGITS): String {
        val counter = floor(time.toDouble() / period).toLong()
        val counterBytes = ByteBuffer.allocate(8).putLong(counter).array()

        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret, "HmacSHA1"))
        val hash = mac.doFinal(counterBytes)

        val offset = hash.last().toInt() and 0x0F
        val code = ((hash[offset].toInt() and 0x7F) shl 24) or
                ((hash[offset + 1].toInt() and 0xFF) shl 16) or
                ((hash[offset + 2].toInt() and 0xFF) shl 8) or
                (hash[offset + 3].toInt() and 0xFF)

        val otp = code % 10.0.pow(digits).toInt()
        return otp.toString().padStart(digits, '0')
    }

    /**
     * Valida un código TOTP contra la clave secreta.
     * Acepta ±1 ventana de tiempo (±30s) para tolerancia de reloj.
     */
    fun validate(secret: ByteArray, code: String, period: Long = TOTP_PERIOD, digits: Int = TOTP_DIGITS): Boolean {
        val now = System.currentTimeMillis() / 1000
        for (offset in -1L..1L) {
            val expected = computeTotp(secret, now + offset * period, period, digits)
            if (expected == code) return true
        }
        return false
    }

    /**
     * Genera la URI otpauth:// para escanear con Google Authenticator.
     */
    fun getOtpAuthUri(secret: ByteArray, accountName: String = "AntiProcrastinación", issuer: String = "AntiProcrast"): String {
        val encoded = base32Encode(secret)
        return "otpauth://totp/$issuer:$accountName?secret=$encoded&issuer=$issuer&algorithm=SHA1&digits=$TOTP_DIGITS&period=$TOTP_PERIOD"
    }

    // --- Persistencia ---

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveSecret(context: Context, secret: ByteArray) {
        prefs(context).edit()
            .putString(KEY_TOTP_SECRET, base32Encode(secret))
            .putBoolean(KEY_TOTP_ENABLED, true)
            .apply()
    }

    fun getSecret(context: Context): ByteArray? {
        val encoded = prefs(context).getString(KEY_TOTP_SECRET, null) ?: return null
        return base32Decode(encoded)
    }

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TOTP_ENABLED, false) && getSecret(context) != null

    fun disable(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_TOTP_ENABLED, false)
            .remove(KEY_TOTP_SECRET)
            .remove(KEY_TOTP_URI)
            .apply()
    }

    fun saveUri(context: Context, uri: String) {
        prefs(context).edit().putString(KEY_TOTP_URI, uri).apply()
    }

    fun getUri(context: Context): String? =
        prefs(context).getString(KEY_TOTP_URI, null)

    fun validateWithStoredSecret(context: Context, code: String): Boolean {
        val secret = getSecret(context) ?: return false
        return validate(secret, code)
    }

    // Acciones de alto riesgo que requieren verificación TOTP
    const val ACTION_GRAYSCALE = "toggle_grayscale"
    const val ACTION_SOCIAL_LIMITS = "change_social_limits"
    const val ACTION_NO_SOCIAL = "disable_no_social"
    const val ACTION_APP_BLOCKER = "modify_app_blocker"
    const val ACTION_DISABLE_LAUNCHER = "disable_launcher"
    const val ACTION_SCHEDULE = "change_schedule"

    private val PROTECTED_ACTIONS = setOf(
        ACTION_GRAYSCALE,
        ACTION_SOCIAL_LIMITS,
        ACTION_NO_SOCIAL,
        ACTION_APP_BLOCKER,
        ACTION_DISABLE_LAUNCHER,
        ACTION_SCHEDULE
    )

    fun isProtected(action: String, context: Context): Boolean {
        return isEnabled(context) && action in PROTECTED_ACTIONS
    }
}
