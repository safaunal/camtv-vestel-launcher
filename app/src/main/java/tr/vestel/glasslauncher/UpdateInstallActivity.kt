package tr.vestel.glasslauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * Transparent standard-launchMode helper Activity for Android TV 11 in-app APK updates.
 *
 * Why a dedicated Activity?
 * MainActivity is a HOME launcher with launchMode="singleTask", which causes Android 11's
 * ActivityStarter to strip callingPackage/resultTo when launching PackageInstaller via
 * startActivityForResult, triggering an infinite "Allow unknown apps" permission loop.
 *
 * Running PackageInstaller.Session (with verified Binder UID + originatingUid) from a
 * standard-mode foreground Activity ensures PackageInstallerActivity receives EXTRA_SESSION_ID
 * with our verified installerPackageName and goes directly to the "Update OHALOS?" prompt.
 */
class UpdateInstallActivity : Activity() {

    private lateinit var updateManager: UpdateManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var installLaunched = false

    companion object {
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

        InstallResultReceiver.onPendingUserAction = { confirmIntent ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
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
                }
            }
            true
        }

        InstallResultReceiver.onInstallFinished = { _, _ ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) finish()
            }
        }

        proceedWithInstall()
    }

    private fun proceedWithInstall() {
        if (!updateManager.hasPendingDownloadedApk()) {
            Toast.makeText(this, "İndirilmiş güncelleme dosyası bulunamadı", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        if (!updateManager.canInstallPackages()) {
            updateManager.setPendingInstall(true)
            Toast.makeText(
                this,
                "OHALOS için 'Bilinmeyen uygulamalara izin ver' ayarını açıp geri dönün",
                Toast.LENGTH_LONG
            ).show()
            updateManager.openInstallPermissionSettings(this)
            return
        }

        if (installLaunched) return
        installLaunched = true
        updateManager.setPendingInstall(false)

        Thread {
            val committed = updateManager.commitPackageInstallerSession()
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

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            UpdateManager.REQ_UNKNOWN_SOURCES -> {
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

    override fun onDestroy() {
        InstallResultReceiver.onPendingUserAction = null
        InstallResultReceiver.onInstallFinished = null
        super.onDestroy()
    }
}
