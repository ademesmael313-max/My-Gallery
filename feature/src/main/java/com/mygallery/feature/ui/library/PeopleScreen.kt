@file:OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)

package com.mygallery.feature.ui.library

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.rememberSharedContentState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.Person
import com.mygallery.core.domain.PersonFace
import com.mygallery.feature.R
import com.mygallery.feature.ui.detail.DetailScreen

@Composable
fun PeopleScreen(
    sharedTransitionScope: SharedTransitionScope,
    viewModel: PeopleViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var viewerId by rememberSaveable { mutableStateOf<String?>(null) }
    var viewerInitial by remember { mutableStateOf<MediaItem?>(null) }
    var viewerSequence by remember { mutableStateOf<List<String>>(emptyList()) }

    fun openViewer(item: MediaItem, sequence: List<MediaItem>) {
        viewerInitial = item
        viewerSequence = sequence.map { it.id }
        viewerId = item.id
    }

    val listTransition = remember {
        MutableTransitionState(state.selectedPersonId == null)
    }
    val detailTransition = remember {
        MutableTransitionState(state.selectedPersonId != null)
    }
    LaunchedEffect(state.selectedPersonId) {
        val showList = state.selectedPersonId == null
        listTransition.targetState = showList
        detailTransition.targetState = !showList
    }
    val sharedTransitionPending = !listTransition.isIdle || !detailTransition.isIdle
    val listVisible = state.selectedPersonId == null

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visibleState = listTransition,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            PeopleList(
                state = state,
                viewModel = viewModel,
                sharedTransitionScope = sharedTransitionScope,
                sharedElementVisible = listVisible,
                sharedTransitionPending = sharedTransitionPending,
                onOpenMedia = ::openViewer,
            )
        }
        AnimatedVisibility(
            visibleState = detailTransition,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            PersonPage(
                state = state,
                viewModel = viewModel,
                sharedTransitionScope = sharedTransitionScope,
                sharedElementVisible = !listVisible,
                sharedTransitionPending = sharedTransitionPending,
                onOpenMedia = ::openViewer,
                onBack = viewModel::closePerson,
            )
        }
        val id = viewerId
        if (id != null) {
            DetailScreen(
                mediaId = id,
                initialItem = viewerInitial,
                viewerSequence = viewerSequence,
                sharedTransitionScope = sharedTransitionScope,
                onDismiss = { _ -> viewerId = null },
                onCurrentMediaChanged = { viewerId = it },
                onCurrentItemChanged = { item -> if (item != null) viewerInitial = item },
            )
        }
    }
}

