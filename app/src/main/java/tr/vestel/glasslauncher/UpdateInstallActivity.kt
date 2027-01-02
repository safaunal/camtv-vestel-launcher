package tr.vestel.glasslauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * Transparent singleTop helper Activity for Android TV 11 in-app APK updates.
 *
 * Uses PendingIntent.getActivity() directly to this Activity (onNewIntent) so Android 11
 * delivers PackageInstaller.STATUS_PENDING_USER_ACTION straight into our foreground Activity
 * without BroadcastReceiver Background Activity Launch (BAL) blocks or singleTask HOME-launcher
 * callingPackage stripping.
 */
class UpdateInstallActivity : Activity() {

    private lateinit var updateManager: UpdateManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var installCommitted = false
    private var awaitingPermissionReturn = false

    companion object {
        const val ACTION_SESSION_CALLBACK = "tr.vestel.glasslauncher.ACTION_INSTALL_SESSION_CALLBACK"

        fun start(context: Context) {
            val intent = Intent(context, UpdateInstallActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updateManager = UpdateManager(this)

        if (intent?.action == ACTION_SESSION_CALLBACK) {
            handleSessionCallback(intent)
            return
        }

        proceedWithInstall()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_SESSION_CALLBACK) {
            handleSessionCallback(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        if (awaitingPermissionReturn) {
            awaitingPermissionReturn = false
            if (updateManager.canInstallPackages()) {
                proceedWithInstall()
            } else {
                finish()
            }
        }
    }

    private fun proceedWithInstall() {
        if (!updateManager.hasPendingDownloadedApk()) {
            Toast.makeText(this, "İndirilmiş güncelleme dosyası bulunamadı", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        if (!updateManager.canInstallPackages()) {
            updateManager.setPendingInstall(true)
            awaitingPermissionReturn = true
            Toast.makeText(
                this,
                "OHALOS için 'Bilinmeyen uygulamalara izin ver' ayarını açıp geri dönün",
                Toast.LENGTH_LONG
            ).show()
            updateManager.openInstallPermissionSettings(this)
            return
        }

        if (installCommitted) return
        installCommitted = true
        updateManager.setPendingInstall(false)

        Thread {
            val committed = updateManager.commitPackageInstallerSession(this)
            if (!committed) {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        val fallbackOk = updateManager.launchInstallPackageFallback(this)
                        if (!fallbackOk) {
                            Toast.makeText(
                                this,
                                "Kurulum başlatılamadı; Yükleme İzni Ayarları'nı kontrol edin",
                                Toast.LENGTH_LONG
                            ).show()
                            finish()
                        }
                    }
                }
            }
        }.start()
    }

    private fun handleSessionCallback(cbIntent: Intent) {
        val status = cbIntent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = cbIntent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmIntent = cbIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirmIntent != null) {
                    try {
                        confirmIntent.flags = confirmIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
                        @Suppress("DEPRECATION")
                        startActivityForResult(confirmIntent, UpdateManager.REQ_INSTALL_APK)
                    } catch (_: Throwable) {
                        try {
                            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(confirmIntent)
                        } catch (_: Throwable) {
                            Toast.makeText(this, "Kurulum onay ekranı açılamadı", Toast.LENGTH_LONG).show()
                        }
                        finish()
                    }
                } else {
                    finish()
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(this, "OHALOS başarıyla güncellendi!", Toast.LENGTH_LONG).show()
                finish()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Toast.makeText(this, "Güncelleme iptal edildi", Toast.LENGTH_SHORT).show()
                finish()
            }
            else -> {
                val detail = if (message.isNotBlank()) " ($message)" else ""
                Toast.makeText(this, "Kurulum başarısız$detail", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            UpdateManager.REQ_UNKNOWN_SOURCES -> {
                awaitingPermissionReturn = false
                if (updateManager.canInstallPackages()) {
                    proceedWithInstall()
                } else {
                    finish()
                }
            }
            UpdateManager.REQ_INSTALL_APK -> {
                finish()
            }
        }
    }
}
