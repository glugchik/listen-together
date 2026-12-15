package io.github.glugchik.listentogether.player

import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.util.Log
import io.github.glugchik.listentogether.BuildConfig
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/** Готовые настройки эквалайзера: усиление (дБ) на частотах 60, 230, 910, 3600, 14000 Гц. */
enum class EqPreset(val title: String, val db: List<Float>) {
    FLAT("Обычный", listOf(0f, 0f, 0f, 0f, 0f)),
    BASS("Басы", listOf(6f, 4f, 0f, 0f, 1f)),
    VOCAL("Голос", listOf(-2f, 0f, 3f, 3.5f, 1f)),
    ROCK("Рок", listOf(4.5f, 2f, -1f, 2.5f, 4f)),
    ELECTRONIC("Электроника", listOf(5f, 2.5f, 0f, 2f, 4.5f)),
    HIPHOP("Хип-хоп", listOf(5.5f, 3.5f, 0f, 1f, 2f)),
    ACOUSTIC("Акустика", listOf(3f, 1.5f, 1f, 2f, 2.5f)),
    TREBLE("Высокие", listOf(0f, 0f, 0f, 3f, 5.5f)),
    CUSTOM("Свой", listOf(0f, 0f, 0f, 0f, 0f)),
}

/** Настройки звука. Хранятся на телефоне; в комнате у каждого — свои (на других не влияют). */
@Serializable
data class SoundSettings(
    val enabled: Boolean = false,
    val preset: String = EqPreset.FLAT.name,
    /** Свои полосы (дБ) на тех же 5 частотах — для «Свой». */
    val custom: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    /** Усиление басов, 0…100 %. */
    val bass: Int = 0,
    /** Выравнивать громкость: тихие места чуть громче, громкие — без «перегруза». */
    val normalize: Boolean = false,
) {
    val presetValue get() = EqPreset.entries.firstOrNull { it.name == preset } ?: EqPreset.FLAT
    val bandsDb: List<Float> get() = if (presetValue == EqPreset.CUSTOM) custom else presetValue.db

    fun sanitized() = copy(
        preset = presetValue.name,
        custom = (custom + List(5) { 0f }).take(5).map { it.coerceIn(-MAX_DB, MAX_DB) },
        bass = bass.coerceIn(0, 100),
    )

    companion object {
        const val MAX_DB = 12f
        val FREQS_HZ = listOf(60, 230, 910, 3600, 14000)
    }
}

/**
 * Эквалайзер, басы и выравнивание громкости — встроенные эффекты Android на звук нашего плеера
 * (на другие приложения не влияют). Если на телефоне эффект не поддерживается — просто пропускаем его.
 */
class AudioEffects {
    private var sessionId = 0
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var dynamics: DynamicsProcessing? = null
    private var loudness: LoudnessEnhancer? = null
    private var settings = SoundSettings()

    /** Сколько полос у эквалайзера этого телефона (для подсказки). */
    var deviceBands: Int = 0
        private set

    fun attach(audioSessionId: Int) {
        if (audioSessionId == sessionId || audioSessionId == 0) return
        release()
        sessionId = audioSessionId
        apply(settings)
    }

    fun apply(new: SoundSettings) {
        settings = new.sanitized()
        if (sessionId == 0) return
        val s = settings
        // Эквалайзер
        if (s.enabled) {
            val e = eq ?: safe("eq") { Equalizer(0, sessionId) }?.also { eq = it }
            e?.let { setBands(it, s.bandsDb) }
            e?.let { safe("eq on") { it.enabled = true } }
        } else eq?.let { safe("eq off") { it.enabled = false } }
        // Басы
        if (s.enabled && s.bass > 0) {
            val b = bass ?: safe("bass") { BassBoost(0, sessionId) }?.also { bass = it }
            b?.let { safe("bass set") { if (it.strengthSupported) it.setStrength((s.bass * 10).toShort()); it.enabled = true } }
        } else bass?.let { safe("bass off") { it.enabled = false } }
        // Выравнивание громкости: компрессор + ограничитель (Android 9+), иначе — лёгкое усиление тихого.
        if (s.enabled && s.normalize) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val d = dynamics ?: safe("dyn") { buildDynamics(sessionId) }?.also { dynamics = it }
                d?.let { safe("dyn on") { it.enabled = true } }
            } else {
                val l = loudness ?: safe("loud") { LoudnessEnhancer(sessionId) }?.also { loudness = it }
                l?.let { safe("loud on") { it.setTargetGain(300); it.enabled = true } }
            }
        } else {
            dynamics?.let { safe("dyn off") { it.enabled = false } }
            loudness?.let { safe("loud off") { it.enabled = false } }
        }
    }

    fun release() {
        listOf(eq, bass, dynamics, loudness).forEach { fx -> fx?.let { safe("release") { it.release() } } }
        eq = null; bass = null; dynamics = null; loudness = null
        sessionId = 0
    }

    private fun setBands(e: Equalizer, db: List<Float>) {
        val n = e.numberOfBands.toInt()
        deviceBands = n
        val range = e.bandLevelRange // миллибелы, обычно -1500…1500
        for (i in 0 until n) {
            val centerHz = e.getCenterFreq(i.toShort()) / 1000f
            val gainDb = interpolate(centerHz, db)
            val mb = (gainDb * 100).roundToInt().coerceIn(range[0].toInt(), range[1].toInt())
            safe("band") { e.setBandLevel(i.toShort(), mb.toShort()) }
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private fun buildDynamics(session: Int): DynamicsProcessing {
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            false, 0, true, 1, false, 0, true,
        ).build()
        val dp = DynamicsProcessing(0, session, config)
        // Мягкий компрессор: громкое приглушаем, общий уровень чуть поднимаем.
        val comp = DynamicsProcessing.MbcBand(true, 20_000f, 3f, 80f, 3f, -24f, 3f, -90f, 1f, 0f, 4f)
        val limiter = DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -2f, 0f)
        for (ch in 0 until 2) {
            dp.setMbcBandByChannelIndex(ch, 0, comp)
            dp.setLimiterByChannelIndex(ch, limiter)
        }
        return dp
    }

    private inline fun <T> safe(what: String, block: () -> T): T? = try {
        block()
    } catch (e: Throwable) {
        if (BuildConfig.DEBUG) Log.w("AudioEffects", "$what failed", e)
        null
    }

    companion object {
        /** Усиление на частоте [hz] по 5 точкам (плавно, по логарифму частоты). */
        fun interpolate(hz: Float, db: List<Float>): Float {
            val f = SoundSettings.FREQS_HZ
            if (hz <= f.first()) return db[0]
            if (hz >= f.last()) return db.last()
            val i = f.indexOfLast { it <= hz }
            val x0 = ln(f[i].toFloat()); val x1 = ln(f[i + 1].toFloat())
            val t = (ln(hz) - x0) / (x1 - x0)
            return db[i] + (db[i + 1] - db[i]) * t
        }

        fun isFlat(s: SoundSettings) = s.bandsDb.all { abs(it) < 0.01f } && s.bass == 0 && !s.normalize
    }
}
