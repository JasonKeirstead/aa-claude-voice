package ai.langguard.claudeauto.media

import ai.langguard.claudeauto.R
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import android.util.Log
import java.security.MessageDigest

/**
 * Who may use the media tile. Without this check any app could connect to Claude Voice's media
 * session and use its "Display over other apps" permission to start screens.
 *
 * Trusted: Claude Voice itself, the system, preinstalled apps (Android Auto and the Google app on
 * most phones), and the car hosts in R.array.trusted_car_hosts verified by their signing certificate.
 */
class TrustedCallers(context: Context) {
    private val pm = context.packageManager
    private val myUid = Process.myUid()
    private val hosts: Map<String, Set<String>> = context.resources.getStringArray(R.array.trusted_car_hosts)
        .mapNotNull { entry ->
            val parts = entry.split(',').map { it.trim() }
            if (parts.size == 2) parts[1] to normalize(parts[0]) else null
        }
        .groupBy({ it.first }, { it.second })
        .mapValues { it.value.toSet() }
    private val cache = HashMap<Pair<String, Int>, Boolean>()

    fun isTrusted(packageName: String?, uid: Int): Boolean {
        if (uid == myUid || uid == Process.SYSTEM_UID) return true
        if (packageName.isNullOrEmpty()) return false
        return synchronized(cache) { cache.getOrPut(packageName to uid) { check(packageName, uid) } }
    }

    private fun check(packageName: String, uid: Int): Boolean {
        // The name comes from the caller: make sure it really is that uid's package.
        if (pm.getPackagesForUid(uid)?.contains(packageName) != true) return false
        val info = try {
            pm.getApplicationInfo(packageName, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            return false
        }
        if (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) return true
        val allowed = hosts[packageName] ?: return false
        return signingDigests(packageName).any { it in allowed }
    }

    private fun signingDigests(packageName: String): List<String> = try {
        val signing = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
        val signers = when {
            signing == null -> emptyArray()
            signing.hasMultipleSigners() -> signing.apkContentsSigners
            else -> signing.signingCertificateHistory
        }
        signers.orEmpty().map { normalize(sha256(it.toByteArray())) }
    } catch (e: PackageManager.NameNotFoundException) {
        Log.w(TAG, "Can't read the signature of $packageName", e)
        emptyList()
    }

    private companion object {
        const val TAG = "TrustedCallers"

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        fun normalize(digest: String) = digest.replace(":", "").lowercase()
    }
}
