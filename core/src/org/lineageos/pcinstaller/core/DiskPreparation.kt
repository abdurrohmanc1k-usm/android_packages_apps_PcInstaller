package org.lineageos.pcinstaller.core

/**
 * Formatting an empty disk and adding a boot partition, both through pc-disksd. The installer checks the disk
 * itself right before it writes (pc-disksd's own protected-disk check is the second line); pc-installd checks the
 * target again on INSTALL.
 */
class DiskPreparation(private val disks: DisksClient, private val installer: InstallerClient) {

    /** The disk cards: pc-disksd's disks with pc-installd's partitions (where the live drive is marked). */
    fun findDisks(source: SourceInfo?): DaemonResult<List<DiskInfo>> =
        disks.list().andThen { snapshot -> installer.partitions().map { DiskCatalog.build(snapshot, it, DiskCatalog.findMinDiskSize(source)) } }

    /**
     * GPT, a 512 MiB boot partition and the rest as an ext4 partition labeled "lineage". onProgress gets 0..100.
     * Returns the name of the new ext4 partition. A disk that is not empty now (read again here) is never touched.
     */
    fun formatDisk(disk: String, source: SourceInfo?, onProgress: (Int) -> Unit): DaemonResult<String> =
        findDisks(source).andThen { cards -> requireFormattable(cards, disk) }.andThen { writeLayout(disk, onProgress) }

    private fun requireFormattable(cards: List<DiskInfo>, disk: String): DaemonResult<Unit> {
        val card = cards.firstOrNull { it.name == disk } ?: return DaemonResult.Failed(InstallError.UNKNOWN_PARTITION)
        val error = FORMAT_REFUSALS.firstOrNull { (isRefused, _) -> isRefused(card) }?.second
        return error?.let { DaemonResult.Failed(it) } ?: DaemonResult.Ok(Unit)
    }

    private fun writeLayout(disk: String, onProgress: (Int) -> Unit): DaemonResult<String> {
        onProgress(0)
        return disks.newTable(disk, "gpt").mapFailure(FORMAT_FAILED)
            .andThen { writeEsp(disk, onProgress) }
            .andThen { createSystem(disk, onProgress) }
            .also { if (it is DaemonResult.Ok) onProgress(100) }
    }

    private fun writeEsp(disk: String, onProgress: (Int) -> Unit): DaemonResult<String> =
        disks.list().mapFailure(FORMAT_FAILED).andThen { snapshot ->
            val gap = DiskCatalog.findEspGap(snapshot.gaps, disk) ?: return@andThen DaemonResult.Failed(InstallError.FORMAT_DISK_FAILED)
            addEsp(disk, "gpt", gap, FORMAT_FAILED) { onProgress(WRITE_ESP_FROM + (it.share * WRITE_ESP_SPAN).toInt()) }
        }

    /** 512 MiB (the whole gap when smaller) formatted as FAT32 and typed as the EFI system partition. */
    private fun addEsp(disk: String, table: String, gap: FreeGap, fallback: InstallError, onStep: (DiskStep) -> Unit): DaemonResult<String> {
        val size = minOf(DiskCatalog.ESP_BYTES, DiskCatalog.alignedSize(gap))
        return disks.createPartition(disk, DiskCatalog.alignedStart(gap), size, "vfat", ESP_LABEL, onStep)
            .mapFailure(fallback).andThen { part -> markAsEsp(part, table, fallback) }
    }

    private fun createSystem(disk: String, onProgress: (Int) -> Unit): DaemonResult<String> =
        disks.list().mapFailure(FORMAT_FAILED).andThen { snapshot ->
            val gap = DiskCatalog.findBiggestGap(snapshot.gaps, disk) ?: return@andThen DaemonResult.Failed(InstallError.FORMAT_DISK_FAILED)
            createSystemIn(disk, gap, FORMAT_FAILED, onProgress)
        }

