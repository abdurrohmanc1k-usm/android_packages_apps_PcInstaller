package org.lineageos.pcinstaller.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.lineageos.pcinstaller.R
import org.lineageos.pcinstaller.core.DiskCatalog
import org.lineageos.pcinstaller.core.DiskInfo
import org.lineageos.pcinstaller.core.FlowState
import org.lineageos.pcinstaller.core.InstallError
import org.lineageos.pcinstaller.core.InstallRules
import org.lineageos.pcinstaller.core.InstallerFlow
import org.lineageos.pcinstaller.core.Partition
import org.lineageos.pcinstaller.core.SourceInfo
import org.lineageos.pcinstaller.core.SpaceOffer
import org.lineageos.pcinstaller.core.SpaceRefusal

private val BLOCKED_ICONS = mapOf(
    InstallError.SOURCE_PARTITION to Icons.Rounded.Usb,
    InstallError.BITLOCKER to Icons.Rounded.Lock,
    InstallError.ENCRYPTED to Icons.Rounded.Lock,
)

/** Disks with something to choose come first, the LineageOS drive and the blocked ones last. */
private fun sortKey(group: DiskGroup, source: SourceInfo): Int = listOf(
    group.hasChoice(source) to 0, group.disk.isSource to 2,
).firstOrNull { it.first }?.second ?: 1

@Composable
fun PartitionsScreen(state: FlowState, busy: Boolean, actions: Actions) {
    val source = state.source!!
    val groups = remember(state.disks, state.partitions) { groupDisks(state.disks, state.partitions) }
    val withPartitions = groups.filter { it.partitions.isNotEmpty() || it.disk.freeSpaces.isNotEmpty() }.sortedBy { sortKey(it, source) }
    val emptyDisks = groups.filter { it.disk.isEmpty }.map { it.disk }
    Page(
        icon = Icons.Rounded.Storage,
        title = stringResource(R.string.partitions_title),
        body = stringResource(R.string.partitions_body),
        onBack = actions.back,
        isBusy = busy,
    ) {
        ErrorNote(state.error)
        EspBanner(state, busy, actions)
        withPartitions.forEach { DiskCard(it, state, busy, actions) }
        emptyDisks.forEach { EmptyDiskCard(it, busy, actions) }
        if (withPartitions.isEmpty() && emptyDisks.isEmpty()) NoDisksCard(busy, actions)
        if (withPartitions.isNotEmpty() || emptyDisks.isNotEmpty()) MissingDiskRow(busy, actions)
        state.diskToFormat?.let { FormatDiskDialog(it, actions) }
        state.spaceToUse?.let { UseSpaceDialog(it, actions) }
    }
}

/** What a partition's bar segment and dot are drawn with. */
@Composable
private fun partitionColor(p: Partition, blocked: InstallError?): Color {
    val colors = MaterialTheme.colorScheme
    return listOf(p.isSource to colors.tertiary, p.isEsp to colors.secondary, (blocked != null) to colors.outline)
        .firstOrNull { it.first }?.second ?: colors.primary
}

@Composable
private fun DiskCard(group: DiskGroup, state: FlowState, busy: Boolean, actions: Actions) {
    val context = LocalContext.current
    val source = state.source!!
    val disk = group.disk
    val blocks = group.partitions.map { InstallRules.blockReason(it, source) }
    val colors = group.partitions.mapIndexed { index, p -> partitionColor(p, blocks[index]) }
    val total = maxOf(disk.size, group.partitions.sumOf { it.size }).coerceAtLeast(1L).toFloat()
    val unallocated = (total - group.partitions.sumOf { it.size }).coerceAtLeast(0f)
    val segments = group.partitions.mapIndexed { index, p -> BarSegment((p.size / total).coerceAtLeast(MIN_SEGMENT), colors[index]) }
    ContentCard(
        title = diskName(disk),
        subtitle = diskSummary(context, disk),
        icon = transportIcon(disk.transport),
        accent = Accent.NEUTRAL.takeIf { disk.isSource } ?: Accent.PRIMARY,
        actions = { if (disk.isSource) TonalLabel(stringResource(R.string.disk_live), Accent.TERTIARY) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SizeBar(segments, height = 16.dp)
            group.partitions.forEachIndexed { index, p ->
                PartitionTile(p, blocks[index], colors[index], enabled = !busy) { actions.choosePartition(p) }
            }
            disk.freeSpaces.forEach { gap -> FreeSpaceTile(InstallerFlow.offerSpace(state, disk, gap), state, enabled = !busy, actions) }
            if (disk.freeSpaces.isEmpty() && unallocated / total > MIN_UNALLOCATED) {
                Hint(stringResource(R.string.disk_unallocated) + " · " + Texts.bytes(context, unallocated.toLong()))
            }
        }
    }
}

