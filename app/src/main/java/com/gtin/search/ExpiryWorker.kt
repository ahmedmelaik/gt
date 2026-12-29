package com.gtin.search

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * بيشيّك مرة كل يوم (حتى لو التطبيق مقفول) على الأصناف اللي اتمسحت،
 * وبيبعت إشعار للي فاضلها 3 شهور أو أقل على الانتهاء.
 * التذكير الإضافي (لو مفعّل): قبل شهر، ويوم الانتهاء.
 */
class ExpiryWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    override fun doWork(): Result {
        check(applicationContext)
        return Result.success()
    }

    companion object {
        const val CHANNEL = "expiry"
        private const val PREFS = "gtin"

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<ExpiryWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("expiry-daily", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun runNow(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "expiry-now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ExpiryWorker>().build()
            )
        }

        private fun daysLeft(exp: String): Int? {
            if (exp.length != 6 || !exp.all { it.isDigit() }) return null
            val y = 2000 + exp.substring(0, 2).toInt()
            val m = exp.substring(2, 4).toInt()
            var d = exp.substring(4, 6).toInt()
            val c = Calendar.getInstance().apply { clear(); set(y, m - 1, 1) }
            if (d == 0) d = c.getActualMaximum(Calendar.DAY_OF_MONTH)
            c.set(Calendar.DAY_OF_MONTH, d)
            val today = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            return ((c.timeInMillis - today.timeInMillis) / 86_400_000L).toInt()
        }

        private fun fmt(exp: String): String {
            val d = exp.substring(4, 6).let { if (it == "00") "" else "$it-" }
            return d + exp.substring(2, 4) + "-20" + exp.substring(0, 2)
        }

        fun check(ctx: Context) {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!p.getBoolean("notifOn", false)) return
            val extra = p.getBoolean("notifExtra", true)
            val list = try { JSONArray(p.getString("expiry", "[]")) } catch (e: Exception) { JSONArray() }
            val done = p.getStringSet("notified", emptySet())!!.toMutableSet()
            val lines = mutableListOf<String>()
            var expired = 0
            for (i in 0 until list.length()) {
                val o = list.getJSONObject(i)
                val exp = o.optString("exp")
                val left = daysLeft(exp) ?: continue
                val stage = when {
                    left < 0 -> if (extra) "0" else "90"
                    left <= 30 -> if (extra) "30" else "90"
                    left <= 90 -> "90"
                    else -> continue
                }
                val key = o.optString("g") + "|" + o.optString("bn") + "|" + exp + "|" + stage
                if (key in done) continue
                done += key
                if (left < 0) expired++
                val when_ = when {
                    left < 0 -> "منتهي"
                    left == 0 -> "بينتهي النهارده"
                    left < 31 -> "باقي $left يوم"
                    else -> "باقي ${left / 30} شهور"
                }
                lines += "${o.optString("name")} — ${fmt(exp)} ($when_)"
            }
            p.edit().putStringSet("notified", done).apply()
            if (lines.isEmpty()) return
            notify(ctx, lines, expired)
        }

        /** إشعار فوري (للجرد): أول ما تمسح علبة Expire */
        fun notifyNow(ctx: Context, title: String, text: String) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            ensureChannel(ctx)
            val open = Intent(ctx, MainActivity::class.java).apply {
                putExtra("open", "hist")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(ctx, 8, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_notif)
                .setColor(0xFFE0475F.toInt())
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            try { NotificationManagerCompat.from(ctx).notify((System.currentTimeMillis() % 100000).toInt() + 2000, n) } catch (_: SecurityException) {}
        }

        private fun ensureChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "انتهاء الأصناف", NotificationManager.IMPORTANCE_HIGH).apply {
                        description = "تنبيه قبل انتهاء الأصناف اللي اتمسحت"
                    }
                )
            }
        }

        private fun notify(ctx: Context, lines: List<String>, expired: Int) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "انتهاء الأصناف", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "تنبيه قبل انتهاء الأصناف اللي اتمسحت"
                    }
                )
            }
            val open = Intent(ctx, MainActivity::class.java).apply {
                putExtra("open", "hist")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(ctx, 7, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val title = if (lines.size == 1) "صنف قرّب ينتهي" else "${lines.size} أصناف قرّبت تنتهي"
            val style = NotificationCompat.InboxStyle().also { s -> lines.take(7).forEach { s.addLine(it) } }
            if (lines.size > 7) style.setSummaryText("و${lines.size - 7} كمان")
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_notif)
                .setColor(0xFFF6C94C.toInt())
                .setContentTitle(if (expired > 0) "$title · $expired منتهي" else title)
                .setContentText(lines.first())
                .setStyle(style)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            try { NotificationManagerCompat.from(ctx).notify(1001, n) } catch (_: SecurityException) {}
        }
    }
}