    /**
     * A boot partition for the disk of [partition] (GPT or MBR, no ESP): 512 MiB (or the whole gap when smaller) in the
     * free gap nearest the start of the disk, never by shrinking or moving a partition. ESP_NO_SPACE when no gap fits
     * or an MBR table has no free primary entry.
     */
    fun createEsp(partition: Partition, onProgress: (Int) -> Unit): DaemonResult<Unit> {
        onProgress(0)
        return disks.list().mapFailure(ESP_FAILED).andThen { snapshot -> requireEspRoom(snapshot, partition.disk) }
            .andThen { (table, gap) -> addEsp(partition.disk, table, gap, ESP_FAILED) { onProgress((it.share * ESP_SPAN).toInt()) } }
            .map { onProgress(100) }
    }

    private fun requireEspRoom(snapshot: DisksSnapshot, disk: String): DaemonResult<Pair<String, FreeGap>> {
        val row = snapshot.disks.firstOrNull { it.name == disk }
        val hasEsp = snapshot.parts.any { it.disk == disk && it.isEsp }
        val table = row?.table.orEmpty()
        val gap = DiskCatalog.findEspGap(snapshot.gaps, disk).takeIf { DiskCatalog.findFreeSlots(table, snapshot.parts, disk) > 0 }
        return when {
            row == null || table !in ESP_TYPES || hasEsp -> DaemonResult.Failed(InstallError.ESP_FAILED)
            else -> gap?.let { DaemonResult.Ok(table to it) } ?: DaemonResult.Failed(InstallError.ESP_NO_SPACE)
        }
    }

    /** A boot partition that could not be typed is deleted again, so the gap is free as it was. */
    private fun markAsEsp(part: String, table: String, fallback: InstallError): DaemonResult<String> =
        disks.setPartitionType(part, ESP_TYPES.getValue(table)).map { part }.also {
            if (it is DaemonResult.Failed) disks.deletePartition(part)
        }.mapFailure(fallback)

    /**
     * A partition for LineageOS in the free space the person clicked (#361): ext4 labeled "lineage" over the whole
     * space, after a boot partition at its start when [SpaceOffer.withEsp]. The disk is read again first; space that
     * changed, a full table or the live drive are refused and nothing is written. Returns the new partition's name.
     */
    fun createSystemPartition(offer: SpaceOffer, source: SourceInfo?, onProgress: (Int) -> Unit): DaemonResult<String> {
        onProgress(0)
        return findDisks(source).mapFailure(PARTITION_FAILED).andThen { cards -> requireSpace(cards, offer, source) }
            .andThen { (card, gap) -> addEspFirst(card, gap, offer.withEsp, onProgress) }
            .andThen { gap -> createSystemIn(offer.disk.name, gap, PARTITION_FAILED, onProgress) }
            .also { if (it is DaemonResult.Ok) onProgress(100) }
    }

    private fun requireSpace(cards: List<DiskInfo>, offer: SpaceOffer, source: SourceInfo?): DaemonResult<Pair<DiskInfo, FreeGap>> {
        val card = cards.firstOrNull { it.name == offer.disk.name && !it.isSource }
        val gap = card?.freeSpaces?.firstOrNull { it.start == offer.gap.start && it.size >= offer.gap.size }
        val slots = if (offer.withEsp) 2 else 1
        return when {
            card == null || gap == null || card.freeSlots < slots || (offer.withEsp && card.table !in ESP_TYPES) ->
                DaemonResult.Failed(PARTITION_FAILED)
            DiskCatalog.alignedSize(gap) < DiskCatalog.findSpaceNeed(source, offer.withEsp) -> DaemonResult.Failed(InstallError.NO_SPACE)
            else -> DaemonResult.Ok(card to gap)
        }
    }

