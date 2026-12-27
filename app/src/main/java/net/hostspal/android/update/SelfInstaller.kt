package net.hostspal.android.update

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import net.hostspal.android.BuildConfig
import net.hostspal.android.vpn.Protection
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Installs new versions of HostsPal, and nothing else: another package or signing key is refused.
 * From Android 12 on this works without a dialog; if Android asks, [InstallResultReceiver] shows it.
 */
internal object SelfInstaller {
    private const val MAX_BYTES = 50L * 1024 * 1024

    /** HostsPal may install apps. */
    fun allowed(context: Context): Boolean =
        BuildConfig.UPDATE_CHECK && runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    /** Android's "Install unknown apps" page for HostsPal. */
    fun openPermission(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** Returns the checked APK; throws if anything is off. */
    fun download(context: Context, m: UpdateManifest): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "HostsPal-${m.versionCode}.apk")
        val conn = URL(m.apkUrl).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "HostsPal-Android/${BuildConfig.VERSION_NAME}")
        try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            val sha = conn.inputStream.use { input -> file.outputStream().use { copyAndHash(input, it, MAX_BYTES) } }
            check(sha == m.sha256) { "SHA-256 does not match" }
            verify(context, file, m)
            return file
        } catch (e: Exception) {
            file.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    /** Copies [input] to [out] and returns the SHA-256; throws above [max] bytes. */
    fun copyAndHash(input: InputStream, out: OutputStream, max: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            check(total <= max) { "APK larger than ${max / 1024 / 1024} MB" }
            digest.update(buf, 0, n)
            out.write(buf, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Same package, announced version, same signing key. */
    @Suppress("DEPRECATION")
    private fun verify(context: Context, apk: File, m: UpdateManifest) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0
        val archive = checkNotNull(pm.getPackageArchiveInfo(apk.path, flags)) { "Not a valid APK" }
        check(archive.packageName == context.packageName) { "Wrong package ${archive.packageName}" }
        val code = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        check(code == m.versionCode.toLong()) { "APK has version $code, expected ${m.versionCode}" }
        // Below Android 9, Android checks the key on install
        if (Build.VERSION.SDK_INT >= 28) {
            fun certs(si: SigningInfo?) = when {
                si == null -> emptyArray()
                si.hasMultipleSigners() -> si.apkContentsSigners
                else -> si.signingCertificateHistory
            }.map { it.toCharsString() }.toSet()

            val own = certs(pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo)
            check(own.isNotEmpty() && certs(archive.signingInfo).any { it in own }) { "APK is signed with a different key" }
        }
    }

    /** Hands [apk] to Android, which then restarts the app. */
    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }   // left over from an earlier try

        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        if (Build.VERSION.SDK_INT >= 33) params.setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // The VPN stops during the update; BootReceiver switches it on again
                setRestart(context, Protection.state.value.running)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val result = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
                session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
            }
        } catch (e: Exception) {
            setRestart(context, false)
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    fun setRestart(context: Context, on: Boolean) {
        context.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putBoolean(AppUpdater.PREF_RESTART, on).apply()
    }
}

/** Result of the installation; registered in the web version only. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // In the background Android drops the dialog, so show a notification
                val shown = inForeground() && runCatching { context.startActivity(confirm) }.isSuccess
                AppUpdater.waitingForUser(context, if (shown) null else confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> Unit   // the new version is running already
            else -> {
                SelfInstaller.setRestart(context, false)
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
                Log.w("HostsPal", "update not installed: $message")
                AppUpdater.installFailed(message, cancelled = status == PackageInstaller.STATUS_FAILURE_ABORTED)
            }
        }
    }

    /** The app itself is on screen; the VPN service alone does not count. */
    private fun inForeground(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}
