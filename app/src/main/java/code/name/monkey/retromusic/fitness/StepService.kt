package code.name.monkey.retromusic.fitness

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.RunActivity

/** Keeps counting today's steps while the app is not on screen. */
class StepService : Service(), SensorEventListener {
    private val store by lazy { RunStore(this) }
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private var listening = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "عداد الخطوات", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
        // Fails if the activity permission was taken away
        val started = runCatching { ServiceCompat.startForeground(this, ID, notification(), type) }
        val counter = sensors.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        if (started.isFailure || counter == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!listening) {
            listening = sensors.registerListener(this, counter, SensorManager.SENSOR_DELAY_NORMAL)
        }
        return START_STICKY
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_run)
        .setContentTitle("خطوات النهارده: " + store.stepsOn(store.day(0)))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0, Intent(this, RunActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
        )
        .addAction(
            0, "إيقاف",
            PendingIntent.getService(
                this, 1, Intent(this, StepService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE
            )
        )
        .build()

    override fun onSensorChanged(event: SensorEvent) {
        store.onCounterReading(event.values[0].toLong())
        manager.notify(ID, notification())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDestroy() {
        sensors.unregisterListener(this)
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "steps"
        const val ID = 4201
        const val ACTION_STOP = "code.name.monkey.retromusic.STOP_STEPS"
    }
}
