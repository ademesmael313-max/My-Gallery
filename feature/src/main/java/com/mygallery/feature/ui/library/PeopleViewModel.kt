package com.mygallery.feature.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.Person
import com.mygallery.core.domain.PersonFace
import com.mygallery.core.domain.parsePeopleQuery
import com.mygallery.core.domain.personNameMatches
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.people.FaceIndexingController
import com.mygallery.core.people.FaceModelController
import com.mygallery.data.repository.PeopleRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class PeopleUiState(
    val people: List<Person> = emptyList(),
    val selectedPersonId: String? = null,
    val selectedPerson: Person? = null,
    val personFaces: List<PersonFace> = emptyList(),
    val personItems: List<MediaItem> = emptyList(),
    val indexingEnabled: Boolean = false,
    val modelReady: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<MediaItem> = emptyList(),
    val searchRequested: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class PeopleViewModel @Inject constructor(
    private val repository: PeopleRepository,
    private val indexingController: FaceIndexingController,
    private val modelController: FaceModelController,
) : ViewModel() {
    private val mutableState = MutableStateFlow(PeopleUiState())
    val uiState = mutableState.asStateFlow()
    private var personJob: Job? = null
    private var facesJob: Job? = null
    private var mediaJob: Job? = null
    private var searchJob: Job? = null
    private var searchGeneration = 0L
    private var personGeneration = 0L

    init {
        viewModelScope.launch {
            indexingController.enabled.collect { enabled ->
                mutableState.update { it.copy(indexingEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            modelController.ready.collect { ready ->
                mutableState.update { it.copy(modelReady = ready) }
            }
        }
        viewModelScope.launch {
            repository.observePeople().collect { people ->
                // Keep the selected ID stable across list emissions. The dedicated person flow
                // below owns selectedPerson, including the create-person and rename cases.
                mutableState.update { it.copy(people = people) }
            }
        }
    }

    fun openPerson(id: String) {
        val generation = ++personGeneration
        searchGeneration++
        searchJob?.cancel()
        searchJob = null
        personJob?.cancel()
        facesJob?.cancel()
        mediaJob?.cancel()
        mutableState.update { state ->
            state.copy(
                selectedPersonId = id,
                selectedPerson = state.people.firstOrNull { it.id == id },
                personFaces = emptyList(),
                personItems = emptyList(),
                searchRequested = false,
            )
        }
        personJob = viewModelScope.launch {
            repository.observePerson(id).collect { person ->
                mutableState.update { state ->
                    if (personGeneration == generation && state.selectedPersonId == id) {
                        state.copy(selectedPerson = person)
                    } else {
                        state
                    }
                }
            }
        }
        facesJob = viewModelScope.launch {
            repository.observePersonFaces(id).collect { faces ->
                mutableState.update { state ->
                    if (personGeneration == generation && state.selectedPersonId == id) {
                        state.copy(personFaces = faces)
                    } else {
                        state
                    }
                }
            }
        }
        mediaJob = viewModelScope.launch {
            repository.observePersonMedia(id).collect { items ->
                mutableState.update { state ->
                    if (personGeneration == generation && state.selectedPersonId == id) {
                        state.copy(personItems = items)
                    } else {
                        state
                    }
                }
            }
        }
    }

    fun closePerson() {
        personGeneration++
        personJob?.cancel()
        facesJob?.cancel()
        mediaJob?.cancel()
        mutableState.update {
            it.copy(
                selectedPersonId = null,
                selectedPerson = null,
                personFaces = emptyList(),
                personItems = emptyList(),
            )
        }
    }

    fun search(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            clearSearch()
            return
        }
        val state = mutableState.value
        val parsed = parsePeopleQuery(clean, state.people)
        val partialMatches = if (parsed.personIds.isEmpty()) {
            personNameMatches(clean, state.people)
        } else {
            emptyList()
        }
        // Explicit full names are ANDed by the repository. A partial query is only a person
        // filter when it identifies exactly one person; otherwise ANDing every partial match
        // would incorrectly require photos to contain all of those people.
        val singlePartialMatch = partialMatches.singleOrNull()
        val personIds = parsed.personIds.ifEmpty {
            singlePartialMatch?.let { listOf(it.id) } ?: emptyList<String>()
        }
        val remainingQuery = if (parsed.personIds.isEmpty() && singlePartialMatch != null) {
            ""
        } else {
            parsed.remainingQuery
        }
        searchJob?.cancel()
        val generation = ++searchGeneration
        mutableState.update {
            it.copy(
                searchQuery = clean,
                searchResults = emptyList(),
                searchRequested = true,
                message = null,
            )
        }
        searchJob = viewModelScope.launch {
            try {
                repository.searchMedia(remainingQuery, personIds).collect { results ->
                    if (searchGeneration == generation) {
                        mutableState.update { state ->
                            if (state.searchQuery == clean && state.searchRequested) {
                                state.copy(searchResults = results, searchRequested = true)
                            } else {
                                state
                            }
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (searchGeneration == generation) {
                    mutableState.update {
                        it.copy(message = UserErrorMessage.from(error, "People search could not be completed."))
                    }
                }
            }
        }
    }

    fun clearSearch() {
        searchGeneration++
        searchJob?.cancel()
        searchJob = null
        mutableState.update {
            it.copy(
                searchQuery = "",
                searchResults = emptyList(),
                searchRequested = false,
                message = null,
            )
        }
    }

    fun setIndexingEnabled(enabled: Boolean) {
        indexingController.setEnabled(enabled)
        mutableState.update {
            it.copy(
                indexingEnabled = enabled,
                message = if (enabled && !it.modelReady) {
                    "Opt-in saved. Install a verified model before face grouping can run."
                } else {
                    null
                },
            )
        }
    }

    fun installModel(modelUri: Uri, provenanceUri: Uri) {
        if (mutableState.value.busy) return
        mutableState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                val error = withContext(Dispatchers.IO) {
                    modelController.install(modelUri, provenanceUri)
                }
                if (error == null) {
                    indexingController.schedule()
                    mutableState.update {
                        it.copy(message = "Verified model installed. Face grouping is ready when opted in.")
                    }
                } else {
                    mutableState.update {
                        it.copy(message = UserErrorMessage.fromMessage(error, "Model installation failed."))
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update { it.copy(message = UserErrorMessage.from(error, "Model installation failed.")) }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    fun createPerson(name: String) = runAction {
        val id = repository.createPerson(name)
        openPerson(id)
        "Person created. You can now correct face assignments."
    }

    fun renamePerson(id: String, name: String) = runAction {
        repository.renamePerson(id, name)
        "Person name updated on this device."
    }

    fun deletePerson(id: String) = runAction {
        repository.deletePerson(id)
        if (mutableState.value.selectedPersonId == id) closePerson()
        "Person deleted. The photos were not deleted."
    }

    fun assignFace(mediaId: String, faceKey: String, personId: String) = runAction {
        repository.assignFace(mediaId, faceKey, personId)
        "Manual face assignment saved; it will take precedence during re-indexing."
    }

    fun dismissMessage() = mutableState.update { it.copy(message = null) }

    private fun runAction(action: suspend () -> String) {
        if (mutableState.value.busy) return
        mutableState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                val message = action()
                mutableState.update { it.copy(message = message) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(message = UserErrorMessage.from(error, "The People action could not be completed."))
                }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }
}