@Composable
private fun PeopleList(
    state: PeopleUiState,
    viewModel: PeopleViewModel,
    sharedTransitionScope: SharedTransitionScope,
    sharedElementVisible: Boolean,
    sharedTransitionPending: Boolean,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf(state.searchQuery) }
    var newName by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(state.searchQuery) { query = state.searchQuery }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("People", style = MaterialTheme.typography.headlineSmall)
        Text(
            "On-device face groups. Names, embeddings, and thumbnails stay encrypted on this phone.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        IndexingCard(state, viewModel)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search people, names, or photo text") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Button(onClick = { viewModel.search(query) }, modifier = Modifier.weight(1f)) {
                Text("Search")
            }
            TextButton(onClick = viewModel::clearSearch) { Text("Clear") }
        }
        OutlinedTextField(
            value = newName,
            onValueChange = { newName = it },
            label = { Text("New person name") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(
            onClick = {
                viewModel.createPerson(newName)
                if (newName.isNotBlank()) newName = ""
            },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        ) { Text("Create person") }
        state.message?.let { Message(it) }
        if (state.searchRequested) {
            if (state.searchResults.isEmpty()) {
                EmptyText("No visible photos match this People search.")
            } else {
                PhotoGrid(
                    items = state.searchResults,
                    modifier = Modifier.fillMaxSize().weight(1f),
                    selectedIds = emptySet(),
                    onOpen = onOpenMedia,
                    onSelectionChanged = {},
                    selectionEnabled = false,
                )
            }
        } else if (state.people.isEmpty()) {
            EmptyText("No people yet. Opt in and index photos, or create a person manually.")
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                gridItems(state.people, key = { it.id }) { person ->
                    PersonCard(
                        person = person,
                        sharedTransitionScope = sharedTransitionScope,
                        sharedElementVisible = sharedElementVisible,
                        sharedTransitionPending = sharedTransitionPending,
                        onOpen = { viewModel.openPerson(person.id) },
                        onDelete = { viewModel.deletePerson(person.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun IndexingCard(state: PeopleUiState, viewModel: PeopleViewModel) {
    var modelUri by remember { mutableStateOf<Uri?>(null) }
    var provenanceUri by remember { mutableStateOf<Uri?>(null) }
    fun installIfReady() {
        val model = modelUri
        val provenance = provenanceUri
        if (model != null && provenance != null) viewModel.installModel(model, provenance)
    }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        modelUri = uri
        installIfReady()
    }
    val provenancePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        provenanceUri = uri
        installIfReady()
    }
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Opt-in background grouping",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                )
                Switch(
                    checked = state.indexingEnabled,
                    onCheckedChange = viewModel::setIndexingEnabled,
                    enabled = !state.busy,
                )
            }
            Text(
                if (state.modelReady) "Verified TFLite model ready; inference is on-device."
                else "No verified model installed. Choose both files below; uncleared weights are never used.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            if (!state.modelReady) {
                Row {
                    TextButton(onClick = { modelPicker.launch(arrayOf("*/*")) }) {
                        Text("1. Choose TFLite")
                    }
                    TextButton(onClick = { provenancePicker.launch(arrayOf("*/*")) }) {
                        Text("2. Choose provenance")
                    }
                }
            }
            if (state.busy) CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun PersonCard(
    person: Person,
    sharedTransitionScope: SharedTransitionScope,
    sharedElementVisible: Boolean,
    sharedTransitionPending: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SharedFaceCircle(
                    person = person,
                    size = 64.dp,
                    sharedTransitionScope = sharedTransitionScope,
                    sharedElementVisible = sharedElementVisible,
                    sharedTransitionPending = sharedTransitionPending,
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(person.name, maxLines = 1, style = MaterialTheme.typography.titleSmall)
                    Text("${person.faceCount} face(s)", style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.delete_person, person.name))
                }
            }
        }
    }
}

@Composable
private fun PersonPage(
    state: PeopleUiState,
    viewModel: PeopleViewModel,
    sharedTransitionScope: SharedTransitionScope,
    sharedElementVisible: Boolean,
    sharedTransitionPending: Boolean,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit,
) {
    val person = state.selectedPerson
    var correctionFace by remember(person?.id) { mutableStateOf<PersonFace?>(null) }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.back_to_people)) }
            Text("Person", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            if (person != null) {
                IconButton(onClick = { viewModel.deletePerson(person.id) }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.delete_person, person.name))
                }
            }
        }
        state.message?.let { Message(it) }
        if (person == null) {
            EmptyText("This person is no longer available.")
            return@Column
        }
        var nameDraft by remember(person.id) { mutableStateOf(person.name) }
        LaunchedEffect(person.name) { nameDraft = person.name }
        SharedFaceCircle(
            person = person,
            size = 112.dp,
            sharedTransitionScope = sharedTransitionScope,
            sharedElementVisible = sharedElementVisible,
            sharedTransitionPending = sharedTransitionPending,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Text(
            person.name,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 6.dp),
        )
        OutlinedTextField(
            value = nameDraft,
            onValueChange = { nameDraft = it },
            label = { Text("Person name") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(
            onClick = { viewModel.renamePerson(person.id, nameDraft) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        ) { Text("Save name") }
        Text("Correct a face assignment", style = MaterialTheme.typography.titleSmall)
        if (state.personFaces.isEmpty()) {
            EmptyText("No visible faces in this group.")
        } else {
            LazyRow(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                items(state.personFaces, key = { "${it.mediaId}:${it.faceKey}" }) { face ->
                    FaceCircle(
                        bytes = face.thumbnail,
                        modifier = Modifier.size(56.dp).padding(end = 8.dp)
                            .clickable { correctionFace = face },
                    )
                }
            }
        }
        Text("${state.personItems.size} visible photo(s)", style = MaterialTheme.typography.bodySmall)
        if (state.personItems.isEmpty()) {
            EmptyText("No visible photos for this person.")
        } else {
            PhotoGrid(
                items = state.personItems,
                modifier = Modifier.fillMaxSize().weight(1f),
                selectedIds = emptySet(),
                onOpen = onOpenMedia,
                onSelectionChanged = {},
                selectionEnabled = false,
            )
        }
    }
    correctionFace?.let { face ->
        val currentPerson = person
        if (currentPerson != null) {
            CorrectionDialog(
                face = face,
                people = state.people.filter { it.id != currentPerson.id },
                onDismiss = { correctionFace = null },
                onSelect = { personId ->
                    viewModel.assignFace(face.mediaId, face.faceKey, personId)
                    correctionFace = null
                },
            )
        }
    }
}

@Composable
private fun CorrectionDialog(
    face: PersonFace,
    people: List<Person>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move this face to…") },
        text = {
            if (people.isEmpty()) {
                Text("Create another person first, then choose Move face.")
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 240.dp)) {
                    items(people, key = { it.id }) { person ->
                        TextButton(onClick = { onSelect(person.id) }, modifier = Modifier.fillMaxWidth()) {
                            Text(person.name)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SharedFaceCircle(
    person: Person,
    size: Dp,
    sharedTransitionScope: SharedTransitionScope,
    sharedElementVisible: Boolean,
    sharedTransitionPending: Boolean,
    modifier: Modifier = Modifier,
) {
    val sharedModifier = with(sharedTransitionScope) {
        Modifier.sharedElementWithCallerManagedVisibility(
            rememberSharedContentState(key = "face-${person.id}"),
            visible = sharedElementVisible,
        )
    }
    Box(modifier = modifier) {
        // Keep the shared bounds registered even while the outgoing copy is hidden.
        Box(modifier = sharedModifier.size(size)) {
            if (sharedElementVisible) {
                FaceCircle(person.thumbnail, modifier = Modifier.fillMaxSize())
            }
        }
        if (!sharedElementVisible && !sharedTransitionScope.isTransitionActive &&
            !sharedTransitionPending
        ) {
            FaceCircle(person.thumbnail, modifier = Modifier.size(size))
        }
    }
}

@Composable
private fun FaceCircle(bytes: ByteArray?, modifier: Modifier = Modifier) {
    val image = remember(bytes) {
        bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
    }
    Box(
        modifier = modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(Icons.Filled.Person, contentDescription = null, modifier = Modifier.size(32.dp))
        }
    }
}
