package tr.vestel.glasslauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast

/**
 * Receives Android's official PackageInstaller.Session commit callbacks and opens the
 * native Android TV system update confirmation dialog cleanly.
 */
class InstallResultReceiver : BroadcastReceiver() {

    companion object {
        @Volatile
        var onPendingUserAction: ((Intent) -> Boolean)? = null
        @Volatile
        var onInstallFinished: ((Boolean, String) -> Unit)? = null
    }

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmIntent = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirmIntent != null) {
                    val handledByActivity = try {
                        onPendingUserAction?.invoke(confirmIntent) == true
                    } catch (_: Throwable) {
                        false
                    }
                    if (!handledByActivity) {
                        try {
                            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(confirmIntent)
                        } catch (_: Throwable) {
                            Toast.makeText(context, "Kurulum onay ekranı açılamadı", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, "OHALOS başarıyla güncellendi!", Toast.LENGTH_LONG).show()
                onInstallFinished?.invoke(true, "")
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Toast.makeText(context, "Güncelleme iptal edildi", Toast.LENGTH_SHORT).show()
                onInstallFinished?.invoke(false, "aborted")
            }
            else -> {
                val detail = if (message.isNotBlank()) " ($message)" else ""
                Toast.makeText(context, "Kurulum başarısız$detail", Toast.LENGTH_LONG).show()
                onInstallFinished?.invoke(false, message)
            }
        }
    }
}