/** Partitions thinner than this still get a visible sliver, and a gap this small is not worth a line. */
private const val MIN_SEGMENT = 0.01f
private const val MIN_UNALLOCATED = 0.02f

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PartitionTile(p: Partition, blocked: InstallError?, color: Color, enabled: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val isChoosable = blocked == null
    ActionTile(onClick = onClick, enabled = enabled && isChoosable) {
        Box(Modifier.size(14.dp).clip(CircleShape).background(color))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    p.label.ifEmpty { stringResource(R.string.partition_no_label) },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                TonalLabel("${Texts.fileSystem(context, p.fs)} · ${p.name}", Accent.SECONDARY)
                if (p.isEsp) TonalLabel(stringResource(R.string.partition_esp), Accent.NEUTRAL)
            }
            UsageBar((1f - p.free.toFloat() / p.size.coerceAtLeast(1).toFloat()))
            Hint(stringResource(R.string.partition_free, Texts.bytes(context, p.free), Texts.bytes(context, p.size)))
            PartitionHint(p, blocked)
        }
        if (isChoosable) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        BLOCKED_ICONS[blocked]?.let { Icon(it, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun PartitionHint(p: Partition, blocked: InstallError?) {
    val hint = blocked?.let { Texts.error(it) } ?: R.string.partition_images_only.takeUnless { p.allowsFolders }
    hint?.let {
        Text(
            stringResource(it),
            style = MaterialTheme.typography.bodyMedium,
            color = mapOf(true to MaterialTheme.colorScheme.error, false to MaterialTheme.colorScheme.tertiary).getValue(blocked != null),
        )
    }
}

/** Unpartitioned space (#361): a click asks to make a partition for LineageOS there; too small or a full table says why. */
@Composable
private fun FreeSpaceTile(offer: SpaceOffer, state: FlowState, enabled: Boolean, actions: Actions) {
    val context = LocalContext.current
    val refusal = InstallerFlow.findSpaceRefusal(state, offer)
    val need = Texts.bytes(context, DiskCatalog.findSpaceNeed(state.source, offer.withEsp))
    val hint = refusal?.let { stringResource(SPACE_REFUSALS.getValue(it), need) } ?: stringResource(R.string.space_use)
    ActionTile(onClick = { actions.askUseSpace(offer.disk, offer.gap) }, enabled = enabled && refusal == null) {
        Box(Modifier.size(14.dp).clip(CircleShape).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.space_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Hint(Texts.bytes(context, DiskCatalog.alignedSize(offer.gap)))
            Text(
                hint,
                style = MaterialTheme.typography.bodyMedium,
                color = mapOf(true to MaterialTheme.colorScheme.tertiary, false to MaterialTheme.colorScheme.onSurfaceVariant).getValue(refusal == null),
            )
        }
        if (refusal == null) Icon(Icons.Rounded.AddCircleOutline, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val SPACE_REFUSALS = mapOf(
    SpaceRefusal.GONE to R.string.space_gone,
    SpaceRefusal.TABLE_FULL to R.string.space_table_full,
    SpaceRefusal.TOO_SMALL to R.string.space_too_small,
)

@Composable
private fun UseSpaceDialog(offer: SpaceOffer, actions: Actions) {
    val context = LocalContext.current
    val size = Texts.bytes(context, DiskCatalog.alignedSize(offer.gap) - mapOf(true to DiskCatalog.ESP_BYTES, false to 0L).getValue(offer.withEsp))
    val body = mapOf(true to R.string.space_confirm_body_esp, false to R.string.space_confirm_body).getValue(offer.withEsp)
    AskDialog(
        icon = Icons.Rounded.AddCircleOutline,
        title = stringResource(R.string.space_confirm_title),
        body = stringResource(body, size, diskName(offer.disk)),
        confirmText = stringResource(R.string.space_confirm),
        onConfirm = actions.confirmUseSpace,
        onCancel = actions.cancelUseSpace,
    )
}

/** A disk with nothing on it: offered whole, after a confirmation that names it. */
@Composable
private fun EmptyDiskCard(disk: DiskInfo, busy: Boolean, actions: Actions) {
    val context = LocalContext.current
    ContentCard(
        title = stringResource(R.string.disk_empty_title),
        subtitle = diskName(disk) + " · " + diskSummary(context, disk),
        icon = transportIcon(disk.transport),
        accent = Accent.TERTIARY,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Hint(stringResource(R.string.disk_empty_body))
            FilledTonalButton(onClick = { actions.askFormatDisk(disk) }, enabled = !busy, modifier = Modifier.padding(top = 4.dp)) {
                IconLabel(Icons.Rounded.AddCircleOutline, stringResource(R.string.disk_format))
            }
        }
    }
}

@Composable
private fun FormatDiskDialog(disk: DiskInfo, actions: Actions) {
    val context = LocalContext.current
    val name = diskName(disk)
    DangerDialog(
        icon = Icons.Rounded.DeleteForever,
        title = stringResource(R.string.format_title, name, Texts.bytes(context, disk.size)),
        body = stringResource(R.string.format_body),
        confirmText = stringResource(R.string.format_confirm, name),
        onConfirm = actions.confirmFormatDisk,
        onCancel = actions.cancelFormatDisk,
    )
}

/** Nothing the installer can use: a friendly page, not a blank list. */
@Composable
private fun NoDisksCard(busy: Boolean, actions: Actions) {
    Surface(Modifier.fillMaxWidth(), shape = CARD_SHAPE, color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(painterResource(R.drawable.capybara_installer), null, Modifier.size(140.dp))
            Text(stringResource(R.string.disks_none_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Hint(stringResource(R.string.disks_none_body))
            DiskHelpButtons(busy, actions)
        }
    }
}

/** Under the list: look again, and open Disks when this system has it. */
@Composable
private fun MissingDiskRow(busy: Boolean, actions: Actions) {
    Surface(Modifier.fillMaxWidth(), shape = CARD_SHAPE, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.disks_missing), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            DiskHelpButtons(busy, actions)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiskHelpButtons(busy: Boolean, actions: Actions) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MainButton(stringResource(R.string.disks_refresh), enabled = !busy, icon = Icons.Rounded.Refresh, onClick = actions.start)
        actions.openDisks?.let { SecondaryButton(stringResource(R.string.disks_open), enabled = !busy, icon = Icons.Rounded.Widgets, onClick = it) }
    }
}
