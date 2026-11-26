package app.tvcal.android

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * The little success sound (and a tap of haptics) the first time a setting reaches its target: Red gain on
 * the line, Green's saturation in the zone. Each setting chimes once per TV, format and step while the app
 * is open; overshooting and coming back doesn't chime again. It needs two on-target readings in a row, so
 * a single noisy reading passing through the zone doesn't set it off.
 */
object Chime {
    /** Settings › Sounds. On unless turned off. */
    const val enabledKey = "feedback.sounds"

    private val fired = HashSet<String>()
    private val streak = HashMap<String, Int>()
    private var pool: SoundPool? = null
    private var sound = 0
    private var app: Context? = null

    fun init(context: Context) {
        app = context.applicationContext
    }

    var enabled: Boolean
        get() = app?.getSharedPreferences("tvcal", Context.MODE_PRIVATE)?.getBoolean(enabledKey, true) ?: true
        set(value) {
            app?.getSharedPreferences("tvcal", Context.MODE_PRIVATE)?.edit()?.putBoolean(enabledKey, value)?.apply()
        }

    /** Call with every new reading of a setting. `key` names the setting, e.g. "<tv>|sdr|gain|R". */
    fun observe(key: String?, ok: Boolean) {
        key ?: return
        if (!ok) {
            streak[key] = 0
            return
        }
        val n = (streak[key] ?: 0) + 1
        streak[key] = n
        if (n < 2 || key in fired) return
        fired.add(key)
        play()
    }

    fun play() {
        val context = app ?: return
        if (!enabled) return
        runCatching {
            @Suppress("DEPRECATION")
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (Build.VERSION.SDK_INT >= 29) vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
            else vibrator?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        if (pool == null) {
            // A notification-style sound: it follows the ring volume and stays quiet when the phone is on silent.
            val p = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
            p.setOnLoadCompleteListener { sp, id, status -> if (status == 0) sp.play(id, 0.7f, 0.7f, 1, 0, 1f) }
            sound = p.load(context, R.raw.success, 1)
            pool = p
        } else {
            pool?.play(sound, 0.7f, 0.7f, 1, 0, 1f)
        }
    }
}