    /** The boot partition takes the start of the space; what is left of it (read again) goes to the system. */
    private fun addEspFirst(card: DiskInfo, gap: FreeGap, withEsp: Boolean, onProgress: (Int) -> Unit): DaemonResult<FreeGap> {
        if (!withEsp) return DaemonResult.Ok(gap)
        return addEsp(card.name, card.table, gap, PARTITION_FAILED) { onProgress((it.share * WRITE_ESP_SPAN).toInt()) }
            .andThen { disks.list().mapFailure(PARTITION_FAILED) }
            .andThen { snapshot -> findRest(snapshot.gaps, gap)?.let { DaemonResult.Ok(it) } ?: DaemonResult.Failed(PARTITION_FAILED) }
    }

    private fun findRest(gaps: List<FreeGap>, gap: FreeGap): FreeGap? =
        gaps.filter { it.disk == gap.disk && !it.isExtended && it.start >= gap.start && it.start < gap.start + gap.size }
            .maxByOrNull { DiskCatalog.alignedSize(it) }

    /** The whole gap, aligned, as ext4 labeled "lineage". */
    private fun createSystemIn(disk: String, gap: FreeGap, fallback: InstallError, onProgress: (Int) -> Unit): DaemonResult<String> =
        disks.createPartition(disk, DiskCatalog.alignedStart(gap), DiskCatalog.alignedSize(gap), "ext4", SYSTEM_LABEL) {
            onProgress(WRITE_SYSTEM_FROM + (it.share * WRITE_SYSTEM_SPAN).toInt())
        }.mapFailure(fallback)

    private companion object {
        const val ESP_LABEL = "ESP"
        const val SYSTEM_LABEL = "lineage"
        /** The EFI system partition's type in each table pc-disksd writes (EDIT_PART type=). */
        val ESP_TYPES = mapOf("gpt" to "C12A7328-F81F-11D2-BA4B-00A0C93EC93B", "mbr" to "0xef")
        const val ESP_SPAN = 90
        const val WRITE_ESP_FROM = 10
        const val WRITE_ESP_SPAN = 35
        const val WRITE_SYSTEM_FROM = 50
        const val WRITE_SYSTEM_SPAN = 45
        val FORMAT_FAILED = InstallError.FORMAT_DISK_FAILED
        val ESP_FAILED = InstallError.ESP_FAILED
        val PARTITION_FAILED = InstallError.PARTITION_FAILED

        /** In this order: the live drive and anything busy first, then a disk that has something on it. */
        val FORMAT_REFUSALS: List<Pair<(DiskInfo) -> Boolean, InstallError>> = listOf(
            { d: DiskInfo -> d.isSource } to InstallError.DISK_BUSY,
            { d: DiskInfo -> !d.isEmpty } to InstallError.DISK_NOT_EMPTY,
        )
    }
}

private inline fun <T, R> DaemonResult<T>.andThen(next: (T) -> DaemonResult<R>): DaemonResult<R> = when (this) {
    is DaemonResult.Ok -> next(value)
    is DaemonResult.Failed -> this
}

private inline fun <T, R> DaemonResult<T>.map(transform: (T) -> R): DaemonResult<R> = when (this) {
    is DaemonResult.Ok -> DaemonResult.Ok(transform(value))
    is DaemonResult.Failed -> this
}

/** A refusal the disk service gave that has no meaning of its own here becomes [fallback]; busy and unreachable stay. */
private fun <T> DaemonResult<T>.mapFailure(fallback: InstallError): DaemonResult<T> = when {
    this is DaemonResult.Failed && error in KEPT_ERRORS -> this
    this is DaemonResult.Failed && error == InstallError.NO_SPACE && fallback == InstallError.ESP_FAILED -> DaemonResult.Failed(InstallError.ESP_NO_SPACE)
    this is DaemonResult.Failed -> DaemonResult.Failed(fallback)
    else -> this
}

private val KEPT_ERRORS = setOf(InstallError.DISK_BUSY, InstallError.DAEMON_UNREACHABLE)
