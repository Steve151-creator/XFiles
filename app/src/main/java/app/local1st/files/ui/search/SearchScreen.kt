package app.local1st.files.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import package app.local1st.files.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.local1st.files.R
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.search.Resume
import app.local1st.files.core.search.SearchEvent
import app.local1st.files.core.search.SearchHit
import app.local1st.files.core.search.SearchOutcome
import app.local1st.files.core.search.SearchScope
import app.local1st.files.core.util.Format
import app.local1st.files.di.Graph
import app.local1st.files.ui.browser.EntryIcon
import app.local1st.files.ui.components.TooltipIconButton
import app.local1st.files.ui.dialogs.searchHitLocation
import app.local1st.files.ui.main.MainViewModel
import app.local1st.files.ui.navigationBarsStable
import app.local1st.files.ui.topBarsStable
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DEBOUNCE_MS = 400L
private const val MIN_QUERY_LENGTH = 2

private enum class SearchPhase { IDLE, SEARCHING, PAUSED, DONE }

/** What the destination picker was opened for. */
private enum class PendingAction { COPY, MOVE }

/** Full-screen recursive filename search destination. */
@OptIn(
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class,
    FlowPreview::class,
)
@Composable
fun SearchScreen(
    vm: MainViewModel,
    root: XEntry,
    onBack: () -> Unit,
) {
    val r = root
    val close = onBack
    val searchFailed = stringResource(R.string.search_failed)

    // Navigation 3 retains saveable entry state while another destination is on top.
    var query by rememberSaveable { mutableStateOf("") }
    // Every volume instead of the folder search was opened from.
    var allStorage by rememberSaveable { mutableStateOf(false) }
    // Chosen at a pause. Later queries on this screen then run to the end as well.
    var toTheEnd by rememberSaveable { mutableStateOf(false) }
    val results = remember { mutableStateListOf<SearchHit>() }
    var phase by remember { mutableStateOf(SearchPhase.IDLE) }
    var examined by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf<SearchEvent.Paused?>(null) }
    var outcome by remember { mutableStateOf<SearchOutcome?>(null) }
    var stopped by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Cancels the running search. Null while none runs.
    var stop by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Hits ticked for copy, move, delete or share. Kept here rather than in PaneController:
    // a search hit is not in either pane's tree, so the pane's selection cannot address it.
    val selectedIds = remember { mutableStateListOf<String>() }
    var pendingAction by remember { mutableStateOf<PendingAction?>(null) }

    LaunchedEffect(r.id) {
        combine(
            // Typing waits for a pause; a scope change searches again at once.
            snapshotFlow { query.trim() }.debounce(DEBOUNCE_MS),
            snapshotFlow { allStorage },
        ) { q, all -> q to all }
            .collectLatest { (q, all) ->
                results.clear()
                // A new query drops the old hits; their ticks must go with them.
                selectedIds.clear()
                examined = 0
                paused = null
                outcome = null
                stopped = false
                error = null
                if (q.length < MIN_QUERY_LENGTH) {
                    phase = SearchPhase.IDLE
                    return@collectLatest
                }
                phase = SearchPhase.SEARCHING
                coroutineScope {
                    val job = launch {
                        try {
                            val scope = if (all) SearchScope.AllStorage else SearchScope.Subtree(r)
                            Graph.searchEngine.search(scope, q, toTheEnd)
                                .collect { event ->
                                    when (event) {
                                        is SearchEvent.Hits -> results.addAll(event.hits)
                                        is SearchEvent.Progress -> examined = event.examined
                                        is SearchEvent.Paused -> {
                                            examined = event.examined
                                            paused = event
                                            phase = SearchPhase.PAUSED
                                        }
                                        is SearchEvent.Finished -> {
                                            examined = event.examined
                                            outcome = event.outcome
                                            phase = SearchPhase.DONE
                                        }
                                    }
                                }
                        } catch (e: IOException) {
                            error = e.message ?: searchFailed
                            phase = SearchPhase.DONE
                        }
                    }
                    stop = {
                        job.cancel()
                        paused = null
                        stopped = true
                        phase = SearchPhase.DONE
                    }
                    try {
                        job.join()
                    } finally {
                        stop = null
                    }
                }
            }
    }
    val resume = { choice: Resume ->
        if (choice == Resume.TO_THE_END) toTheEnd = true
        paused?.resume(choice)
        paused = null
        phase = SearchPhase.SEARCHING
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    val keyboard = LocalSoftwareKeyboardController.current
    val binName = stringResource(R.string.recycle_bin)
    val volumeRoots = Graph.roots.mountedVolumes.collectAsState().value.map { it.path }

    val bottomSafe = WindowInsets.ime.union(WindowInsets.navigationBarsStable)

    // Rebuilt from [results] so a tick can never outlive the hit it belonged to.
    val selectedEntries = results.filter { it.entry.id in selectedIds }.map { it.entry }
    val selecting = selectedEntries.isNotEmpty()

    // Back leaves selection before it leaves search.
    BackHandler(enabled = selecting) { selectedIds.clear() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            Column(Modifier.windowInsetsPadding(WindowInsets.topBarsStable)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .focusRequester(focusRequester),
                    // singleLine covers only the query; a long hint would still wrap and grow the field.
                    placeholder = {
                        Text(
                            stringResource(R.string.search_files_hint),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        TooltipIconButton(
                            stringResource(R.string.close_search),
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            onClick = close,
                        )
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            TooltipIconButton(
                                stringResource(R.string.clear_query),
                                Icons.Outlined.Close,
                                onClick = { query = "" },
                            )
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                )

                ScopeChips(
                    folderName = r.name,
                    allStorage = allStorage,
                    onAllStorageChange = { allStorage = it },
                )
                if (allStorage) {
                    Text(
                        stringResource(R.string.search_all_storage_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                when (phase) {
                    SearchPhase.SEARCHING -> Row(
                        modifier = Modifier.padding(start = 24.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LoadingIndicator(Modifier.size(24.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            when {
                                examined > 0 -> stringResource(
                                    R.string.search_progress,
                                    Format.count(examined),
                                    Format.count(results.size),
                                )
                                results.isEmpty() -> stringResource(R.string.searching)
                                else -> stringResource(R.string.found_so_far, results.size)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { stop?.invoke() }) {
                            Text(stringResource(R.string.search_stop))
                        }
                    }
                    SearchPhase.PAUSED -> Column(
                        Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    ) {
                        Text(
                            stringResource(
                                R.string.search_paused,
                                Format.count(examined),
                                Format.count(results.size),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Spacer(Modifier.height(8.dp))
                        // Wraps where a translation makes the pair wider than the screen.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(onClick = { resume(Resume.NEXT_ROUND) }) {
                                Text(stringResource(R.string.search_keep_going))
                            }
                            OutlinedButton(onClick = { resume(Resume.TO_THE_END) }) {
                                Text(stringResource(R.string.search_to_the_end))
                            }
                        }
                    }
                    SearchPhase.DONE -> Text(
                        when {
                            error != null -> error.orEmpty()
                            stopped -> stringResource(
                                R.string.search_stopped,
                                Format.count(results.size),
                            )
                            outcome == SearchOutcome.TOO_MANY_HITS -> stringResource(
                                R.string.search_too_many,
                                Format.count(results.size),
                            )
                            results.size == 1 -> stringResource(R.string.one_result)
                            else -> stringResource(R.string.results, results.size)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (error != null) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                    SearchPhase.IDLE -> {}
                }
            }

            if (results.isEmpty()) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .windowInsetsPadding(bottomSafe),
                    contentAlignment = Alignment.Center,
                ) {
                    when (phase) {
                        SearchPhase.IDLE -> Text(
                            stringResource(R.string.search_minimum_length, MIN_QUERY_LENGTH),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        SearchPhase.SEARCHING -> LoadingIndicator()
                        // The bar above says how far it got and offers the way on.
                        SearchPhase.PAUSED -> {}
                        // A stopped search did not look everywhere, so "no results" is not known.
                        SearchPhase.DONE -> if (error == null && !stopped) {
                            Text(
                                stringResource(R.string.no_results_for, query.trim()),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(
                        // The selection bar carries the bottom inset while it is up.
                        bottom = if (selecting) 0.dp
                        else bottomSafe.asPaddingValues().calculateBottomPadding(),
                    ),
                ) {
                    items(results, key = { it.entry.id }) { hit ->
                        val entry = hit.entry
                        SearchHitRow(
                            hit = hit,
                            volumeRoots = volumeRoots,
                            binName = binName,
                            selectionMode = selecting,
                            selected = entry.id in selectedIds,
                            onClick = {
                                if (selecting) {
                                    if (!selectedIds.remove(entry.id)) selectedIds.add(entry.id)
                                } else {
                                    vm.revealSearchHit(entry.id)
                                }
                            },
                            onLongClick = {
                                if (!selectedIds.remove(entry.id)) selectedIds.add(entry.id)
                            },
                            onToggleSelect = {
                                if (!selectedIds.remove(entry.id)) selectedIds.add(entry.id)
                            },
                        )
                    }
                }
            }

            if (selecting) {
                SelectionBar(
                    count = selectedEntries.size,
                    bottomInset = bottomSafe.asPaddingValues().calculateBottomPadding(),
                    onSelectAll = {
                        if (selectedIds.size == results.size) {
                            selectedIds.clear()
                        } else {
                            selectedIds.clear()
                            results.forEach { selectedIds.add(it.entry.id) }
                        }
                    },
                    onClear = { selectedIds.clear() },
                    onCopy = { pendingAction = PendingAction.COPY },
                    onMove = { pendingAction = PendingAction.MOVE },
                    onDelete = {
                        val doomed = selectedEntries
                        selectedIds.clear()
                        vm.requestDelete(doomed)
                    },
                    onShare = { vm.shareSelection(selectedEntries) },
                )
            }
        }
    }

    val action = pendingAction
    if (action != null) {
        val move = action == PendingAction.MOVE
        DestinationPickerDialog(
            sources = selectedEntries,
            move = move,
            onDismiss = { pendingAction = null },
            onPick = { dest ->
                val sources = selectedEntries
                pendingAction = null
                selectedIds.clear()
                vm.copyToFolder(sources, dest, move)
            },
        )
    }
}

/** Where to search: the folder search was opened from, or every volume. */
@Composable
private fun ScopeChips(
    folderName: String,
    allStorage: Boolean,
    onAllStorageChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = !allStorage,
            onClick = { onAllStorageChange(false) },
            label = { Text(folderName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = {
                Icon(
                    Icons.Outlined.Folder,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            },
            // A long folder name shrinks this chip, never the other one.
            modifier = Modifier.weight(1f, fill = false),
        )
        FilterChip(
            selected = allStorage,
            onClick = { onAllStorageChange(true) },
            label = { Text(stringResource(R.string.search_all_storage), maxLines = 1) },
            leadingIcon = {
                Icon(
                    Icons.Outlined.Storage,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            },
        )
    }
}

/** Count, select-all and the four actions, over the bottom of the list. */
@Composable
private fun SelectionBar(
    count: Int,
    bottomInset: Dp,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(bottom = bottomInset)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.search_selected_count, count),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onSelectAll) {
                    Text(stringResource(R.string.search_select_all))
                }
                IconButton(onClick = onClear) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.search_clear_selection),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                BarAction(stringResource(R.string.search_action_copy), Icons.Outlined.ContentCopy, onCopy)
                BarAction(stringResource(R.string.search_action_move), Icons.Outlined.DriveFileMove, onMove)
                BarAction(stringResource(R.string.search_action_delete), Icons.Outlined.Delete, onDelete)
                BarAction(stringResource(R.string.search_action_share), Icons.Outlined.Share, onShare)
            }
        }
    }
}

@Composable
private fun BarAction(label: String, icon: ImageVector, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SearchHitRow(
    hit: SearchHit,
    volumeRoots: List<String>,
    binName: String,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSelect: () -> Unit,
) {
    val entry = hit.entry
    val background = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(
                start = 16.dp,
                end = if (selectionMode) 0.dp else 16.dp,
                top = 10.dp,
                bottom = 10.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EntryIcon(
            entry,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                searchHitLocation(hit.parentId, volumeRoots, binName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            val size = Format.bytes(entry.size)
            if (size.isNotEmpty()) {
                Text(size, style = MaterialTheme.typography.labelSmall)
            }
            val date = Format.dateTime(entry.mtime)
            if (date.isNotEmpty()) {
                Text(
                    date,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selectionMode) {
            // As in the browser's rows, the mark is the target and the row stays tappable.
            Box(
                Modifier
                    .size(48.dp)
                    .clickable(
                        interactionSource = null,
                        indication = ripple(bounded = false, radius = 20.dp),
                        role = Role.Button,
                        onClick = onToggleSelect,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = stringResource(
                        if (selected) R.string.deselect else R.string.select,
                    ),
                    tint = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/**
 * A folder's subfolders, for the destination picker. Null when the folder cannot be read.
 */
private suspend fun listChildFolders(dir: XEntry): List<XEntry>? = withContext(Dispatchers.IO) {
    runCatching {
        Graph.fsRegistry.forEntry(dir).list(dir)
            .filter { it.isDir }
            .sortedBy { it.name.lowercase() }
    }.getOrNull()
}

/** Browse to the folder a copy or move should land in. Neither pane is involved. */
@Composable
private fun DestinationPickerDialog(
    sources: List<XEntry>,
    move: Boolean,
    onDismiss: () -> Unit,
    onPick: (XEntry) -> Unit,
) {
    val volumes = Graph.roots.mountedVolumes.collectAsState().value
    // Descent from a volume root. Empty means the volume list itself.
    val path = remember { mutableStateListOf<XEntry>() }
    val current = path.lastOrNull()
    var children by remember { mutableStateOf<List<XEntry>?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(current?.id) {
        children = null
        failed = false
        val dir = current ?: return@LaunchedEffect
        val loaded = listChildFolders(dir)
        failed = loaded == null
        children = loaded ?: emptyList()
    }

    // A folder cannot be copied into itself or anything under it.
    val blocked = current != null && sources.any { src ->
        src.isDir && (current.path == src.path ||
            current.path.startsWith(src.path.trimEnd('/') + "/"))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.85f),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            if (path.isEmpty()) onDismiss() else path.removeAt(path.lastIndex)
                        },
                    ) {
                        Icon(
                            if (path.isEmpty()) Icons.Outlined.Close
                            else Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(
                                if (path.isEmpty()) R.string.search_cancel else R.string.search_up,
                            ),
                        )
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp),
                    ) {
                        Text(
                            stringResource(
                                if (move) R.string.search_move_to else R.string.search_copy_to,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            current?.name ?: stringResource(R.string.search_choose_folder),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                HorizontalDivider()
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    val listed = children
                    when {
                        current == null -> LazyColumn(Modifier.fillMaxSize()) {
                            items(volumes, key = { it.id }) { vol ->
                                PickerRow(vol.name, Icons.Outlined.Storage, true) { path.add(vol) }
                            }
                        }
                        failed -> CenterNote(stringResource(R.string.search_list_failed))
                        listed == null -> Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) { LoadingIndicator() }
                        listed.isEmpty() -> CenterNote(stringResource(R.string.search_no_subfolders))
                        else -> LazyColumn(Modifier.fillMaxSize()) {
                            items(listed, key = { it.id }) { child ->
                                PickerRow(child.name, Icons.Outlined.Folder, false) {
                                    path.add(child)
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.search_cancel))
                    }
                    Spacer(Modifier.weight(1f))
                    FilledTonalButton(
                        enabled = current != null && !blocked && children != null,
                        onClick = { current?.let(onPick) },
                    ) {
                        Text(
                            stringResource(
                                if (move) R.string.search_move_here else R.string.search_copy_here,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(
    name: String,
    icon: ImageVector,
    isVolume: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (isVolume) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CenterNote(text: String) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.search.Resume
import app.local1st.files.core.search.SearchEvent
import app.local1st.files.core.search.SearchHit
import app.local1st.files.core.search.SearchOutcome
import app.local1st.files.core.search.SearchScope
import app.local1st.files.core.util.Format
import app.local1st.files.di.Graph
import app.local1st.files.ui.browser.EntryIcon
import app.local1st.files.ui.components.TooltipIconButton
import app.local1st.files.ui.dialogs.searchHitLocation
import app.local1st.files.ui.main.MainViewModel
import app.local1st.files.ui.navigationBarsStable
import app.local1st.files.ui.topBarsStable
import java.io.IOException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

private const val DEBOUNCE_MS = 400L
private const val MIN_QUERY_LENGTH = 2

private enum class SearchPhase { IDLE, SEARCHING, PAUSED, DONE }

/** Full-screen recursive filename search destination. */
@OptIn(
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class,
    FlowPreview::class,
)
@Composable
fun SearchScreen(
    vm: MainViewModel,
    root: XEntry,
    onBack: () -> Unit,
) {
    val r = root
    val close = onBack
    val searchFailed = stringResource(R.string.search_failed)

    // Navigation 3 retains saveable entry state while another destination is on top.
    var query by rememberSaveable { mutableStateOf("") }
    // Every volume instead of the folder search was opened from.
    var allStorage by rememberSaveable { mutableStateOf(false) }
    // Chosen at a pause. Later queries on this screen then run to the end as well.
    var toTheEnd by rememberSaveable { mutableStateOf(false) }
    val results = remember { mutableStateListOf<SearchHit>() }
    var phase by remember { mutableStateOf(SearchPhase.IDLE) }
    var examined by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf<SearchEvent.Paused?>(null) }
    var outcome by remember { mutableStateOf<SearchOutcome?>(null) }
    var stopped by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Cancels the running search. Null while none runs.
    var stop by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(r.id) {
        combine(
            // Typing waits for a pause; a scope change searches again at once.
            snapshotFlow { query.trim() }.debounce(DEBOUNCE_MS),
            snapshotFlow { allStorage },
        ) { q, all -> q to all }
            .collectLatest { (q, all) ->
                results.clear()
                examined = 0
                paused = null
                outcome = null
                stopped = false
                error = null
                if (q.length < MIN_QUERY_LENGTH) {
                    phase = SearchPhase.IDLE
                    return@collectLatest
                }
                phase = SearchPhase.SEARCHING
                coroutineScope {
                    val job = launch {
                        try {
                            val scope = if (all) SearchScope.AllStorage else SearchScope.Subtree(r)
                            Graph.searchEngine.search(scope, q, toTheEnd)
                                .collect { event ->
                                    when (event) {
                                        is SearchEvent.Hits -> results.addAll(event.hits)
                                        is SearchEvent.Progress -> examined = event.examined
                                        is SearchEvent.Paused -> {
                                            examined = event.examined
                                            paused = event
                                            phase = SearchPhase.PAUSED
                                        }
                                        is SearchEvent.Finished -> {
                                            examined = event.examined
                                            outcome = event.outcome
                                            phase = SearchPhase.DONE
                                        }
                                    }
                                }
                        } catch (e: IOException) {
                            error = e.message ?: searchFailed
                            phase = SearchPhase.DONE
                        }
                    }
                    stop = {
                        job.cancel()
                        paused = null
                        stopped = true
                        phase = SearchPhase.DONE
                    }
                    try {
                        job.join()
                    } finally {
                        stop = null
                    }
                }
            }
    }
    val resume = { choice: Resume ->
        if (choice == Resume.TO_THE_END) toTheEnd = true
        paused?.resume(choice)
        paused = null
        phase = SearchPhase.SEARCHING
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    val keyboard = LocalSoftwareKeyboardController.current
    val binName = stringResource(R.string.recycle_bin)
    val volumeRoots = Graph.roots.mountedVolumes.collectAsState().value.map { it.path }

    val bottomSafe = WindowInsets.ime.union(WindowInsets.navigationBarsStable)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            Column(Modifier.windowInsetsPadding(WindowInsets.topBarsStable)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .focusRequester(focusRequester),
                    // singleLine covers only the query; a long hint would still wrap and grow the field.
                    placeholder = {
                        Text(
                            stringResource(R.string.search_files_hint),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        TooltipIconButton(
                            stringResource(R.string.close_search),
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            onClick = close,
                        )
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            TooltipIconButton(
                                stringResource(R.string.clear_query),
                                Icons.Outlined.Close,
                                onClick = { query = "" },
                            )
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                )

                ScopeChips(
                    folderName = r.name,
                    allStorage = allStorage,
                    onAllStorageChange = { allStorage = it },
                )
                if (allStorage) {
                    Text(
                        stringResource(R.string.search_all_storage_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                when (phase) {
                    SearchPhase.SEARCHING -> Row(
                        modifier = Modifier.padding(start = 24.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LoadingIndicator(Modifier.size(24.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            when {
                                examined > 0 -> stringResource(
                                    R.string.search_progress,
                                    Format.count(examined),
                                    Format.count(results.size),
                                )
                                results.isEmpty() -> stringResource(R.string.searching)
                                else -> stringResource(R.string.found_so_far, results.size)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { stop?.invoke() }) {
                            Text(stringResource(R.string.search_stop))
                        }
                    }
                    SearchPhase.PAUSED -> Column(
                        Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    ) {
                        Text(
                            stringResource(
                                R.string.search_paused,
                                Format.count(examined),
                                Format.count(results.size),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Spacer(Modifier.height(8.dp))
                        // Wraps where a translation makes the pair wider than the screen.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(onClick = { resume(Resume.NEXT_ROUND) }) {
                                Text(stringResource(R.string.search_keep_going))
                            }
                            OutlinedButton(onClick = { resume(Resume.TO_THE_END) }) {
                                Text(stringResource(R.string.search_to_the_end))
                            }
                        }
                    }
                    SearchPhase.DONE -> Text(
                        when {
                            error != null -> error.orEmpty()
                            stopped -> stringResource(
                                R.string.search_stopped,
                                Format.count(results.size),
                            )
                            outcome == SearchOutcome.TOO_MANY_HITS -> stringResource(
                                R.string.search_too_many,
                                Format.count(results.size),
                            )
                            results.size == 1 -> stringResource(R.string.one_result)
                            else -> stringResource(R.string.results, results.size)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (error != null) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                    SearchPhase.IDLE -> {}
                }
            }

            if (results.isEmpty()) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .windowInsetsPadding(bottomSafe),
                    contentAlignment = Alignment.Center,
                ) {
                    when (phase) {
                        SearchPhase.IDLE -> Text(
                            stringResource(R.string.search_minimum_length, MIN_QUERY_LENGTH),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        SearchPhase.SEARCHING -> LoadingIndicator()
                        // The bar above says how far it got and offers the way on.
                        SearchPhase.PAUSED -> {}
                        // A stopped search did not look everywhere, so "no results" is not known.
                        SearchPhase.DONE -> if (error == null && !stopped) {
                            Text(
                                stringResource(R.string.no_results_for, query.trim()),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(
                        bottom = bottomSafe.asPaddingValues().calculateBottomPadding(),
                    ),
                ) {
                    items(results, key = { it.entry.id }) { hit ->
                        SearchHitRow(
                            hit,
                            volumeRoots,
                            binName,
                            onClick = { vm.revealSearchHit(hit.entry.id) },
                        )
                    }
                }
            }
        }
    }
}

/** Where to search: the folder search was opened from, or every volume. */
@Composable
private fun ScopeChips(
    folderName: String,
    allStorage: Boolean,
    onAllStorageChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = !allStorage,
            onClick = { onAllStorageChange(false) },
            label = { Text(folderName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = {
                Icon(
                    Icons.Outlined.Folder,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            },
            // A long folder name shrinks this chip, never the other one.
            modifier = Modifier.weight(1f, fill = false),
        )
        FilterChip(
            selected = allStorage,
            onClick = { onAllStorageChange(true) },
            label = { Text(stringResource(R.string.search_all_storage), maxLines = 1) },
            leadingIcon = {
                Icon(
                    Icons.Outlined.Storage,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            },
        )
    }
}

@Composable
private fun SearchHitRow(
    hit: SearchHit,
    volumeRoots: List<String>,
    binName: String,
    onClick: () -> Unit,
) {
    val entry = hit.entry
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EntryIcon(
            entry,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                searchHitLocation(hit.parentId, volumeRoots, binName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            val size = Format.bytes(entry.size)
            if (size.isNotEmpty()) {
                Text(size, style = MaterialTheme.typography.labelSmall)
            }
            val date = Format.dateTime(entry.mtime)
            if (date.isNotEmpty()) {
                Text(
                    date,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
