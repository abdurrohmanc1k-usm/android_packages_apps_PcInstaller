package org.lineageos.pcinstaller

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import java.io.File
import org.lineageos.pcinstaller.core.AddonSetup
import org.lineageos.pcinstaller.core.fold

/**
 * ADDON_STATUS (README, "Add-ons from other apps"): call(AUTHORITY, "status", name) answers whether that add-on is
 * laid over the running system, waits for a restart, or is absent, and the running system's edition. "active" is told
 * by the folder the add-on brings (google-apps has product/etc/pc-addons/google-apps); one without it reads "pending"
 * while it is installed. Only callers
 * that hold MANAGE_ADDONS (platform-signed apps): call() is not covered by the provider's own permissions.
 */
class AddonStatusProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        context!!.enforceCallingOrSelfPermission(PERMISSION, "status of add-ons")
        if (method != METHOD_STATUS) return null
        val name = arg.orEmpty()
        val running = RunningSystem.read()
        val listed = DaemonConnection.withClient { client -> client.addons().fold({ it }, { emptyList() }) }.orEmpty()
        val isActive = name.isNotEmpty() && File(SYSTEM_ADDONS, name).isDirectory
        return Bundle().apply {
            putString(KEY_EDITION, running.flavor)
            putString(KEY_STATE, AddonSetup.findPresence(isActive, listed, name).wire)
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "org.lineageos.pcinstaller.addons"
        const val PERMISSION = "org.lineageos.pcinstaller.permission.MANAGE_ADDONS"
        const val METHOD_STATUS = "status"
        const val KEY_EDITION = "edition"
        const val KEY_STATE = "state"

        /** Each add-on brings product/etc/pc-addons/<name> (addons/make_addon.py), visible once it is laid over the system. */
        private const val SYSTEM_ADDONS = "/system/product/etc/pc-addons"
    }
}
