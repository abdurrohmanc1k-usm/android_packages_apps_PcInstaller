package org.lineageos.pcinstaller.core

/**
 * One add-on installed from another app (the first start setup: INSTALL_ADDON, README "Add-ons from other apps"):
 * the list's entry, its download, the same APPLY_PACKAGE as System updates > Add-ons, then a restart.
 */
enum class AddonSetupStage { LOADING, READY, DOWNLOADING, INSTALLING, DONE, FAILED }

data class AddonSetupState(
    val stage: AddonSetupStage = AddonSetupStage.LOADING,
    val addon: CatalogAddon? = null,
    val download: DownloadProgress? = null,
    val step: InstallStep = InstallStep.PREPARE,
    val percent: Int = 0,
    val error: InstallError? = null,
)

/** Where an add-on stands on this install (ADDON_STATUS): laid over the running system, waiting for a restart, or not there. */
enum class AddonPresence(val wire: String) { ACTIVE("active"), PENDING("pending"), ABSENT("absent") }

object AddonSetup {
    /** The error extra of INSTALL_ADDON's RESULT_CANCELED: what the calling page can tell apart. */
    private val RESULT_CODES = mapOf(
        InstallError.NETWORK to "offline",
        InstallError.CATALOG_UNREADABLE to "offline",
        InstallError.DOWNLOAD_FAILED to "offline",
        InstallError.NO_ROOM to "no_room",
        InstallError.DOWNLOAD_NO_ROOM to "no_room",
        InstallError.ADDON_NOT_FOUND to "not_found",
        InstallError.WRONG_FLAVOR to "wrong_flavor",
    )

    fun findResultCode(error: InstallError): String = RESULT_CODES[error] ?: "io"

    /** The list's add-on of that name for this edition; an error when it is missing or made for another edition. */
    fun findAddon(catalog: Catalog, name: String, flavor: String): DaemonResult<CatalogAddon> {
        val addon = catalog.addons.firstOrNull { it.name == name && it.url.isNotEmpty() }
            ?: return DaemonResult.Failed(InstallError.ADDON_NOT_FOUND)
        if (addon.flavors.isNotEmpty() && flavor !in addon.flavors) return DaemonResult.Failed(InstallError.WRONG_FLAVOR)
        return DaemonResult.Ok(addon)
    }

    /** isActive: the running system has the add-on's folder (product/etc/pc-addons/<name>); listed: ADDONS has it. */
    fun findPresence(isActive: Boolean, listed: List<Addon>, name: String): AddonPresence = when {
        isActive -> AddonPresence.ACTIVE
        listed.any { it.name == name } -> AddonPresence.PENDING
        else -> AddonPresence.ABSENT
    }
}
