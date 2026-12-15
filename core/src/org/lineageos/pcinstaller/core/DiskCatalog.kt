package org.lineageos.pcinstaller.core

/** Builds the disk cards from pc-disksd's LIST and pc-installd's partitions. Pure: no daemon calls. */
object DiskCatalog {
    const val MIB = 1L shl 20
    const val ESP_BYTES = 512 * MIB
    /** The smallest boot partition worth creating (FAT32 wants this much). */
    const val ESP_MIN_BYTES = 260 * MIB
    private const val DEFAULT_MIN_DISK = 8L * InstallRules.GIB
    /** Free space smaller than this is not offered for a new partition. */
    const val MIN_FREE_SPACE = 1L * InstallRules.GIB
    /** The tables a partition can be added to: GPT has room for 128 entries, MBR for four primary ones. */
    private val TABLE_SLOTS = mapOf("gpt" to 128, "mbr" to 4)
    private const val MBR_LAST_PRIMARY = 4

    private val TRANSPORTS = setOf("nvme", "sata", "usb", "mmc", "virtio")
    private val NO_FILE_SYSTEM = setOf("", "unknown")

    /** How big a disk must be to take an install: the boot partition, the system, the smallest data and the margin. */
    fun findMinDiskSize(source: SourceInfo?): Long = ESP_BYTES + findMinSystemSize(source)

    /** How big a new partition for LineageOS must be: the system, the smallest data and the margin. */
    fun findMinSystemSize(source: SourceInfo?): Long =
        source?.let { it.copyBytes + InstallRules.MIN_DATA + InstallRules.MARGIN } ?: (DEFAULT_MIN_DISK - ESP_BYTES)

    /** What a new partition in free space needs: the system's minimum, and the boot partition when one is made first. */
    fun findSpaceNeed(source: SourceInfo?, withEsp: Boolean): Long = findMinSystemSize(source) + if (withEsp) ESP_BYTES else 0L

    /** Partitions the table can still take: MBR counts its primary entries (an extended one too), GPT is never full here. */
    fun findFreeSlots(table: String, parts: List<DiskPartRow>, disk: String): Int {
        val used = parts.count { it.disk == disk && it.number in 1..MBR_LAST_PRIMARY }
        return ((TABLE_SLOTS[table] ?: 0) - used).coerceAtLeast(0)
    }

    /** Free space of the disk a new primary partition can go into, in disk order; none when the table is full. */
    fun findFreeSpaces(gaps: List<FreeGap>, disk: String, freeSlots: Int): List<FreeGap> =
        gaps.filter { it.disk == disk && !it.isExtended && alignedSize(it) >= MIN_FREE_SPACE && freeSlots > 0 }
            .sortedBy { it.start }

    fun build(snapshot: DisksSnapshot, partitions: List<Partition>, minSize: Long): List<DiskInfo> =
        snapshot.disks.filter(::isListed).map { toInfo(it, snapshot, partitions, minSize) }

    /** Optical drives, loop devices and empty card readers are not disks the person can pick. */
    private fun isListed(d: DiskRow): Boolean = !d.isOptical && !d.isLoop && d.hasMedia && d.size > 0

    private fun toInfo(d: DiskRow, snapshot: DisksSnapshot, installed: List<Partition>, minSize: Long): DiskInfo {
        val own = snapshot.parts.filter { it.disk == d.name }
        val numbered = own.filter { it.number > 0 }
        val isSource = installed.any { it.disk == d.name && it.isSource }
        val hasWholeFs = own.any { it.number == 0 && it.fs !in NO_FILE_SYSTEM }
        val isEmpty = !isSource && !d.isReadOnly && !d.holdsInstall && !hasWholeFs && numbered.isEmpty() && d.size >= minSize
        val freeSlots = findFreeSlots(d.table, snapshot.parts, d.name).takeUnless { isSource || d.isReadOnly || isEmpty } ?: 0
        return DiskInfo(
            name = d.name, model = d.model, size = d.size, transport = findTransport(d.transport),
            isRemovable = d.isRemovable || d.transport == "usb", isSource = isSource, table = d.table.ifEmpty { "none" },
            partitionCount = numbered.size, hasEsp = numbered.any { it.isEsp } || installed.any { it.disk == d.name && it.isEsp },
            isEmpty = isEmpty, freeSpaces = findFreeSpaces(snapshot.gaps, d.name, freeSlots), freeSlots = freeSlots,
        )
    }

    private fun findTransport(wire: String): String = when {
        wire in TRANSPORTS -> wire
        wire == "scsi" -> "sata"
        else -> "other"
    }

    /** The gap for a new boot partition: primary only, at least [ESP_MIN_BYTES] once aligned, the one nearest the start of the disk. */
    fun findEspGap(gaps: List<FreeGap>, disk: String): FreeGap? =
        gaps.filter { it.disk == disk && !it.isExtended && alignedSize(it) >= ESP_MIN_BYTES }.minByOrNull { it.start }

    /** The gap's start on a whole MiB, and its size down to a whole MiB from there. */
    fun alignedStart(g: FreeGap): Long = (g.start + MIB - 1) / MIB * MIB

    fun alignedSize(g: FreeGap): Long = ((g.start + g.size - alignedStart(g)) / MIB * MIB).coerceAtLeast(0)

    /** The biggest primary gap of the disk, aligned: what is left for the system partition. */
    fun findBiggestGap(gaps: List<FreeGap>, disk: String): FreeGap? =
        gaps.filter { it.disk == disk && !it.isExtended && alignedSize(it) > 0 }.maxByOrNull { alignedSize(it) }
}
